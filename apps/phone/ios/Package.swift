// swift-tools-version: 5.9
import PackageDescription

// The same transport/rules tests also run on macOS, independently of Simulator cold boot.
let package = Package(
    name: "RecordingShareChecks",
    platforms: [.macOS(.v12), .iOS(.v15)],
    targets: [
        .target(name: "ShareCore", path: "App/RecordingShare",
                exclude: ["ShareViewController.swift", "ShareSession.swift", "Info.plist", "PrivacyInfo.xcprivacy", "RecordingShare.entitlements"],
                sources: ["ShareRules.swift", "ShareAPI.swift"]),
        .testTarget(name: "ShareCoreTests", dependencies: ["ShareCore"], path: "App/RecordingShareTests")
    ]
)
