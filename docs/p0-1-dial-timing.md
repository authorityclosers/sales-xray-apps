# BUG-P0-1-007: actual dial time

The native pin keeps `startedMs` as the intent time for correlation and recovery.
`TrackedCalls.observe` passes the matched provider row's DATE into the Android-free
measurement rule before calculating ring time. Ring seconds are elapsed time from
that DATE to a live observed end, minus measured talk seconds. No observed end
means unknown ringing; returning after process death never supplies an end.

Re-merging a stale Activity/Worker snapshot recalculates from the bound provider
start and preserved observed end, so the earlier tap-to-end estimate cannot return.
The outgoing payload uses that same provider start. Pin ownership, bounded matching,
on-device lead filtering and Play permissions/services are unchanged.

Regression: APK 214 tap 20:25:56 IST, dial 20:26:17, end 20:26:42 gives 25 s, not
46 s. APK 213's 29 s pause and 38 s ring gives 38 s. JVM rules also cover measured
talk subtraction, invalid ordering, unknown recovered ends and stale old estimates.
`TrackedCallsTest.apk214PredialPauseIsExcludedFromDurableRingAndUploadStart`
checks persisted reload, payload time and late Activity saves on the CI emulator.

The paired platform change must retain provider `started_at` in immutable evidence
and use it when projecting existing rows. The driver merges/releases both changes;
a fresh signed staging APK and real-phone retest are still required.
