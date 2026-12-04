# P0-2 OEM recording setup: native contract

Starts from merged P0-4 main 41a64bba. This is the native half; paired web OEM wizard and setup-state integration, deployed staging and real-phone acceptance remain required. It never records audio in Play, changes permissions, registers test calls or uploads a test file.

## Dialer and guide

`recorderStatus` always asks TelecomManager for the current default (including after returning from Settings). It adds `classification`: `system`, `google`, `odialer`, `non_recording`, `unknown`; `guide`; and `recheckSupported: true`. Existing fields remain. Profile `kind` adds `unsupported`, which cannot pass recorder checks even if old recordings exist. Unknown dialers remain unknown until an actual test proves detection. OEM family is a guide hint, never proof that a phone records.

One shared exact-package list handles Truecaller, CallApp, Eyecon, Contacts+, HB Dialer free/pro, Simple, Fossify, All-in-one Caller ID and the legacy AIO package. Capture health and next-call missing-recording explanations use that list. A blocked default routes to Default apps. Keep the current call's manual attach available. The web should say “I've switched → Check again”, call recorderStatus again, and show the actual detected app; never complete a switch from the button tap alone. Recorder self-attestation is bound to the current dialer package. The explicit no-recorder state is reported even with uploads off, and its suppression uses the bound health identity before capture is configured. P0-4's dialer-bound no-recorder choice and state reporter remain the common native/API contract; do not introduce a second flag or reporter.

`recorderOpen({what:'odialer'})` opens ColorOS's ODialer store listing only for OnePlus/Oppo/Realme on Android 12+. Availability still depends on device/region; it never installs or changes the default itself. `defaultDialer` opens Android Default apps with Settings fallback. `settings` opens the current dialer's call settings with dial pad fallback. Hidden Xiaomi codes belong in the paired web guide as user-entered, optional instructions; no native code dials a hidden code.

## Explicit Verify step

After native capture-health binding to the authenticated tenant:person identity, call:

1. `setupTestBegin({identity})`: starts a durable local attempt, snapshots existing file source hashes, current dialer and live access signature; returns verification status. Old attempts are archived. Do this after Auto-record and Folder steps, **before** making a new consented lead call lasting at least 10 seconds. It does not turn on capture or initiate a call.
2. `setupTestDetection({identity})`: obtains a fresh authenticated lead book and reads only lead call matches on the phone; requires granted call-log access. Reads the dialer's files, measures missing durations locally, and uses the existing strict unique time/length matcher. Rejects pre-attempt calls/files, baseline sources, app-made recordings, unknown/short durations, ambiguity and active calls. A test attempt lasts one hour. Wait at least 15 seconds after the call for its call-log row/file to settle, then retry if an OEM saves late.
3. `setupTestStatus({identity})`: local/offline status; no API required. `setupStatus` also returns `verification`, and `checks.testCall` derives only from its `passed` value. Legacy `test_call` booleans and setupMark cannot pass verification.

Result: `available`, `passed`, `state` (`not_started`, `waiting`, `expired`, `setup_changed`, `verified`), nullable requested/proved timestamps and measured call seconds. It also exposes display-only `recordingsFound` (capped at 500), `countLimited`, `latestFile`, `latestAt`, `hoursSinceLatest`. File names and these metadata stay on this phone; never send them through setup-state reports or analytics. No raw phone/lead/file source is persisted in verification proof. Calls/files stay local and matching never submits unknown personal numbers. There is no recording-call registration, upload job, consent change or audio upload from verification.

The page must show “Waiting for your first recorded call” until `passed`. No permission, Google private storage or an unsupported default cannot pass. Explain how to grant the existing corporate call-history access, or offer Google Phone Share/manual attach/no recorder; never pretend that a guessed duration proved detection. Real calls without call history remain unverified. The page must retry after a network error rather than treating it as success. An account, default-dialer or live-folder-access change cannot reuse another attempt/proof. A new UUID guards late scans even if two attempts start in the same millisecond.

## Battery and auto-start

PhoneSetupRules covers 17 named brand keys (exceeds the brief's 16): Xiaomi (Redmi/POCO), Samsung, Oppo, Realme, OnePlus, vivo (iQOO), Huawei, Honor, Tecno, Infinix, itel, Asus, Lenovo, Motorola, Nokia/HMD, Nothing/CMF and Google. Known OEM security activities are tried only for the matching brand. Missing/non-exported activities fall back to App info and return `screen: appSettings`; no success flag asserts that the OEM switch changed. Samsung/Google/Motorola/Nokia/Nothing have an explicit standard-settings fallback, not a fabricated auto-start activity. Keep battery permission routing unchanged (direct question when declared; App info/list otherwise), with Xiaomi's existing route. OEM private activity names are best-effort and require teardown confirmation on actual OS versions. User acknowledgement of auto-start stays separate from the measurable battery exemption.

The paired web half must render copy-level OEM paths, optional ODialer/Xiaomi fallback, 3-step Auto-record/Folder/Verify and Xiaomi's secondary Allow auto-start button inside Battery. OEM guide screenshots/videos are still pending. No phone route is claimed verified from an emulator.

## Validation

Normal Android CI runs both-flavour JVM suites and Play policy/build gates. Updated RecorderRulesTest, CallLogRulesTest, PermissionRulesTest, RecordingReasonRulesTest; new PhoneSetupRulesTest (3 cases), RecordingVerificationRulesTest (7). New PhoneSetupTest (8 emulator cases) exercises durable attempts/archive, legacy-tick rejection, account/book isolation, stale generations, no upload side effects and dialer-bound no-recorder suppression. Existing exact 30 upload + 3 trigger + 12 health emulator gates remain; an additional exact 8 setup gate is required. No workflow/manifest/lockfile edits or disabled tests.

References: teardown mobile atlas sections 2–3; P0-2 brief and F-093/094/095/097/308. ODialer publisher listing confirms its package/Android 12 minimum: https://play.google.com/store/apps/details?id=com.oplus.dialer (checked 4 Dec 2026). Android's Settings contract: https://developer.android.com/reference/android/provider/Settings#ACTION_MANAGE_DEFAULT_APPS_SETTINGS . OEM activity availability is not a public stable API.
