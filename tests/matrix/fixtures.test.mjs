import { strict as assert } from 'node:assert';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';

test('the two installed sessions use the same workspace response schemas', async () => {
  const session = new Map();
  const window = {};
  const context = { window, navigator: {}, URL, Response,
    location: { href: 'https://example.invalid/' },
    sessionStorage: {
      getItem: key => session.get(key),
      setItem: (key, value) => session.set(key, value),
      removeItem: key => session.delete(key),
    },
  };
  for (const file of ['company.js', 'pictures.js']) {
    const url = new URL('../../apps/phone/android/app/src/dialer/androidTest/assets/' + file, import.meta.url);
    runInNewContext(readFileSync(url, 'utf8').replace('MEMBER', 'member'), context);
  }
  const get = async path => (await window.fetch('/v1/' + path)).json();
  for (const member of ['member', 'alternate']) {
    const first = member === 'member';
    const response = await window.fetch('/v1/auth/password/login', {
      body: JSON.stringify({ email: first ? 'seller' : member, new_password: first }),
    });
    assert.equal(response.status, 200);
    assert.equal((await get('me/workspaces')).person_id, member);
    const choices = await get('me/sales-xray-workspaces');
    assert.deepEqual(Object.keys(choices).sort(), ['selected_tenant_id', 'workspaces']);
    const rows = (await get('lead-desk/leads')).leads;
    assert.equal(rows.length, first ? 6 : 1);
    assert.equal(rows[0].owner_person_id, member);
    if (!first) assert.equal(rows[0].name, 'Blue Sky');
    await window.fetch('/v1/auth/logout');
    assert.equal((await window.fetch('/v1/lead-desk/leads')).status, 401);
  }
});
