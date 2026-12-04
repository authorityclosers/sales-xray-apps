# P0-4 native capture health

Capture health is separate from upload/analysis status. A recording found on the phone still counts as found when the rep declines upload. The server calculates capture coverage over 7/30/90 days; the native miss streak is a repair signal, not that coverage denominator.

The existing automatic scanner now observes settled answered calls with the fresh authenticated lead book even when it sees **zero files**. Personal numbers are filtered on the phone before observation. Its active view keeps at most 300 call hashes, start times and outcomes per account for 30 days; older evidence is archived locally before it leaves that view; no number, file name, source URI or lead ID is copied to health storage or state reports. Calls must start after capture was enabled and end at least two minutes ago. Replay is idempotent and call order controls the streak. Late files repair earlier misses; an observed found file cannot later become missing. Ambiguous evidence breaks the missing sequence without claiming success. Upload-off periods do not count. Existing queued/declined files prove discovery without claiming an upload.

The setup states are `ready`, `needs_folder`, `not_recording`, `switch_dialer`, `third_party_dialer`, `google_share`, `no_recorder`, `permission_lost`, plus `off`. Ready distinguishes waiting for a first recorded call from an observed recording. A remembered SAF tree with no readable grant says **Folder access lost**, with a folder-picker repair; call-log access loss opens app permissions instead. A readable recorder-off setting changes status immediately. Three consecutive misses trigger a cause-specific notification, at most once per account/cause per six hours. Only a readable OEM setting supports the definite “recorder off” cause; otherwise the wording asks the rep to check recording/folder setup. A changed verified dialer requires checking setup again. Explicit no-recorder choice is tied to that dialer and silences both streak and legacy per-call nudges while retaining manual attach. Full OEM guides and classification remain P0-2 work.

## Bridge contract for the paired web PR

Methods take `identity` (`tenant_id:person_id`). After the authenticated bind handshake, status/repair/choice use local state without a network request; a different account gets `{supported:true, available:false}`. These remain behind the existing trusted-origin bridge.

- `captureHealthBind`: first bind the active organisation account with a fresh authenticated phone book, checking the supplied identity matches it, then arm reporting. This handshake needs network access and works before uploads are enabled. Personal/changed identities cannot bind through a supplied string alone.
- `captureHealth`: `{supported,available,state,cause,title,body,fix,consecutiveMisses,lastFoundAt,checkedAt}`. Times are epoch milliseconds, `lastFoundAt` may be null.
- `captureHealthFix`: same response and opens the native `folder`, `appSettings`, `recorder`, `dialer` or `share` repair. Web handles `uploads`, `setup` and `manual` routes itself.
- `captureHealthNoRecorder`: same response; `noRecorder:true` records the explicit choice for this default dialer, false clears it. The paired setup UI must offer this choice.

`phoneSetup` also includes `captureHealth`. Health is available only for the locally bound current identity (capture setup binds automatically). Before enabling uploads it describes setup readiness; explicitly disabling uploads reports off. The web can offer setup for an unconfigured/currently different account without borrowing another account's evidence.

## Paired API contract (not implemented by this native PR)

A WorkManager state reporter is armed at setup and app resume. Its independent 15-minute connected-network periodic schedule survives upload-off, process death and reboot; Android may defer background work, so device timing still needs acceptance. Every run fetches a fresh authenticated phone book, refuses a different identity and sends that identity in `X-Auto-Capture-Identity`.

`POST /v1/sales-xray/call-ai/capture-setup/state` body is exactly `{device,state,cause,consecutive_misses}`. The paired API must require same-origin/session/current organisation membership and enforce the identity header before saving anything, bound misses to 0–300, validate enum/cause strings and stamp receipt time server-side. The install ID is the existing call-log UUID. No phone number, call hash, time, file path or audio is sent. Until the paired endpoint deploys a 404 remains a retry, never a successful report. This PR is native proof only and must not be presented as integrated phone/admin acceptance.

## Verification

CI JVM `CaptureHealthRulesTest`: eight cases for state/repair precedence, threshold, known versus unknown recorder setting, private/third-party/changed dialer, no-recorder/off suppression, consent/settlement eligibility and persistent-throttle rules.

CI Android instrumentation `CaptureHealthTest`: twelve cases for durable replay/order, late-file healing, ambiguity, consent/account/off boundaries, declined-found privacy, empty-file scans, revoked grants, no-recorder choice, identity-bound minimal reporting retry after missing paired API non-destructive evidence archival and authenticated pre-upload health binding. The emulator script still requires exactly 30 upload and three trigger cases, and additionally exactly twelve health cases. Existing both-flavour/Play policy/build and staging gates are unchanged. Real SAF/OEM settings, notifications, Calls card and admin timing remain real-phone/integrated acceptance work.
