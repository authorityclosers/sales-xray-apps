# READ_CALL_LOG — Permissions Declaration Form

Submit with the first Play bundle that retains READ_CALL_LOG. Do not upload that bundle without
this declaration. Play Console submission and approval belong to the orchestrator. Approval has
not been obtained by this implementation. The order of the steps is in
[call-log-submission-checklist.md](call-log-submission-checklist.md). play.yml uploads a bundle with
READ_CALL_LOG only once the repository variable `PLAY_CALL_LOG_DECLARATION` is `submitted` or `approved`.

Policy: https://support.google.com/googleplay/android-developer/answer/10208820
Selected exception: **Enterprise archive, business & enterprise customer relationship management
(CRM), and/or enterprise device management**. Corporate login required for access.

## Form text
Core functionality:
> Enterprise CRM: logs sales calls with a company's leads so the company's sellers and managers
> see call history.

Permission: READ_CALL_LOG. Do not request SMS, WRITE_CALL_LOG, PROCESS_OUTGOING_CALLS, or
MANAGE_EXTERNAL_STORAGE for this feature. The app is not a default phone handler.

Why necessary:
> Sales XRay is a sales CRM. Signed-in company sellers may enable work-call logging after a
> prominent disclosure. The app matches call history numbers against leads visible in the current
> organisation workspace and sends only matching lead calls, with number, time, duration and
> direction. This captures business calls made outside the app. The permission does not enable
> audio recording, advertising or user profiling.

## Company access and matching

The phone verifies the signed-in seller and selected organisation on the configured server before
showing the disclosure. It verifies the same account again after the Android prompt. A prior system
grant alone cannot start logging. Two active lines require a work line choice on the phone.
The phone uses the permitted line and time columns to present the options.

A provider change checks numbers locally against a keyed lead index usable for up to 24 hours.
An offline match waits on the phone. With no current index, recovery depends on Android retaining
the row. An authenticated check revalidates the seller, company, line and current lead book before
sending. A separate health report carries the state, check time, waiting count and app version.
The server receives no unrelated call records. The phone can remind the seller to log an outcome
when an authenticated check confirms a call made from a lead.

## Native disclosure

**Log work calls?**

> Sales XRay collects call history from your work SIM (number, time, length, in or out) to save calls with your company's leads, even when the app is closed or not in use. With two SIMs you then choose your work SIM. Until you choose, no call is saved or sent.
>
> These calls are sent to &lt;company&gt;. You, owners, administrators, sales managers and viewers can see them.
>
> Other calls are checked on this phone and never sent.

The phone supplies the verified organisation name, a Privacy policy link and the actions
**Log work calls** and **Not now**. When permission is needed, Android asks immediately after
the affirmative action. Manual entry remains available.

## Retention and controls

Settings → Call logging stops automatic checks, clears the local index and discards waiting calls.
Already saved calls follow the organisation's CRM retention and deletion controls. Explicit sign-out
also closes the collection interval. An expired session pauses delivery. A verified account change
excludes the intervening calls. The user can separately pick or share a file for manual attachment.

## Demonstration

1. Sign in with a company test account. Open setup and show the complete disclosure.
2. Tap **Log work calls**, grant call history and select the work line if prompted.
3. Show a test lead call appearing once with its time, duration and direction. Use an unrelated
   test line and verify that no corresponding CRM call appears.
4. Show the state and last check in Settings. Turn off logging and verify the saved call remains.
