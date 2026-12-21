// The Play build without call history (Plan B, 21 Dec 2026; -PsxNoCallLog). The final bundle itself is read by
// scripts/check-play-bundle.sh in android.yml and play.yml; these check the wiring on every push.
import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync, readdirSync, statSync} from 'node:fs';
import {join} from 'node:path';

const root = new URL('../', import.meta.url).pathname;
const read = p => readFileSync(join(root, p), 'utf8');
const app = 'apps/phone/android/app';
const java = name => read(`${app}/src/main/java/com/authorityclosers/salesxray/${name}.java`);

const CALL_LOG_SMS = ['READ_CALL_LOG', 'WRITE_CALL_LOG', 'PROCESS_OUTGOING_CALLS', 'READ_SMS', 'SEND_SMS', 'WRITE_SMS',
  'RECEIVE_SMS', 'RECEIVE_MMS', 'RECEIVE_WAP_PUSH', 'READ_CELL_BROADCASTS'];

test('only -PsxNoCallLog adds the overlay, and only to the Play variants', () => {
  const gradle = read(`${app}/build.gradle`);
  const block = gradle.match(/if \(project\.hasProperty\("sxNoCallLog"\)\) \{([\s\S]*?)\n        \}/);
  assert.ok(block, 'the overlay sits behind the sxNoCallLog property');
  assert.match(block[1], /playDebug \{ manifest\.srcFile 'src\/playNoCallLog\/AndroidManifest\.xml' \}/);
  assert.match(block[1], /playRelease \{ manifest\.srcFile 'src\/playNoCallLog\/AndroidManifest\.xml' \}/);
  assert.doesNotMatch(block[1], /direct|staging/);
  assert.equal((gradle.match(/playNoCallLog/g) || []).length, 2, 'nothing else names the overlay');
});

test('the overlay removes Play\'s whole call log and SMS groups', () => {
  const overlay = read(`${app}/src/playNoCallLog/AndroidManifest.xml`);
  for (const name of CALL_LOG_SMS)
    assert.match(overlay, new RegExp(`<uses-permission android:name="android\\.permission\\.${name}" tools:node="remove" />`), name);
  assert.doesNotMatch(overlay.replace(/<!--[\s\S]*?-->/g, ''), /<application|<service|<activity|<receiver/);
});

test('without call history the code offers neither call logging nor automatic uploads', () => {
  assert.match(java('CallLogSync'), /static boolean supported\(Context context\) \{\s*return Permissions\.declared\(context, Manifest\.permission\.READ_CALL_LOG\);/);
  assert.match(java('CallLogSync'), /static boolean isOn\(Context context\) \{\s*return supported\(context\) &&/);
  const capture = java('AutoCapture');
  assert.match(capture, /static boolean supported\(Context c\) \{ return CallLogSync\.supported\(c\); \}/);
  assert.match(capture, /put\("supported", supported\(c\)\)\.put\("on", on && supported\(c\)\)/);
  assert.match(capture, /if \(on && !supported\(c\)\) throw new Exception/);
  assert.match(capture, /static void scan\(Context c\) throws Exception \{[\s\S]{0,200}if \(!supported\(c\)\) \{ retireUnsupported\(c\); return; \}/);
  assert.match(java('CaptureWatchWorker'), /if \(!AutoCapture\.supported\(c\)\) \{ AutoCapture\.retireUnsupported\(c\); return Result\.success\(\); \}/);
  assert.match(java('PhoneBridge'), /if \(!on \|\| !AutoCapture\.supported\(activity\)\) \{/);
  // A phone updated from 1.0.214 (call history on) stops both at the next start.
  const main = java('MainActivity');
  assert.match(main, /CallLogSync\.retireUnsupported\(app\);\s*AutoCapture\.retireUnsupported\(app\);/);
});

test('play.yml builds without call history by default, checks the final bundle, and can build without uploading', () => {
  const play = read('.github/workflows/play.yml');
  assert.match(play, /call_history:[\s\S]*?options: \[without, with\]\s*default: without/);
  assert.match(play, /flag=-PsxNoCallLog\s*\n\s*if \[ "\$CALL_HISTORY" = with \]; then flag=""; fi/);
  assert.match(play, /check-play-bundle\.sh app\/build\/outputs\/bundle\/playRelease\/app-play-release\.aab "\$RUNNER_TEMP\/play-proof" --no-call-log/);
  assert.match(play, /options: \[internal, alpha, beta, production, none\]/);
  assert.match(play, /Upload to Play[^\n]*\n\s*if: \$\{\{ inputs\.track != 'none' \}\}/);
  // The no-call-log bundle is kept only after its check passed.
  const check = play.indexOf('check-play-bundle.sh');
  const keep = play.indexOf('Keep the checked bundle');
  assert.ok(check > 0 && keep > check);
  assert.match(read('.github/workflows/android.yml'), /check-play-bundle\.sh [^\n]*--no-call-log/);
});

test('no Play source names, links to or offers the direct-install capture app', () => {
  const capture = /in\.salesxray\.capture|com\.authorityclosers\.salesxray\.capture|sales-?xray-capture(\.apk|-latest|-android|-[0-9])|SalesXRayCapture/;
  const walk = dir => readdirSync(join(root, dir)).flatMap(name => {
    const path = join(dir, name);
    if (name === 'web' && dir.endsWith('assets')) return []; // the web copy is built in CI and read in the bundle
    return statSync(join(root, path)).isDirectory() ? walk(path) : [path];
  });
  const files = ['main', 'play', 'playNoCallLog'].flatMap(set => walk(`${app}/src/${set}`))
    .filter(path => /\.(java|xml|json|html|js|txt)$/.test(path));
  assert.ok(files.length > 50);
  for (const path of files) assert.doesNotMatch(read(path), capture, path);
  const bundleCheck = read('scripts/check-play-bundle.sh');
  assert.ok(bundleCheck.includes(capture.source), 'the final-bundle check looks for the same names');
  // The web app's capture-settings schema is not the capture app.
  assert.doesNotMatch('schema: "sales-xray-capture-setup/1"', capture);
  for (const hit of ['in.salesxray.capture', 'com.authorityclosers.salesxray.capture', 'sales-xray-capture.apk',
    'releases/download/sales-xray-capture-latest/x', 'salesxray-capture-1.0.3.apk', 'SalesXRayCapture'])
    assert.match(hit, capture, hit);
});
