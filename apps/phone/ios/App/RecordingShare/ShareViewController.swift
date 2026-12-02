import UIKit
import UniformTypeIdentifiers
import AVFoundation

/// Seller: put this recording on the right lead. One primary action: Upload recording.
@MainActor
final class ShareViewController: UIViewController, UITableViewDataSource, UITableViewDelegate, UISearchBarDelegate {
    private let table = UITableView(frame: .zero, style: .insetGrouped)
    private let search = UISearchBar()
    private let time = UIDatePicker()
    private let status = UILabel()
    private let upload = UIButton(type: .system)
    private var api: ShareAPI?
    private var file: URL?
    private var calls: [ShareCandidate] = [], rows: [ShareCandidate] = []
    private var selected: ShareCandidate?
    private var task: Task<Void, Never>?
    private var searchTask: Task<Void, Never>?
    private var timeKnown = false, finished = false, sending = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        preferredContentSize = CGSize(width: 390, height: 640)
        let title = UILabel(); title.text = "Share to Sales X-Ray"; title.font = .preferredFont(forTextStyle: .headline)
        title.adjustsFontForContentSizeCategory = true
        let cancel = UIButton(type: .system); cancel.setTitle("Cancel", for: .normal)
        cancel.addTarget(self, action: #selector(close), for: .touchUpInside)
        cancel.heightAnchor.constraint(greaterThanOrEqualToConstant: 44).isActive = true
        let header = UIStackView(arrangedSubviews: [title, cancel]); header.spacing = 8
        let hint = UILabel(); hint.text = "Check the recording time, then choose its call or search for a lead."
        hint.font = .preferredFont(forTextStyle: .subheadline); hint.numberOfLines = 0; hint.adjustsFontForContentSizeCategory = true
        time.datePickerMode = .dateAndTime; time.preferredDatePickerStyle = .compact
        time.maximumDate = Date(); time.accessibilityLabel = "Recording time"
        time.addTarget(self, action: #selector(timeChanged), for: .valueChanged)
        search.placeholder = "Search your leads"; search.delegate = self
        table.dataSource = self; table.delegate = self
        table.register(UITableViewCell.self, forCellReuseIdentifier: "call")
        status.numberOfLines = 0; status.font = .preferredFont(forTextStyle: .subheadline)
        status.adjustsFontForContentSizeCategory = true; status.accessibilityTraits = .updatesFrequently
        status.text = "Loading recording…"
        var config = UIButton.Configuration.filled(); config.title = "Upload recording"
        config.baseBackgroundColor = .systemIndigo; config.baseForegroundColor = .white
        config.cornerStyle = .large; upload.configuration = config
        upload.heightAnchor.constraint(greaterThanOrEqualToConstant: 48).isActive = true
        upload.addTarget(self, action: #selector(send), for: .touchUpInside); upload.isEnabled = false
        let stack = UIStackView(arrangedSubviews: [header, hint, time, search, table, status, upload])
        stack.axis = .vertical; stack.spacing = 12; stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 16),
            stack.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor, constant: 16),
            stack.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -16),
            stack.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -16)
        ])
        task = Task {
            do {
                let local = try await recording()
                file = local
                let asset = AVURLAsset(url: local)
                if let metadata = try? await asset.load(.commonMetadata),
                    let created = metadata.first(where: { $0.commonKey == .commonKeyCreationDate }),
                    let date = try? await created.load(.dateValue), date <= Date() {
                    time.date = date; timeKnown = true
                }
                let api = ShareAPI(cookies: try ShareSession.cookies()); self.api = api
                try await api.bind(); calls = try await api.calls()
                rows = calls.sorted { abs(($0.time ?? .distantPast).timeIntervalSince(time.date)) < abs(($1.time ?? .distantPast).timeIntervalSince(time.date)) }
                if rows.isEmpty { rows = try await api.leads("") }
                selected = timeKnown ? ShareRules.nearest(calls, to: time.date) : nil
                status.text = timeKnown ? "Choose the call for this recording." : "Recording time was not provided. Set it above, or choose a lead."
                table.reloadData(); upload.isEnabled = selected != nil
            } catch { show(error) }
        }
    }
    private func recording() async throws -> URL {
        let providers = (extensionContext?.inputItems as? [NSExtensionItem] ?? []).flatMap { $0.attachments ?? [] }
        guard providers.count == 1, let provider = providers.first,
            let type = provider.registeredTypeIdentifiers.first(where: { UTType($0)?.conforms(to: .audio) == true }) else {
            throw ShareError.message("Share one m4a, caf or wav audio recording.")
        }
        return try await withCheckedThrowingContinuation { continuation in
            provider.loadFileRepresentation(forTypeIdentifier: type) { url, error in
                do {
                    guard let url else { throw error ?? ShareError.message("Could not read the recording. Share the audio file from Notes or Files.") }
                    let size = (try url.resourceValues(forKeys: [.fileSizeKey])).fileSize ?? 0
                    guard ShareRules.accepts(url, bytes: Int64(size)) else { throw ShareError.message("Share an m4a, caf or wav recording up to 100 MB.") }
                    // The provider's URL expires on return from this callback. Copy before resuming.
                    let local = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString).appendingPathExtension(url.pathExtension.lowercased())
                    try FileManager.default.copyItem(at: url, to: local)
                    try FileManager.default.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: local.path)
                    continuation.resume(returning: local)
                } catch { continuation.resume(throwing: error) }
            }
        }
    }
    @objc private func timeChanged() {
        timeKnown = true; selected = ShareRules.nearest(calls, to: time.date)
        rows = calls.sorted { abs(($0.time ?? .distantPast).timeIntervalSince(time.date)) < abs(($1.time ?? .distantPast).timeIntervalSince(time.date)) }
        search.text = ""; searchTask?.cancel()
        table.reloadData(); upload.isEnabled = selected != nil
        status.text = selected == nil ? "Choose the call, or search for its lead." : "The closest call is selected. Check it before uploading."
    }
    func searchBar(_ searchBar: UISearchBar, textDidChange searchText: String) {
        searchTask?.cancel(); selected = nil; upload.isEnabled = false
        searchTask = Task {
            do {
                try await Task.sleep(nanoseconds: 300_000_000)
                guard let api else { return }
                let found = searchText.isEmpty ? calls : try await api.leads(searchText)
                try Task.checkCancellation(); rows = found; table.reloadData()
                status.text = rows.isEmpty ? "No matching leads. Try another name." : "Choose the lead for this recording."
            } catch is CancellationError { } catch { show(error) }
        }
    }
    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int { rows.count }
    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: "call", for: indexPath)
        let row = rows[indexPath.row]
        var content = cell.defaultContentConfiguration()
        content.text = row.name.capitalized
        content.secondaryText = row.time.map { DateFormatter.localizedString(from: $0, dateStyle: .medium, timeStyle: .short) } ?? "Add recording to this lead"
        cell.contentConfiguration = content; cell.accessoryType = row == selected ? .checkmark : .none
        cell.accessibilityTraits = row == selected ? [.button, .selected] : .button
        return cell
    }
    func tableView(_ tableView: UITableView, heightForRowAt indexPath: IndexPath) -> CGFloat { UITableView.automaticDimension }
    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        guard !sending else { return }
        selected = rows[indexPath.row]; upload.isEnabled = true; table.reloadData()
    }
    @objc private func send() {
        if finished { close(); return }
        guard let selected, let file, let api, !sending else { return }
        sending = true; upload.isEnabled = false; search.isUserInteractionEnabled = false; time.isEnabled = false
        status.text = "Uploading recording. Keep this sheet open until it finishes."
        task = Task {
            do {
                try await api.upload(file, candidate: selected)
                finished = true; status.text = "Recording uploaded. Open the lead in Sales X-Ray to follow its analysis."
                upload.configuration?.title = "Done"; upload.isEnabled = true
                UIAccessibility.post(notification: .announcement, argument: status.text)
            } catch {
                if !Task.isCancelled { show(error); upload.isEnabled = true }
            }
            sending = false; search.isUserInteractionEnabled = !finished; time.isEnabled = !finished
        }
    }
    private func show(_ error: Error) {
        // Never expose a system error (it may include the source path or a session URL).
        status.text = (error as? ShareError)?.errorDescription ?? "Could not upload the recording. Check your connection and try again."
        UIAccessibility.post(notification: .announcement, argument: status.text)
    }
    @objc private func close() {
        task?.cancel(); searchTask?.cancel(); api?.close()
        if let file { try? FileManager.default.removeItem(at: file) }
        extensionContext?.completeRequest(returningItems: nil)
    }
}
