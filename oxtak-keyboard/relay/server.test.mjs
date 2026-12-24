import assert from 'node:assert/strict';
import { createHash, randomBytes, webcrypto } from 'node:crypto';
import { once } from 'node:events';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import { createRelay } from './server.mjs';

test('the storefront browser sends typed Unicode text with line breaks to the paired watch', async context => {
  const shop = 'https://oxtak.com';
  const publicOrigin = 'https://relay.example.test';
  const server = createRelay({ publicOrigin, storefrontOrigins: [shop] }).listen(0, '127.0.0.1');
  context.after(() => server.close());
  await once(server, 'listening');
  const request = (path, options) => fetch('http://127.0.0.1:' + server.address().port + path, options);

  const response = await request('/shopify/keyboard?shop=ignored');
  assert.equal(response.status, 200);
  assert.equal((await request('/shopify/keyboard/?shop=ignored')).status, 200);
  const script = (await response.text()).match(/<script>([\s\S]+)<\/script>/)[1];
  const parsedScript = script.replace(/\r\n?/g, '\n');
  const digest = createHash('sha256').update(parsedScript).digest('base64');
  assert.ok(response.headers.get('content-security-policy').includes("script-src 'sha256-" + digest + "'"));

  const created = await request('/demo/sessions', { method: 'POST' });
  assert.equal(created.status, 201);
  const { id, sendToken, receiveToken } = await created.json();
  const target = '/demo/sessions/' + id;
  const phoneHeaders = { Origin: shop, Authorization: 'Bearer ' + sendToken };
  const watchHeaders = { Authorization: 'Bearer ' + receiveToken };
  assert.equal((await request(target + '/watch', { headers: phoneHeaders })).status, 403);
  assert.equal((await request(target + '/phone', { headers: watchHeaders })).status, 403);
  const sameOriginHeaders = { Authorization: phoneHeaders.Authorization, 'Sec-Fetch-Site': 'same-origin' };
  assert.equal((await request(target + '/phone', {
    headers: { Authorization: phoneHeaders.Authorization },
  })).status, 403);
  assert.equal((await request(target + '/phone', { headers: sameOriginHeaders })).status, 204);
  assert.equal((await request(target + '/phone', {
    method: 'POST', headers: sameOriginHeaders,
  })).status, 403);
  assert.equal((await request(target + '/phone', {
    headers: { ...phoneHeaders, Origin: 'https://other.example.test' },
  })).status, 403);

  const key = randomBytes(16);
  const firstLine = 'Écrit depuis le téléphone 🙂' + '\n';
  const typedText = firstLine + '界'.repeat(2048 - firstLine.length);
  const controls = new Map();
  let submitted;
  let removedFragment;
  await runInNewContext(script, {
    document: {
      getElementById(name) {
        if (!controls.has(name)) controls.set(name, {
          id: name,
          dataset: {},
          value: '',
          maxLength: 2048,
          disabled: true,
          addEventListener(type, callback) { if (type === 'submit') submitted = callback; },
        });
        return controls.get(name);
      },
    },
    location: { hash: '#' + [id, sendToken, key.toString('base64url'), 'MULTILINE'].join('.'), pathname: '/apps/keyboard' },
    history: { replaceState(_state, _title, path) { removedFragment = path === '/apps/keyboard'; } },
    crypto: webcrypto,
    TextEncoder,
    Uint8Array,
    atob,
    btoa,
    setTimeout,
    clearTimeout,
    AbortController,
    fetch(url, options) {
      assert.equal(new URL(url).origin, publicOrigin);
      assert.ok(!options.body?.includes('Écrit depuis le téléphone'));
      return request(new URL(url).pathname, { ...options, headers: { ...options.headers, Origin: shop } });
    },
  });
  assert.equal(removedFragment, true);
  const field = controls.get('multiline');
  assert.equal(controls.get('entry').hidden, true);
  assert.equal(field.hidden, false);
  assert.equal(field.disabled, false);
  assert.equal(field.value, '');
  assert.equal(controls.get('send').disabled, false);
  field.value = typedText + 'x';
  await submitted({ preventDefault() {} });
  assert.equal(controls.get('send').disabled, false);
  assert.equal((await request(target + '/watch', { headers: watchHeaders })).status, 204);

  field.value = typedText;
  await submitted({ preventDefault() {} });
  assert.equal(controls.get('connection').textContent, 'Text sent');

  const delivered = await request(target + '/watch', { headers: watchHeaders });
  assert.equal(delivered.status, 200);
  const envelope = await delivered.json();
  const decryptionKey = await webcrypto.subtle.importKey('raw', key, 'AES-GCM', false, ['decrypt']);
  const decrypted = await webcrypto.subtle.decrypt({
    name: 'AES-GCM', iv: Buffer.from(envelope.iv, 'base64url'), additionalData: Buffer.from(id),
  }, decryptionKey, Buffer.from(envelope.ciphertext, 'base64url'));
  assert.equal(Buffer.from(decrypted).toString(), typedText);

  assert.equal((await request(target + '/phone', {
    method: 'POST', headers: { ...phoneHeaders, 'Content-Type': 'application/json' },
    body: JSON.stringify(envelope),
  })).status, 409);
  assert.equal((await request(target + '/watch', { method: 'DELETE', headers: watchHeaders })).status, 204);
  assert.equal((await request(target + '/phone', { headers: phoneHeaders })).status, 404);
});

test('web addresses use URL input and masked fields require the relay origin', async context => {
  const storefront = 'https://oxtak.com';
  const publicOrigin = 'https://relay.example.test';
  const server = createRelay({ publicOrigin, storefrontOrigins: [storefront] }).listen(0, '127.0.0.1');
  context.after(() => server.close());
  await once(server, 'listening');
  const html = await (await fetch('http://127.0.0.1:' + server.address().port + '/')).text();
  const script = html.match(/<script>([\s\S]+)<\/script>/)[1];
  const token = randomBytes(16).toString('base64url');

  for (const [kind, origin, type, inputMode, allowed] of [
    ['WEB_ADDRESS', storefront, 'text', 'url', true],
    ['PASSWORD', publicOrigin, 'password', 'text', true],
    ['PIN', publicOrigin, 'password', 'numeric', true],
    ['PASSWORD', storefront, 'password', 'text', false],
    ['PIN', storefront, 'password', 'numeric', false],
  ]) {
    const controls = new Map();
    let requests = 0;
    await runInNewContext(script, {
      document: {
        getElementById(id) {
          if (!controls.has(id)) controls.set(id, { id, dataset: {}, disabled: true, addEventListener() {} });
          return controls.get(id);
        },
      },
      location: { origin, hash: '#' + [token, token, token, kind].join('.'), pathname: '/' },
      history: { replaceState() {} },
      crypto: webcrypto, TextEncoder, Uint8Array, atob, btoa, setTimeout, clearTimeout, AbortController,
      fetch(_url, { method }) {
        assert.equal(method, 'GET');
        requests++;
        return { ok: true };
      },
    });
    assert.equal(controls.get('entry').type, type);
    assert.equal(controls.get('entry').inputMode, inputMode);
    assert.equal(controls.get('entry').disabled, !allowed);
    assert.equal(controls.get('send').disabled, !allowed);
    assert.equal(requests, Number(allowed));
  }
});
