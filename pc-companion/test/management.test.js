// Server management from the PC: fixed allow-listed actions, no arguments on
// the wire, a clear refusal path, and capability-gated controls.

import assert from 'node:assert/strict';
import test from 'node:test';

import { ACTIONS, PATHS } from '../lib/protocol.js';
import { createController } from '../lib/controller.js';
import { State, createUiServer } from '../lib/ui.js';
import { DEFAULT_CODE, startFakePhone } from './support/fake-phone.js';

async function paired(options = {}) {
  const phone = await startFakePhone(options);
  const controller = createController({ name: 'test-pc', now: () => Date.now() });
  await controller.pair({
    phone: '127.0.0.1',
    port: phone.port,
    code: DEFAULT_CODE,
    name: 'test-pc',
  });
  return { phone, controller };
}

async function page(controller) {
  const ui = createUiServer(controller, { port: 0 });
  await new Promise((resolve) => ui.server.listen(0, '127.0.0.1', resolve));
  const { port } = ui.server.address();
  const response = await fetch(`http://127.0.0.1:${port}/`);
  const html = await response.text();
  return {
    port,
    html,
    csp: response.headers.get('content-security-policy') || '',
    close: () => new Promise((resolve) => ui.server.close(resolve)),
  };
}

test('every action uses its fixed path and an empty POST body', async () => {
  const { phone, controller } = await paired();
  try {
    for (const [action, path] of Object.entries(ACTIONS)) {
      const state = await controller.command(action);
      assert.equal(state.state, State.CONNECTED);
      assert.equal(state.lastAction.action, action);
      assert.equal(state.lastAction.accepted, true, `${action} accepted`);
      const sent = phone.commands.at(-1);
      assert.equal(sent.method, 'POST');
      assert.equal(sent.path, path);
      assert.equal(sent.bodyLength, 0, 'the action is the path; the body stays empty');
    }
    assert.equal(phone.commands.length, 5);
  } finally {
    await phone.close();
  }
});

test('an action outside the allow-list never reaches the phone', async () => {
  const { phone, controller } = await paired();
  try {
    const before = phone.hosts.length;
    for (const action of ['shell.run', 'server.install', 'database.drop', '']) {
      await assert.rejects(controller.command(action), /not allowed/);
    }
    assert.equal(phone.commands.length, 0);
    assert.equal(phone.hosts.length, before, 'no request was sent');
    assert.equal(controller.snapshot().state, State.CONNECTED);
  } finally {
    await phone.close();
  }
});

test('an unpaired companion refuses to manage anything', async () => {
  const controller = createController({ name: 'test-pc' });
  await assert.rejects(controller.command('server.start'), /Pair with the phone/);
  assert.equal(controller.snapshot().state, State.UNPAIRED);
});

test('a phone that does not advertise management reports why', async () => {
  const { phone, controller } = await paired({ manage: false });
  try {
    const state = await controller.command('server.start');
    assert.equal(state.state, State.CONNECTED, 'a refusal is not a session end');
    assert.equal(state.lastAction.accepted, false);
    assert.match(state.lastAction.message, /not available/i);
    assert.equal(phone.commands.length, 1);
    assert.ok(
      !controller.snapshot().report.status.capabilities.includes('servers.manage'),
      'the capability is absent from the snapshot',
    );
  } finally {
    await phone.close();
  }
});

test('disabling PC Control during a command is terminal', async () => {
  const { phone, controller } = await paired();
  try {
    phone.setMode('disabled');
    const state = await controller.command('server.restart');
    assert.equal(state.state, State.REVOKED);
    assert.equal(state.paired, false);
    assert.match(state.lastAction.message, /disabled|turned off|transport_disabled/i);
  } finally {
    await phone.close();
  }
});

test('management controls appear only when the phone advertises the capability', async () => {
  const enabled = await paired();
  const enabledPage = await page(enabled.controller);
  try {
    assert.match(enabledPage.html, /data-action="server\.start"/);
    assert.match(enabledPage.html, /data-action="database\.stop"/);
    assert.doesNotMatch(enabledPage.html, /data-action="server\.start" disabled/);
    assert.match(enabledPage.html, /\/api\/action/);
    assert.match(enabledPage.csp, /script-src 'self'/, 'external scripts only under strict CSP');
    assert.match(enabledPage.csp, /style-src 'self'/, 'external stylesheets only under strict CSP');
    assert.match(enabledPage.csp, /form-action 'none'/);
    const clientJs = await (await fetch(`http://127.0.0.1:${enabledPage.port}/app.js`)).text();
    assert.match(clientJs, /\/api\/action/);
    const css = await (await fetch(`http://127.0.0.1:${enabledPage.port}/app.css`)).text();
    assert.match(css, /#813c42/i);
    assert.match(css, /#f7f8f6/i);
  } finally {
    await enabledPage.close();
    await enabled.phone.close();
  }

  const denied = await paired({ manage: false });
  const deniedPage = await page(denied.controller);
  try {
    assert.match(deniedPage.html, /did not advertise management support/);
    assert.match(deniedPage.html, /data-action="server\.start" disabled/);
  } finally {
    await deniedPage.close();
    await denied.phone.close();
  }
});

test('the page route refuses an action outside the allow-list', async () => {
  const { phone, controller } = await paired();
  const ui = await page(controller);
  try {
    const response = await fetch(`http://127.0.0.1:${ui.port}/api/action`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ action: 'shell.run' }),
    });
    assert.equal(response.status, 400);
    const result = await response.json();
    assert.equal(result.error, 'action_not_allowed');
    assert.equal(phone.commands.length, 0);
  } finally {
    await ui.close();
    await phone.close();
  }
});

test('the page route runs an allowed action and refreshes the snapshot', async () => {
  const { phone, controller } = await paired();
  const ui = await page(controller);
  try {
    const response = await fetch(`http://127.0.0.1:${ui.port}/api/action`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ action: 'server.stop' }),
    });
    assert.equal(response.status, 200);
    const result = await response.json();
    assert.equal(result.lastAction.accepted, true);
    assert.equal(phone.commands.at(-1).path, PATHS.serverStop);
  } finally {
    await ui.close();
    await phone.close();
  }
});

test('a cross-site page cannot fire a management action', async () => {
  const { phone, controller } = await paired();
  const ui = await page(controller);
  try {
    const forged = await fetch(`http://127.0.0.1:${ui.port}/api/action`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Origin: 'https://evil.example' },
      body: JSON.stringify({ action: 'server.start' }),
    });
    assert.equal(forged.status, 403);
    assert.equal((await forged.json()).error, 'origin_not_allowed');
    assert.equal(phone.commands.length, 0, 'nothing reached the phone');

    const simple = await fetch(`http://127.0.0.1:${ui.port}/api/action`, {
      method: 'POST',
      headers: { 'Content-Type': 'text/plain' },
      body: JSON.stringify({ action: 'server.start' }),
    });
    assert.equal(simple.status, 400);
    assert.equal(phone.commands.length, 0, 'a preflight-free body is refused');

    const sameOrigin = await fetch(`http://127.0.0.1:${ui.port}/api/action`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Origin: `http://127.0.0.1:${ui.port}`,
      },
      body: JSON.stringify({ action: 'server.start' }),
    });
    assert.equal(sameOrigin.status, 200, 'the page itself still works');
    assert.equal(phone.commands.length, 1);
  } finally {
    await ui.close();
    await phone.close();
  }
});
