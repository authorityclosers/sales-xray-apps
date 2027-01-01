import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

// A cold start does only what the first screen needs (owner bug #67, 30 Oct
// 2026: Leads waited ~4.6 s after a cold start; 0.28 s of it was WorkManager and
// the Facebook SDK starting on the main thread, and ~0.1 s WebView's engine).
const main = new URL("../apps/phone/android/app/src/main/", import.meta.url);
const manifest = readFileSync(new URL("AndroidManifest.xml", main), "utf8");
const java = (name) =>
  readFileSync(
    new URL(`java/com/authorityclosers/salesxray/${name}.java`, main),
    "utf8",
  );

test("WorkManager's start-up provider is off and the app configures it on first use", () => {
  assert.match(
    manifest,
    /<meta-data\s+android:name="androidx\.work\.WorkManagerInitializer"\s+android:value="androidx\.startup"\s+tools:node="remove"\s*\/>/,
  );
  const app = java("SalesXrayApp");
  assert.match(app, /class SalesXrayApp extends Application implements Configuration\.Provider/);
  assert.match(app, /public Configuration getWorkManagerConfiguration\(\)/);
});

test("opening the app starts WorkManager again when capture is on, so a force-stop loses no scheduled work", () => {
  // A force-stop drops every JobScheduler job; WorkManager's start reschedules them (ForceStopRunnable). With
  // WorkManager starting on first use, a launch must reach it whenever capture work may be scheduled.
  const activity = java("MainActivity");
  const onResume = activity.slice(activity.indexOf("public void onResume()"));
  assert.match(
    onResume.slice(0, onResume.indexOf("\n    }\n")),
    /CAPTURE_JOBS\.execute\(\(\) -> restoreCaptureJobs\(app\)\)/,
  );
  const restore = activity.slice(activity.indexOf("private static void restoreCaptureJobs(Context app)"));
  const body = restore.slice(0, restore.indexOf("\n    }\n"));
  for (const on of [
    /AutoCapture\.prefs\(app\)\.getBoolean\("on", false\)/,
    /CallLogSync\.isOn\(app\)/,
    /RecordingWatchWorker\.watching\(app\)/,
  ])
    assert.match(body, on);
  assert.ok(
    body.indexOf("WorkManager.getInstance(app)") >= 0 &&
      body.indexOf("WorkManager.getInstance(app)") < body.indexOf("AutoCapture.soon(app)"),
    "WorkManager starts, then capture looks again",
  );
});

test("the Facebook SDK starts with sign-in, not with the app", () => {
  assert.match(
    manifest,
    /<provider\s+android:name="com\.facebook\.internal\.FacebookInitProvider"[^>]*tools:node="remove"\s*\/>/,
  );
  const direct = readFileSync(new URL("../direct/java/com/authorityclosers/salesxray/SocialLogin.java", main), "utf8");
  assert.match(direct, /FacebookSdk\.sdkInitialize\(/);
  assert.doesNotMatch(java("NativeSignIn"), /import com\.facebook/);
});

test("the screen reads its web copy on another thread while Capacitor creates the WebView", () => {
  const activity = java("MainActivity");
  const onCreate = activity.slice(activity.indexOf("public void onCreate(Bundle"));
  const read = onCreate.indexOf('new Thread(web, "sx-web-copy").start()');
  const capacitor = onCreate.indexOf("super.onCreate(savedInstanceState)");
  const awaited = onCreate.indexOf("bundled = await(web)");
  assert.ok(read >= 0 && read < capacitor && capacitor < awaited, "read, then Capacitor, then wait");
  assert.doesNotMatch(onCreate.slice(0, onCreate.indexOf("\n    }\n")), /BundledWeb\.load\(|live\.choose\(\)/);
});

test("WebView's engine starts first, and only for a screen", () => {
  const app = java("SalesXrayApp");
  const onCreate = app.slice(app.indexOf("public void onCreate()"));
  const calls = [...onCreate.matchAll(/^\s+(?:\w+\s*=\s*)?(\w+(?:\.\w+)*)\(/gm)].map((m) => m[1]);
  assert.deepEqual(calls.slice(0, 2), ["super.onCreate", "WebViewStart.ifOpening"]);
  const start = java("WebViewStart");
  assert.match(start, /importance <= ActivityManager\.RunningAppProcessInfo\.IMPORTANCE_FOREGROUND/);
  assert.match(start, /WebViewCompat\.startUpWebView\(/);
});

test("a cold start counts from the process start only for the screen the process started for", () => {
  // A tester's 60 s cold starts were the age of a process an alert or a job had started (2 Nov 2026).
  assert.match(java("SalesXrayApp"), /startedForScreen = WebViewStart\.ifOpening\(this\);/);
  const activity = java("MainActivity");
  const onCreate = activity.slice(activity.indexOf("public void onCreate(Bundle"));
  assert.match(onCreate, /^\s+newProcess = SalesXrayApp\.opensForStart\(\);/m);
  assert.match(activity, /long launch = TelemetryRules\.coldLaunchMs\(Process\.getStartUptimeMillis\(\), createdAt, now, newProcess\);/);
  assert.match(activity, /DeviceTelemetry\.start\(MainActivity\.this, true, launch, /);
  assert.doesNotMatch(activity, /DeviceTelemetry\.start\(MainActivity\.this, true, sinceStart\(\)/);
});
