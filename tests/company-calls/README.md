# Company calls on Android

Use two dedicated test phones, a company test account, consenting test lines and a second test company. Keep the device log private. Record a sequence number, expected outcome, start time, line A/B, duration, result and time to appear. Keep numbers, names, screenshots of history and account details out of issues and automation logs.

## Install and set up

1. From the Android run's test artifact choose the company Dev APK. It opens the development site and shares the Dev application ID with the direct Dev build. Use a clean test profile. Never replace an installed production app or clear its storage. Runner debug signatures can differ between runs.
2. Check that the environment includes company entry, Home, phone-book, phone-log and the call-log health endpoint. Create two leads with distinct test lines. Keep another line outside the lead book. Use a second account to check company isolation.
3. Before granting access, pick one audio file in the file picker and share another into the app. Cancel each before submitting. Neither should demand audio, storage, microphone, notification or phone-state access. No folder selection or automatic upload should appear.
4. With one SIM inserted, sign in, tap **Set up call logging**, read the company name and disclosure and tap **Log work calls**. Expect a single Android question for call history. Decline on one run, verify manual entry still works, then allow from setup. Check the page with large text, dark and light modes, a narrow display and a slow connection.
5. On two active SIMs, make a test call using the work line and select the line marked most recently used. If there are no known lines yet, call first and check again. Leave it undecided once and verify neither line logs. A missing account on a dual-line device must never be guessed.
6. Repeat once with notifications disabled and once with notifications enabled from Android settings. A persistent interruption should produce one notice, even after repeated checks. Dismiss it, check again and ensure it stays dismissed. After recovery the notice should clear and a later interruption should be reported again.

## Switching off and updating

1. With a lead call already saved, interrupt the next upload and confirm one waiting call. In **Settings > Call logging**, switch off. The waiting call is discarded, the saved call stays, and the status notification clears. Manual entry remains available. Restore connectivity, sign in again, restart the app and phone, and install an update with the same signature. Check that the switch remains off throughout.
2. During the off period, call a test lead. Re-enable from Settings, read the disclosure and accept. Check again. Neither the discarded call nor the off-period call should appear. A new eligible call should appear once.
3. In a separate test profile update an earlier company build that was enabled and still has Android call access. Use a matching test signature. Expect the disclosure before any new logging. Back and **Not now** leave logging off. Reopen setup and accept. Android can reuse its grant. Only calls from the new acceptance time qualify. A second update retains this choice.

## Account and line changes

1. Switch to a second seller. Verify that the previous seller’s waiting count, timestamps, line names and pending dials are absent. Place a call to a lead unique to the first seller. Return as that seller and check again. Only calls made before the switch and after the return qualify.
2. Sign out explicitly. Make a call before signing back in as the same seller. Check that this interval stays excluded and new calls resume without another disclosure. Repeat after session expiry without explicit sign-out or another seller. Eligible calls during expiry should catch up.
3. Leave two lines undecided, make a call on the second line while offline, then remove it. Check that a choice is still required. Reinsert it, choose the work line and check the expected receipts.
4. With a recent online check and an agreed work line, disconnect data and call a test lead. Let the phone stage the call, reboot and reconnect. Check for one saved call. Separately, use a test profile to change the clock backwards between an earlier call and setup. Verify that the earlier call stays excluded. Restore automatic date and time.

## Counted run

Run every row on **each** model. Use real SIM calls for the device-only rows. Synthetic rows exercise the same matching, batching and replay logic, but cannot prove what a handset writes or how long it keeps a background job alive. Disable work-hour filtering for the eligible groups or keep them inside the configured hours.

| Expected | Count | Exercise | Evidence |
|---|---:|---|---|
| Log once | 60 | Outgoing lead calls from the dialer, including short and long conversations | Can simulate 50. Make 10 real calls |
| Log once | 40 | Incoming lead calls, including missed calls | Can simulate 30. Make 10 real calls |
| Log once | 20 | Calls placed from a lead, then answer the outcome sheet | Real. Compare talk time and ensure one event per dial |
| Log once | 20 | Disconnect data while voice still works, reconnect after several calls | Real. Check Home after reconnect |
| Log once | 15 | Expire the test session during upload, return as the same seller | Can simulate the response. Check real sign-in recovery |
| Log once | 15 | Revoke call history, make calls, then grant it back without toggling logging | Real. Keep rows in Android history |
| Log once | 10 | Retry after a temporary server error or interrupted acknowledgement | Simulate against the test fixture |
| Log once | 10 | Queue calls before switching company, check, then return to the original company | Real. Verify the other company received none |
| Log once | 10 | Selected work SIM, screen locked, power saver, swipe-away, reboot and in-place app update | Real. Two calls per condition. Use a same-signature test update |
| Stay local | 40 | Calls with non-leads, including incoming and missed | Can simulate 30. Make 10 real calls |
| Stay local | 15 | Calls before consent | Can simulate 10. Make 5 real calls |
| Stay local | 15 | Calls while switched off or after deliberate sign-out | Real. Re-enable and run a full recheck |
| Stay local | 15 | Other SIM or unresolved SIM choice | Real. Check before resolving the choice. Then verify only eligible work calls catch up |
| Stay local | 10 | Different international prefix sharing a suffix, hidden number, incomplete row | Simulate |
| Stay local | 5 | Calls outside configured hours | Can simulate |

Expect **200 eligible and 100 excluded** per handset. Use separate identifiers for calls held until a choice is resolved. Count a held call as excluded only if it remains ineligible after the choice. Recheck twice, reopen and restart the phone. Compare the lead timeline against the test sheet. Missing, duplicated, early, wrong-line or wrong-company events fail the run. Verify that the health report contains no call fields. Record delays separately for locked and unrestricted background modes. Explicitly test each device's autostart setting and battery restrictions.

## Hosted proof

The Company calls workflow runs the system permission prompt, Android storage, grant revocation, process restarts and an emulator reboot. Its synthetic history and in-memory API exercise matching, two lines, the 200/100 volume sample, session expiry, company changes, failed sends, acknowledgements and replay. The separate Android workflow builds both flavours and checks merged manifests. These runs do not call a real lead, exercise a live company account or validate vendor battery management.
