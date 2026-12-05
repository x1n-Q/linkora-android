// Companion behaviour against a phone that speaks the real pct/1 protocol:
// pairing, authenticated reads, and every terminal state the phone can report.

import assert from 'node:assert/strict';
import test from 'node:test';

import { createController } from '../lib/controller.js';
import { State } from '../lib/ui.js';
import { DEFAULT_CODE, FIXTURE_PROVENANCE, SESSION_ID, startFakePhone } from './support/fake-phone.js';

async function paired(mode = 'on') {
  const phone = await startFakePhone({ mode });
  const controller = createController({ name: 'test-pc', now: () => Date.now() });
  const state = await controller.pair({
    phone: '127.0.0.1',
    port: phone.port,
    code: DEFAULT_CODE,
    name: 'test-pc',
  });
  return { phone, controller, state };
}

test('pairing produces a connected session with a read-only report', async () => {
  const { phone, controller, state } = await paired();
  try {
    assert.equal(state.state, State.CONNECTED);
    assert.match(state.message, /Connected to 127\.0\.0\.1:/);
    assert.match(state.message, /simulated test fixture/i);
    assert.equal(state.simulated, true);
    assert.equal(state.provenance, FIXTURE_PROVENANCE);
    const report = controller.snapshot().report;
    assert.equal(report.project.active, 'hello-node');
    assert.equal(report.project.projects[0].kind, 'node');
    assert.equal(report.runtime.runtimes[0].phase, 'ready');
    assert.equal(report.logs.lines[0].text, 'listening on 3000');
    assert.equal(report.database.engine, 'mariadb');
    assert.equal(report.database.port, 3307);
    assert.equal(report.status.projectCount, 1);
    assert.equal(report.status.simulated, true);
    assert.equal(report.status.provenance, FIXTURE_PROVENANCE);
    assert.equal(report.overview.deviceModel, 'Google Pixel 8');
    assert.equal(report.overview.simulated, true);
    assert.equal(report.overview.provenance, FIXTURE_PROVENANCE);
    assert.equal(report.processes.processes[0].role, 'linkora-app');
    assert.equal(report.storage.nodeProjectsBytes, 12_000_000);
    assert.equal(report.network.ports[0].port, 8787);
    assert.equal(report.events.events[0].type, 'pairing_succeeded');
    assert.equal(report.devices.extensionTrusted, true);
    assert.equal(report.settings.localPort, 8787);

    const filtered = await controller.refresh({ source: 'node' });
    assert.equal(filtered.logSource, 'node');
    assert.equal(filtered.report.logs.lines.length, 1);
    assert.equal(filtered.report.logs.lines[0].source, 'node');
    assert.ok(phone.hosts.length >= 6);
  } finally {
    await phone.close();
  }
});

test('the device secret never appears in a URL, header name or query', async () => {
  const { phone, controller } = await paired();
  try {
    const secret = phone.pairing.secrets.get(controller.snapshot().clientId);
    assert.ok(secret, 'the phone derived a secret for the client');
    const encoded = Buffer.from(secret).toString('base64url');
    for (const entry of phone.hosts) {
      assert.ok(!entry.url.includes(encoded), 'secret must not be in the URL');
      assert.ok(!entry.url.includes('secret'), 'no secret parameter');
      assert.ok(!entry.url.includes('token'), 'no token parameter');
      for (const name of Object.keys(entry.headers)) {
        assert.ok(!name.toLowerCase().includes('authorization'), 'no bearer header');
      }
    }
  } finally {
    await phone.close();
  }
});

test('a wrong pairing code is refused and leaves no session', async () => {
  const phone = await startFakePhone();
  const controller = createController({ name: 'test-pc' });
  try {
    await assert.rejects(
      controller.pair({ phone: '127.0.0.1', port: phone.port, code: 'WRONG234', name: 'test-pc' }),
      /pairing code|denied|Pairing/i,
    );
    const state = controller.snapshot();
    assert.equal(state.state, State.DISCONNECTED);
    assert.equal(state.paired, false);
    assert.equal(state.report, null);
  } finally {
    await phone.close();
  }
});

test('a closed pairing window is reported, not retried', async () => {
  const phone = await startFakePhone();
  phone.closePairingWindow();
  const controller = createController({ name: 'test-pc' });
  try {
    await assert.rejects(controller.pair({ phone: '127.0.0.1', port: phone.port, code: DEFAULT_CODE }));
    assert.equal(controller.snapshot().state, State.DISCONNECTED);
  } finally {
    await phone.close();
  }
});

test('an unreachable phone stays disconnected', async () => {
  const phone = await startFakePhone();
  const port = phone.port;
  await phone.close();
  const controller = createController({ name: 'test-pc' });
  await assert.rejects(controller.pair({ phone: '127.0.0.1', port, code: DEFAULT_CODE }));
  assert.equal(controller.snapshot().state, State.DISCONNECTED);
});

test('a non-LAN phone address is refused before any socket is opened', async () => {
  const controller = createController({ name: 'test-pc' });
  for (const phone of ['', 'localhost', 'http://192.168.1.4', '192.168.1.4:47824']) {
    await assert.rejects(
      controller.pair({ phone, port: 47824, code: DEFAULT_CODE }),
      /LAN address/,
      `expected ${JSON.stringify(phone)} to be refused`,
    );
  }
});

test('revocation clears the session immediately and keeps the notice', async () => {
  const { phone, controller } = await paired();
  try {
    phone.setMode('unauthorized');
    const state = await controller.refresh();
    assert.equal(state.state, State.REVOKED);
    assert.match(state.message, /revoked/i);
    assert.equal(state.paired, false);
    assert.equal(state.report, null);
    // A later refresh must not silently forget the reason.
    const again = await controller.refresh();
    assert.equal(again.state, State.REVOKED);
  } finally {
    await phone.close();
  }
});

test('an expired session is reported as expired, not as a network error', async () => {
  const { phone, controller } = await paired();
  try {
    phone.setMode('expired');
    const state = await controller.refresh();
    assert.equal(state.state, State.EXPIRED);
    assert.match(state.message, /expired/i);
    assert.equal(state.paired, false);
  } finally {
    await phone.close();
  }
});

test('disabling PC Control on the phone ends the session until a new pairing', async () => {
  const { phone, controller } = await paired();
  try {
    phone.setMode('disabled');
    const state = await controller.refresh();
    assert.equal(state.state, State.REVOKED);
    assert.match(state.message, /turned off/i);
    assert.equal(state.paired, false);
    // Re-enabling does not resurrect the old session: the phone mints a new
    // session id when it is enabled again.
    phone.setMode('on');
    const again = await controller.refresh();
    assert.equal(again.state, State.REVOKED);
    assert.equal(again.paired, false);
    // A fresh pairing reconnects.
    const repaired = await controller.pair({
      phone: '127.0.0.1',
      port: phone.port,
      code: DEFAULT_CODE,
      name: 'test-pc',
    });
    assert.equal(repaired.state, State.CONNECTED);
    assert.equal(repaired.report.project.active, 'hello-node');
  } finally {
    await phone.close();
  }
});

test('the snapshot exposes no secret material', async () => {
  const { phone, controller } = await paired();
  try {
    const secret = phone.pairing.secrets.get(controller.snapshot().clientId);
    const text = JSON.stringify(controller.snapshot());
    assert.ok(!text.includes(Buffer.from(secret).toString('base64url')));
    assert.ok(!text.includes(Buffer.from(secret).toString('hex')));
    assert.equal(text.includes('"secret"'), false);
    assert.equal(controller.snapshot().sessionId, SESSION_ID);
  } finally {
    await phone.close();
  }
});

test('unpaired controller exposes no simulated flag and no fake Pixel or battery telemetry', async () => {
  const controller = createController({ name: 'test-pc' });
  for (const snap of [controller.snapshot(), await controller.refresh()]) {
    assert.equal(snap.state, State.UNPAIRED);
    assert.equal(snap.paired, false);
    assert.equal(snap.report, null);
    assert.equal(snap.simulated, false);
    assert.equal(snap.provenance, null);
    const serialized = JSON.stringify(snap);
    assert.doesNotMatch(serialized, /Google Pixel|Pixel 8|batteryPercent|batteryTemperatureC|thermalStatus|31\.4|test-fixture/i);
  }
});

test('disconnecting from a fixture session clears simulated provenance and report telemetry', async () => {
  const { phone, controller, state } = await paired();
  try {
    assert.equal(state.simulated, true);
    assert.equal(state.provenance, FIXTURE_PROVENANCE);
    const disconnected = controller.disconnect();
    assert.equal(disconnected.state, State.UNPAIRED);
    assert.equal(disconnected.paired, false);
    assert.equal(disconnected.report, null);
    assert.equal(disconnected.simulated, false);
    assert.equal(disconnected.provenance, null);
  } finally {
    await phone.close();
  }
});
