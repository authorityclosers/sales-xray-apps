// Dialer variant wiring and the page contract. Device behaviour runs on the release APK.
import vm from "node:vm";
import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync, readdirSync, statSync} from 'node:fs';
import {join} from 'node:path';

const root = new URL('../', import.meta.url).pathname;
const read = p => readFileSync(join(root, p), 'utf8');
const app = 'apps/phone/android/app';


const CALL_LOG_SMS = ['READ_CALL_LOG', 'WRITE_CALL_LOG', 'PROCESS_OUTGOING_CALLS', 'READ_SMS', 'SEND_SMS', 'WRITE_SMS',
  'RECEIVE_SMS', 'RECEIVE_MMS', 'RECEIVE_WAP_PUSH', 'READ_CELL_BROADCASTS'];

test('only -PsxNoCallLog adds the overlay, and only to the Play variants', () => {
  const gradle = read(`${app}/build.gradle`);
  const block = gradle.slice(gradle.indexOf('sourceSets {')).match(/if \(project\.hasProperty\("sxNoCallLog"\)\) \{([\s\S]*?)\n        \}/);
  assert.ok(block, 'the overlay sits behind the sxNoCallLog property');
  assert.match(block[1], /playDebug \{ manifest\.srcFile 'src\/playNoCallLog\/AndroidManifest\.xml' \}/);
  assert.match(block[1], /playRelease \{ manifest\.srcFile 'src\/playNoCallLog\/AndroidManifest\.xml' \}/);
  assert.doesNotMatch(block[1], /direct|staging/);
  assert.match(block[1], /androidTestPlay/);
});

test('the overlay removes Play\'s whole call log and SMS groups', () => {
  const overlay = read(`${app}/src/playNoCallLog/AndroidManifest.xml`);
  for (const name of [...CALL_LOG_SMS, 'RECORD_AUDIO', 'READ_MEDIA_AUDIO', 'READ_EXTERNAL_STORAGE', 'READ_PHONE_STATE'])
    assert.match(overlay, new RegExp(`<uses-permission android:name="android\\.permission\\.${name}" tools:node="remove" />`), name);
  for (const component of ['CaptureTriggerJob', 'AfterCallJob', 'CaptureUndoReceiver', 'CaptureAgainReceiver'])
    assert.match(overlay, new RegExp(component + '" tools:node="remove"'));
});

test('the phone adapter is stable across reinjection and offers no recording sheet', () => {
  const script = read(`${app}/src/playNoCallLog/assets/sx-phone.js`);
  const sent = [], events = [];
  const window = {
    SXPhone: {postMessage: raw => sent.push(JSON.parse(raw))},
    dispatchEvent: event => events.push(event),
  };
  window.top = window;
  const context = vm.createContext({
    window, location: {pathname: '/leads'}, history: {}, addEventListener() {},
    CustomEvent: class { constructor(type, options) { this.type = type; this.detail = options.detail; } },
  });
  vm.runInContext(script, context);
  const adapter = window.__sxPhone;
  vm.runInContext(script, context);
  assert.equal(window.__sxPhone, adapter);
  assert.equal(adapter.openCalls, undefined);
  for (const method of ['callLogHealth', 'chooseSim', 'checkCallsNow']) {
    assert.deepEqual(JSON.parse(JSON.stringify(window.SXPhone[method]())), {
      v: 1, state: 'unsupported', lastCheckedAt: null, lastLoggedAt: null, waiting: 0, sim: 'single', sims: [],
    });
  }
  assert.deepEqual(sent, []);
  adapter.onNative('resume');
  assert.equal(events.length, 1);
  assert.equal(events[0].detail.event, 'resume');
});

test('release, update and device checks use the same artifact without publishing', () => {
  const workflow = read('.github/workflows/android-dialer.yml');
  assert.match(workflow, /-PsxNoCallLog .*bundlePlayRelease/);
  assert.match(workflow, /check-play-bundle\.sh [^\n]*--no-call-log/);
  assert.match(workflow, /emulator-play-no-call-log\.sh/);
  assert.doesNotMatch(workflow, /secrets\.|play-upload|contents: write|id-token: write/);
  assert.ok(workflow.indexOf('check-play-bundle.sh') < workflow.indexOf('actions\/upload-artifact'));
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
