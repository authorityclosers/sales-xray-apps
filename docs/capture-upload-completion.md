# Successful uploads finish once

Device evidence: Redmi 13 on Play 1.0.160 logged `uploaded`, returned RETRY, then logged `uploaded` again. The source PUT was already reconciled by deterministic submission id, but the attachment and upload stage were replayed while the server processed analysis.

CaptureUploadWorker now returns SUCCESS after source hash verification and a successful lead attachment. It persists `attached` before enqueueing CaptureAnalysisWorker. The separate worker only reads submission state and, if required, accepts the standing analysis plan. Its retries cannot read audio or attach a recording. Queue recovery routes attached/analysing jobs to that worker, including pre-upgrade analysing jobs. The upload-state screen continues reading report readiness.

Regression: CaptureUploadTest.successfulUploadFinishesAndAnalysisCannotReplayIt asserts SUCCESS, one source PUT and one attach through repeated upload invocations and analysis checks, then report_ready. SeededAnalysisWorker throws if it opens audio. Existing lost-response reconciliation remains covered. CI runs Gradle unit tests and 23 emulator upload tests plus three trigger tests.

Server audit (read-only source, not deployed verification): authority-closers-platform dev/live contains LeadDesk.attach_recording -> recording_guard.already_here. It serializes by workspace+source hash using a PostgreSQL advisory transaction lock, permits replay of the same recording/call and refuses the same audio on another call. No backend change is included: the backend gate returned BUSY on 2 Dec. Production telemetry requires Root Operator read-only access, unavailable to this worker.

Local Gradle attempt could not start: no java/JAVA_HOME or Android SDK on acdev. No local build ran. Staging CI and a Redmi D-4c test must pass before internal release; no production track promotion is requested.
