# P0-1 durable lead-call tracking

Before opening the dialer, the phone synchronously commits a native UUID, lead, workspace/person scope and start. Every pin survives independently of the Activity's last-call slot. WorkManager recovers ended calls without reopening; server receipts and rep answers are separate facts. The browser and native API use the same UUID, so either arrival order creates one call. Exact `tracked_ids` UUID receipts prevent reused provider ids from retiring a different pending pin. Stale/reassigned pins remain local without blocking other eligible calls.

The call-log scan saves a scoped outbox before posting and checks complete batch acknowledgements. Every retry matches numbers against a fresh authenticated lead book on-device; personal numbers never leave the phone. Identity-bound native requests reject account switches. Cursor progress uses DATE and _ID, including repair scans, so identical timestamps cannot lose or stall the next page.

First enable and re-enable start from now. Existing installs migrate to their previous positive consent floor, or upgrade time when the legacy floor was unrestricted. Server history stays intact. Daily/version-change repair scans respect that floor; recent repair looks back fifteen minutes for late OEM writes. This replaces legacy automatic all-history import to implement F-086's current consent requirement.

Pins commit without the background network lock. Tracked-call catch-up is scheduled independently of outside-app logging, using regular WorkManager work. Play gains no call-time foreground service, microphone or install permission. Standard WorkManager persistence handles reboot/update; Android force-stop prevents background work until the user launches the app again.

Calls on this phone → Call tracking → Check reads the last app call locally and shows OEM type, talk time and uncertainty, without emitting a number or lead name. Native results carry logId/rawType/confirmation and a nullable ringSeconds observed elapsed-minus-talk estimate. Reopen/reboot elapsed time is never presented as ringing. Missing or unrecognised OEM answer evidence stays Not confirmed; neither wall time nor an odd OEM duration proves a conversation.

Platform counterpart: authorityclosers/authority-closers-platform#704. It creates/correlates worker-first calls, appends later phone evidence and explicit manual picks without rewriting original history, stores ring estimates, exposes Phones' 30-day automatic/manual/unresolved confirmation diagnostic, and replays scoped pending questions in order after long offline periods. The obsolete sx-shell blocker was superseded by the driver's recorded sx-report amendment.

## Validation and release

CI runs direct/Play/staging JVM tests, both debug APKs, release compilation, Play manifest/AAB checks and Dev instrumentation compilation. PendingCallRulesTest covers durable replay, batch failure, strict/UUID acknowledgement, reused provider ids and lead-book filtering. TrackedCallRulesTest covers multiple questions, scope isolation and separate answer/receipt state. CallLogRulesTest covers cursor/UTC/observed-only ringing. DeviceCaptureTest adds persisted multi-call acknowledgement and diagnostic privacy; actual device execution remains required.

Required platform CI is currently blocked by unchanged prerequisite artifact-storage admission/provenance after the old trusted pin aged out. No gates, storage thresholds, retention or producer trust rules are changed. No merge/release/phone pass is claimed.

Deploy the reviewed platform to staging first, then create a staging APK pinned to that exact deployed SHA. PR APKs bundling old platform main cannot prove the new scope/UUID/API protocol. All seven P0-1 scenarios remain required on OnePlus, Redmi and Samsung. Offline catch-up requires a fresh lead book before export and therefore relies on OEM call-history retention. Ambiguous history stays unresolved for the rep instead of being guessed. See /home/acdev/orch/out/neeti-parity/P0-1/ for immutable APK receipts, pending test request and CI blocker evidence.
