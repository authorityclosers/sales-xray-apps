import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { createContext, runInContext } from 'node:vm';

const script = readFileSync(new URL('../apps/phone/android/app/src/main/assets/sx-phone.js', import.meta.url), 'utf8');

function page({ head = true, body = true, bridge = true } = {}) {
  const styles = [], messages = [], observed = [];
  const document = Object.assign(new EventTarget(), {
    head: head ? { appendChild: node => styles.push(node) } : null,
    body: body ? {} : null,
    documentElement: {},
    createElement: tag => tag === 'canvas' ? { getContext: () => null } : {},
  });
  const window = new EventTarget();
  if (bridge) window.SXPhone = {
    postMessage(raw) {
      const request = JSON.parse(raw);
      messages.push(request.method);
      window.SXPhone.onmessage({ data: JSON.stringify({ id: request.id, ok: true, result: {} }) });
    },
  };
  const context = createContext({
    window, document, location: { pathname: '/dashboard/' },
    history: { pushState() {}, replaceState() {} },
    MutationObserver: class {
      observe(node) { assert.ok(node, 'observers need a parsed DOM node'); observed.push(node); }
    },
    setTimeout() {}, clearTimeout() {}, setInterval() {},
  });
  return {
    document, window, styles, messages, observed,
    inject: () => runInContext(script, context, { filename: 'sx-phone.js' }),
    ready() {
      document.head ||= { appendChild: node => styles.push(node) };
      document.body ||= {};
      document.dispatchEvent(new Event('DOMContentLoaded'));
    },
  };
}

for (const [name, options] of [
  ['before head and body exist', { head: false, body: false }],
  ['before body exists', { body: false }],
  ['while head is unavailable', { head: false }],
]) {
  test(`phone bootstrap waits ${name}, then initializes once despite repeated injection`, async () => {
    const p = page(options);
    p.inject();
    p.inject();
    assert.equal(p.styles.length, 0);
    assert.deepEqual(p.messages, []);
    assert.equal(p.window.__sxPhone, undefined);
    p.ready();
    await Promise.resolve();
    assert.equal(typeof p.window.__sxPhone.openCalls, 'function');
    assert.equal(p.styles.length, 1);
    assert.deepEqual(p.messages, ['recorderStatus', 'status']);
    assert.equal(p.observed.length, 2);
    p.inject();
    p.ready();
    assert.equal(p.styles.length, 1);
    assert.deepEqual(p.messages, ['recorderStatus', 'status']);
  });
}

test('a parsed page initializes immediately and reinjection preserves the bridge', () => {
  const p = page();
  p.inject();
  const api = p.window.__sxPhone;
  const onmessage = p.window.SXPhone.onmessage;
  assert.equal(typeof api.openCalls, 'function');
  p.inject();
  assert.equal(p.window.__sxPhone, api);
  assert.equal(p.window.SXPhone.onmessage, onmessage);
  assert.equal(p.styles.length, 1);
  assert.deepEqual(p.messages, ['recorderStatus', 'status']);
});

test('pages without the native bridge do not initialize on DOM readiness', () => {
  const p = page({ bridge: false, head: false, body: false });
  p.inject();
  p.ready();
  assert.equal(p.window.__sxPhone, undefined);
  assert.equal(p.styles.length, 0);
  assert.deepEqual(p.messages, []);
});
