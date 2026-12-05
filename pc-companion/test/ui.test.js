// The management page: loopback-only binding, DNS-rebinding refusal, and a
// rendered report that carries no secret material.

import assert from 'node:assert/strict';
import dgram from 'node:dgram';
import http from 'node:http';
import net from 'node:net';
import os from 'node:os';
import test from 'node:test';

import { createController } from '../lib/controller.js';
import { broadcastFor, discoverPhones, parseReply } from '../lib/discovery.js';
import {
  detectSimulation,
  formatNonRootScope,
  renderBrandSubtitle,
  renderStatusBanner,
  renderTopbarMeta,
  renderWorkspace,
} from '../lib/panel-renderer.js';
import { State, createUiServer } from '../lib/ui.js';
import { DEFAULT_CODE, FIXTURE_PROVENANCE, startFakePhone } from './support/fake-phone.js';

async function listenOnEphemeral(controller) {
  const ui = createUiServer(controller, { port: 0 });
  await new Promise((resolve) => ui.server.listen(0, '127.0.0.1', resolve));
  const { port } = ui.server.address();
  return { ui, port };
}

function request(port, path, { method = 'GET', body, headers = {} } = {}) {
  return fetch(`http://127.0.0.1:${port}${path}`, {
    method,
    body,
    headers,
    redirect: 'manual',
  });
}

// fetch refuses to set Host; a raw request is needed for rebinding tests.
function rawRequest(port, path, hostHeader) {
  return new Promise((resolve, reject) => {
    const request = http.request(
      { host: '127.0.0.1', port, path, headers: { Host: hostHeader } },
      (response) => {
        const chunks = [];
        response.on('data', (chunk) => chunks.push(chunk));
        response.on('end', () =>
          resolve({ status: response.statusCode, text: Buffer.concat(chunks).toString('utf8') }),
        );
      },
    );
    request.on('error', reject);
    request.end();
  });
}

test('the page listens on loopback only, never on the LAN', async () => {
  const controller = createController();
  const { ui, port } = await listenOnEphemeral(controller);
  try {
    const address = ui.server.address();
    assert.equal(address.address, '127.0.0.1', 'bound to loopback');
    assert.notEqual(address.address, '0.0.0.0');
    assert.notEqual(address.address, '::');

    const lanAddresses = Object.values(os.networkInterfaces())
      .flat()
      .filter((entry) => entry && entry.family === 'IPv4' && !entry.internal)
      .map((entry) => entry.address);
    for (const lan of lanAddresses) {
      const refused = await new Promise((resolve) => {
        const socket = net.connect({ host: lan, port, timeout: 800 });
        const done = (value) => {
          socket.destroy();
          resolve(value);
        };
        socket.once('connect', () => done('connected'));
        socket.once('error', () => done('refused'));
        socket.once('timeout', () => done('timeout'));
      });
      assert.notEqual(refused, 'connected', `port ${port} must not answer on ${lan}`);
    }
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
  }
});

test('a foreign Host header is refused (DNS rebinding)', async () => {
  const controller = createController();
  const { ui, port } = await listenOnEphemeral(controller);
  try {
    const evil = await rawRequest(port, '/', `evil.example.com:${port}`);
    assert.equal(evil.status, 403);
    assert.deepEqual(JSON.parse(evil.text), { error: 'host_not_allowed' });

    const ok = await rawRequest(port, '/', `localhost:${port}`);
    assert.equal(ok.status, 200);
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
  }
});

test('the page shows the report after pairing and hides the pairing code', async () => {
  const phone = await startFakePhone();
  const controller = createController({ name: 'test-pc' });
  const { ui, port } = await listenOnEphemeral(controller);
  try {
    const paired = await request(port, '/api/pair', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ phone: '127.0.0.1', port: phone.port, code: DEFAULT_CODE }),
    });
    assert.equal(paired.status, 200);
    const state = await paired.json();
    assert.equal(state.state, State.CONNECTED);

    const page = await request(port, '/');
    const html = await page.text();
    assert.match(html, /hello-node/);
    assert.match(html, /mariadb/);
    assert.match(html, /listening on 3000/);
    assert.ok(!html.includes(DEFAULT_CODE), 'the pairing code is never rendered');
    assert.ok(!html.includes('deviceSecret'));

    const bad = await request(port, '/api/pair', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ phone: 'localhost', port: phone.port, code: DEFAULT_CODE }),
    });
    assert.equal(bad.status, 400);
    assert.equal((await bad.json()).error, 'phone_address_invalid');

    const notJson = await request(port, '/api/pair', { method: 'POST', body: 'code=ABCD' });
    assert.equal(notJson.status, 400);

    const missing = await request(port, '/nope');
    assert.equal(missing.status, 404);
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
    await phone.close();
  }
});

test('pairing with the wrong code answers 400 and leaves the page unpaired', async () => {
  const phone = await startFakePhone();
  const controller = createController({ name: 'test-pc' });
  const { ui, port } = await listenOnEphemeral(controller);
  try {
    const response = await request(port, '/api/pair', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ phone: '127.0.0.1', port: phone.port, code: 'NOPE2345' }),
    });
    assert.equal(response.status, 400);
    const body = await response.json();
    assert.match(body.message, /denied|pairing/i);
    assert.equal(controller.snapshot().state, State.DISCONNECTED);
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
    await phone.close();
  }
});

test('refresh after revocation serves the revoked state', async () => {
  const phone = await startFakePhone();
  const controller = createController({ name: 'test-pc' });
  const { ui, port } = await listenOnEphemeral(controller);
  try {
    await request(port, '/api/pair', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ phone: '127.0.0.1', port: phone.port, code: DEFAULT_CODE }),
    });
    phone.setMode('unauthorized');
    const refresh = await request(port, '/api/refresh', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({}),
    });
    const state = await refresh.json();
    assert.equal(state.state, State.REVOKED);

    const page = await request(port, '/');
    assert.match(await page.text(), /revoked/i);
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
    await phone.close();
  }
});

test('refresh and disconnect enforce CSRF origin and JSON content-type checks', async () => {
  const phone = await startFakePhone();
  const controller = createController({ name: 'test-pc' });
  const { ui, port } = await listenOnEphemeral(controller);
  try {
    await request(port, '/api/pair', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ phone: '127.0.0.1', port: phone.port, code: DEFAULT_CODE }),
    });

    const badRefreshType = await request(port, '/api/refresh', { method: 'POST', body: '{}' });
    assert.equal(badRefreshType.status, 400);

    const crossSiteRefresh = await request(port, '/api/refresh', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Origin: 'https://evil.example' },
      body: '{}',
    });
    assert.equal(crossSiteRefresh.status, 403);

    const crossSiteDisconnect = await request(port, '/api/disconnect', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Origin: 'https://evil.example' },
      body: '{}',
    });
    assert.equal(crossSiteDisconnect.status, 403);
    assert.equal(controller.snapshot().paired, true);

    const cleanDisconnect = await request(port, '/api/disconnect', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Origin: `http://127.0.0.1:${port}` },
      body: '{}',
    });
    assert.equal(cleanDisconnect.status, 200);
    const disconnectedState = await cleanDisconnect.json();
    assert.equal(disconnectedState.state, State.UNPAIRED);
    assert.equal(disconnectedState.paired, false);
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
    await phone.close();
  }
});

test('Linkora Panel renders all 9 phone views with Linkora branding and zero inline scripts/styles', async () => {
  const phone = await startFakePhone();
  const controller = createController({ name: 'test-pc' });
  const { ui, port } = await listenOnEphemeral(controller);
  try {
    await request(port, '/api/pair', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ phone: '127.0.0.1', port: phone.port, code: DEFAULT_CODE }),
    });
    const html = await (await request(port, '/')).text();
    assert.match(html, /Linkora Panel/);
    assert.match(html, /<body class="is-simulated">/);
    assert.match(html, /SIMULATED TEST DATA/);
    assert.match(html, /Source: Test Fixture \(Not a Real Phone\)/);
    assert.match(html, /Simulated Fixture Session/);
    assert.match(html, /Fixture: Google Pixel 8/);
    for (const viewId of ['overview', 'projects', 'runtimes', 'processes', 'storage', 'network', 'logs', 'devices', 'settings']) {
      assert.match(html, new RegExp(`data-view="${viewId}"`));
    }
    assert.doesNotMatch(html, /<style>/i);
    assert.doesNotMatch(html, /style="/i);
    assert.doesNotMatch(html, /<script>(?!$)/i);
    const renderer = await (await request(port, '/panel-renderer.js')).text();
    assert.match(renderer, /renderOverviewView/);
    const proto = await (await request(port, '/protocol.js')).text();
    assert.match(proto, /servers\.manage/);
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
    await phone.close();
  }
});

test('discovery accepts only well-formed replies and derives LAN broadcasts', () => {
  assert.deepEqual(parseReply('LINKORA-PC-HERE/1 47824 1 Pixel QA', '10.0.0.7'), {
    host: '10.0.0.7',
    port: 47824,
    protocolVersion: 1,
    label: 'Pixel QA',
  });
  assert.equal(parseReply('LINKORA-PC-HERE/1 47824 1', '10.0.0.7').label, 'Linkora phone');
  assert.equal(parseReply('LINKORA-PC-HERE/1 0 1 x', '10.0.0.7'), null, 'port out of range');
  assert.equal(parseReply('LINKORA-PC-HERE/1 47824 nope 1', '10.0.0.7'), null, 'bad version');
  assert.equal(parseReply('LINKORA-PC-HERE/1 47824 1 x', ''), null, 'no source address');
  assert.equal(parseReply('LINKORA-PC-OFFER/1 47824 1 x', '10.0.0.7'), null, 'wrong tag');
  assert.equal(parseReply(undefined, '10.0.0.7'), null);
  assert.equal(broadcastFor('192.168.1.23', '255.255.255.0'), '192.168.1.255');
  assert.equal(broadcastFor('10.1.2.3', '255.255.0.0'), '10.1.255.255');
  assert.equal(broadcastFor('nonsense', '255.255.255.0'), null);
});

test('discovery finds a phone that answers the LAN probe', async () => {
  const responder = dgram.createSocket('udp4');
  await new Promise((resolve) => responder.bind(0, '127.0.0.1', resolve));
  const { port: probePort } = responder.address();
  responder.on('message', (message, rinfo) => {
    if (message.toString('utf8') !== 'LINKORA-PC-DISCOVER/1') return;
    responder.send('LINKORA-PC-HERE/1 47824 1 Pixel QA', rinfo.port, rinfo.address);
  });
  try {
    const result = await discoverPhones({
      port: probePort,
      targets: ['127.0.0.1'],
      timeoutMs: 400,
    });
    assert.equal(result.error, null);
    assert.deepEqual(result.phones, [
      { host: '127.0.0.1', port: 47824, protocolVersion: 1, label: 'Pixel QA' },
    ]);
  } finally {
    responder.close();
  }
});

test('the page discovers phones, selects one, and keeps a manual fallback', async () => {
  const controller = createController({ name: 'test-pc' });
  const ui = createUiServer(controller, {
    port: 0,
    discovery: async () => ({
      phones: [{ host: '10.0.0.7', port: 47824, protocolVersion: 1, label: 'Pixel QA' }],
      error: null,
    }),
  });
  await new Promise((resolve) => ui.server.listen(0, '127.0.0.1', resolve));
  const { port } = ui.server.address();
  try {
    const found = await request(port, '/api/discover');
    assert.equal(found.status, 200);
    assert.deepEqual((await found.json()).phones, [
      { host: '10.0.0.7', port: 47824, protocolVersion: 1, label: 'Pixel QA' },
    ]);

    const html = await (await request(port, '/')).text();
    assert.match(html, /id="phone-select"/);
    assert.match(html, /\/api\/discover/, 'the page scans the LAN itself');
    assert.match(html, /Enter an address manually/, 'manual entry stays available');
    assert.ok(!html.includes('192.168.1.42'), 'no stale default phone address');
    assert.ok(!/<input id="phone"[^>]*value="[^"]+"/.test(html), 'the address field starts empty');
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
  }
});

test('a cross-site page cannot pair through the loopback UI', async () => {
  const phone = await startFakePhone();
  const controller = createController({ name: 'test-pc' });
  const { ui, port } = await listenOnEphemeral(controller);
  try {
    const body = JSON.stringify({
      phone: '127.0.0.1',
      port: phone.port,
      code: DEFAULT_CODE,
    });
    const forged = await request(port, '/api/pair', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Origin: 'https://evil.example' },
      body,
    });
    assert.equal(forged.status, 403);
    assert.equal((await forged.json()).error, 'origin_not_allowed');

    const simple = await request(port, '/api/pair', {
      method: 'POST',
      headers: { 'Content-Type': 'text/plain' },
      body,
    });
    assert.equal(simple.status, 400, 'a preflight-free body is refused');

    const state = await (await request(port, '/api/state')).json();
    assert.equal(state.state, State.UNPAIRED);
    assert.equal(state.paired, false, 'no forged pairing happened');
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
    await phone.close();
  }
});

test('visual-QA fixes: single Non-root Android scope prefix, MariaDB 3307 fixture, and 390px overflow wrapping', async () => {
  assert.equal(
    formatNonRootScope('Non-root Android scope: shows Linkora-owned workloads only.'),
    'shows Linkora-owned workloads only.',
  );
  assert.match(formatNonRootScope(null), /^Shows Linkora-owned workloads/);
  assert.equal(formatNonRootScope('Custom phone limit note.'), 'Custom phone limit note.');

  const phone = await startFakePhone();
  const controller = createController({ name: 'test-pc' });
  const { ui, port } = await listenOnEphemeral(controller);
  try {
    await request(port, '/api/pair', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ phone: '127.0.0.1', port: phone.port, code: DEFAULT_CODE }),
    });
    const html = await (await request(port, '/')).text();
    assert.doesNotMatch(html, /Non-root Android scope:\s*Non-root Android scope:/i);
    assert.match(html, /<strong>Non-root Android scope:<\/strong>\s*shows Linkora-owned workloads only\./);
    assert.match(html, /class="host-banner-copy"/);
    assert.match(html, /<td>3307<\/td>/);
    assert.doesNotMatch(html, /<td>3306<\/td>/);

    const css = await (await request(port, '/app.css')).text();
    assert.match(css, /overflow-x:\s*clip/);
    assert.match(css, /\.host-banner-copy/);
    assert.match(css, /overflow-wrap:\s*anywhere/);
    assert.match(css, /grid-template-columns:\s*minmax\(0,\s*1fr\)/);
    assert.match(css, /\.nav-list[\s\S]*overflow-x:\s*auto/);

    const fallbackHtml = renderWorkspace({
      ...controller.snapshot(),
      report: {
        ...controller.snapshot().report,
        overview: {
          ...controller.snapshot().report.overview,
          nonRootScope: '',
        },
      },
    });
    assert.doesNotMatch(fallbackHtml, /Non-root Android scope:\s*Non-root Android scope:/i);
    assert.match(fallbackHtml, /<strong>Non-root Android scope:<\/strong>\s*Shows Linkora-owned workloads/);

    const banner = renderStatusBanner({
      state: State.CONNECTED,
      message: 'Connected to 192.168.100.249:47824.',
      phone: '192.168.100.249:47824',
      report: {
        at: '21:14:00',
        overview: {
          deviceModel: 'Samsung Galaxy Ultra Enterprise Edition 5G Long Name',
          androidVersion: 'Android 15 (API 35)',
          appVersion: '0.7.0-pc-control-qa',
        },
      },
    });
    assert.match(banner, /class="host-banner-copy"/);
    assert.match(banner, /Samsung Galaxy Ultra Enterprise Edition 5G Long Name/);
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
    await phone.close();
  }
});

test('unpaired Linkora Panel renders no fake Pixel, battery, thermal, or simulation warnings', async () => {
  const controller = createController({ name: 'test-pc' });
  const { ui, port } = await listenOnEphemeral(controller);
  try {
    const state = await (await request(port, '/api/state')).json();
    assert.equal(state.state, State.UNPAIRED);
    assert.equal(state.paired, false);
    assert.equal(state.report, null);
    assert.equal(state.simulated, false);
    assert.equal(state.provenance, null);

    const html = await (await request(port, '/')).text();
    assert.match(html, /Host: Android Phone/);
    assert.match(html, /Not Paired/);
    assert.match(html, /Android Phone Server Dashboard/);
    assert.match(html, /Not connected to a Linkora Android phone yet/);
    assert.doesNotMatch(
      html,
      /Google Pixel|Pixel 8|86%|31\.4|Thermal:\s*none|SIMULATED TEST DATA|test-fixture|is-simulated|simulation-warning/i,
    );
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
  }
});

test('fixture session visibly marks top bar, status banner, and overview as SIMULATED TEST DATA and resets on disconnect', async () => {
  const phone = await startFakePhone();
  const controller = createController({ name: 'test-pc' });
  const { ui, port } = await listenOnEphemeral(controller);
  try {
    const pairedRes = await request(port, '/api/pair', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ phone: '127.0.0.1', port: phone.port, code: DEFAULT_CODE }),
    });
    assert.equal(pairedRes.status, 200);
    const pairedState = await pairedRes.json();
    assert.equal(pairedState.simulated, true);
    assert.equal(pairedState.provenance, FIXTURE_PROVENANCE);
    assert.equal(pairedState.report.status.simulated, true);
    assert.equal(pairedState.report.status.provenance, FIXTURE_PROVENANCE);
    assert.equal(pairedState.report.overview.simulated, true);
    assert.equal(pairedState.report.overview.provenance, FIXTURE_PROVENANCE);

    const html = await (await request(port, '/')).text();
    assert.match(html, /<title>Linkora Panel — SIMULATED TEST DATA/);
    assert.match(html, /<body class="is-simulated">/);
    assert.match(html, /Simulated test-fixture session — SIMULATED TEST DATA, not connected to a real Android phone/);

    // Top bar never pretends it is a real paired Android phone.
    assert.doesNotMatch(html, /Host: Android Phone/);
    assert.doesNotMatch(html, /Connected to Phone Host/);
    assert.doesNotMatch(html, /Android Phone Server Dashboard/);
    assert.doesNotMatch(html, /Inspected live via signed Linkora RuntimePack/);
    assert.doesNotMatch(html, /Signed Extension Verified/);

    // Persistent warnings appear in top bar, status banner, and overview.
    assert.match(html, /id="topbar-meta"[\s\S]*SIMULATED TEST DATA/);
    assert.match(html, /id="simulation-warning"[\s\S]*SIMULATED TEST DATA — NOT A REAL PAIRED PHONE/);
    assert.match(html, /Transport: pct\/1 \(Test Fixture\)/);
    assert.match(html, /id="overview-simulation-warning"[\s\S]*SIMULATED TEST DATA — OVERVIEW FIXTURE/);
    assert.match(html, /Simulated Device Profile/);
    assert.match(html, /Simulated RAM \(Fixture\)/);
    assert.match(html, /Simulated Storage \(Fixture\)/);
    assert.match(html, /Simulated Power &amp; Thermal|Simulated Power & Thermal/);
    assert.match(html, /Fixture data \(not live\)/);
    assert.match(html, /Simulated Extension Fixture/);

    const clientJs = await (await request(port, '/app.js')).text();
    assert.match(clientJs, /detectSimulation/);
    assert.match(clientJs, /is-simulated/);
    assert.match(clientJs, /renderBrandSubtitle/);

    const css = await (await request(port, '/app.css')).text();
    assert.match(css, /\.badge-sim/);
    assert.match(css, /\.notice-sim/);
    assert.match(css, /\.host-banner-sim/);
    assert.match(css, /\.metric-card-sim/);

    // Disconnecting clears the fixture telemetry and simulation banners.
    const discRes = await request(port, '/api/disconnect', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: '{}',
    });
    assert.equal(discRes.status, 200);
    const discState = await discRes.json();
    assert.equal(discState.simulated, false);
    assert.equal(discState.provenance, null);
    assert.equal(discState.report, null);

    const unpairedHtml = await (await request(port, '/')).text();
    assert.doesNotMatch(unpairedHtml, /SIMULATED TEST DATA|Google Pixel 8|86%|31\.4|is-simulated/);
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
    await phone.close();
  }
});

test('real-phone sessions without simulation provenance remain unchanged and never fabricate telemetry', async () => {
  const realState = {
    state: State.CONNECTED,
    message: 'Connected to 192.168.1.50:47824.',
    name: 'test-pc',
    hostRole: 'android-phone',
    phoneHost: '192.168.1.50',
    phonePort: 47824,
    phone: '192.168.1.50:47824',
    paired: true,
    clientId: 'client-real-01',
    sessionId: 'session-real-00000001',
    logSource: 'all',
    logLimit: 80,
    lastAction: null,
    report: {
      at: '21:40:00',
      status: {
        kind: 'linkora-status',
        hostRole: 'android-phone',
        projectCount: 1,
        runtimeCount: 1,
        deviceModel: 'TECNO LG7n',
        androidVersion: 'Android 12',
        appVersion: '0.7.0',
        activeProject: 'node',
        activeServerRunning: false,
        tunnelState: 'stopped',
        capabilities: ['status.readonly'],
      },
      overview: {
        hostRole: 'android-phone',
        available: true,
        deviceModel: 'TECNO LG7n',
        manufacturer: 'TECNO',
        androidVersion: 'Android 12',
        sdkInt: 31,
        abis: ['arm64-v8a'],
        appVersion: '0.7.0',
        appVersionCode: 11,
        appUptimeSeconds: 120,
        ramTotalBytes: null,
        ramAvailableBytes: null,
        ramLowMemory: null,
        storageTotalBytes: null,
        storageAvailableBytes: null,
        batteryPercent: null,
        batteryCharging: null,
        batteryTemperatureC: null,
        thermalStatus: null,
        activeProjectName: 'my-site',
        activeProjectKind: 'node',
        activeServerRunning: false,
        hostingAccess: 'local_network',
        localNetworkUrl: 'http://192.168.1.50:8787',
        tunnelState: 'stopped',
        tunnelHostname: null,
        pairedClientsCount: 1,
        nonRootScope: 'Non-root Android scope: shows Linkora-owned workloads only.',
      },
      project: { active: 'my-site', projects: [] },
      runtime: {
        runtimes: [
          { id: 'node', displayName: 'Node.js', installState: 'installed', version: '24.22.1', phase: 'stopped', message: 'Ready', running: false },
        ],
      },
      processes: { processes: [] },
      storage: { available: false },
      network: { available: false },
      logs: { lines: [], total: 0, truncated: false },
      events: { events: [], total: 0 },
      database: { engine: 'mariadb', phase: 'stopped', running: false, port: 3307, message: 'Stopped' },
      devices: {
        available: true,
        extensionInstalled: true,
        extensionPackage: 'top.linkora.extension.pccontrol',
        extensionVersion: '0.1.0',
        extensionTrusted: true,
        protocolVersion: 1,
        listenerState: 'listening',
        lanAddress: '192.168.1.50',
        lanPort: 47824,
        sessionExpiresAtEpochMs: 1_800_001_800_000,
        currentClientId: 'client-real-01',
        pairedClients: [],
      },
      settings: { available: false },
    },
  };

  assert.deepEqual(detectSimulation(realState), { simulated: false, provenance: null });

  const ui = createUiServer({ snapshot: () => realState }, { port: 0 });
  await new Promise((resolve) => ui.server.listen(0, '127.0.0.1', resolve));
  const { port } = ui.server.address();
  try {
    const html = await (await request(port, '/')).text();
    assert.match(html, /<body>/);
    assert.match(html, /Host: Android Phone/);
    assert.match(html, /Connected to Phone Host/);
    assert.match(html, /Android Phone Server Dashboard/);
    assert.match(html, /TECNO LG7n/);
    assert.match(html, /Unavailable/);
    assert.match(html, /No thermal sensors reported/);
    assert.match(html, /Inspected live via signed Linkora RuntimePack verification on Android\./);
    assert.match(html, /Signed Extension Verified/);
    assert.doesNotMatch(
      html,
      /SIMULATED TEST DATA|Test Fixture|is-simulated|simulation-warning|Google Pixel|86%|31\.4/,
    );
  } finally {
    await new Promise((resolve) => ui.server.close(resolve));
  }
});

test('simulation provenance handles status-only, overview-only, explicit live tags, and XSS escaping', () => {
  const statusOnly = {
    state: State.CONNECTED,
    paired: true,
    phone: '127.0.0.1:47824',
    message: 'Connected',
    report: {
      status: { simulated: true, provenance: 'test-fixture', deviceModel: 'Fixture Phone' },
      overview: null,
    },
  };
  assert.deepEqual(detectSimulation(statusOnly), { simulated: true, provenance: 'test-fixture' });
  assert.match(renderTopbarMeta(statusOnly), /SIMULATED TEST DATA/);
  assert.match(renderStatusBanner(statusOnly), /SIMULATED TEST DATA/);
  assert.match(renderWorkspace(statusOnly), /SIMULATED TEST DATA — OVERVIEW FIXTURE/);
  assert.match(renderBrandSubtitle(statusOnly), /SIMULATED TEST DATA/);

  const overviewOnly = {
    state: State.CONNECTED,
    paired: true,
    phone: '127.0.0.1:47824',
    message: 'Connected',
    report: {
      overview: { provenance: 'simulated', deviceModel: 'Fixture Phone' },
    },
  };
  assert.deepEqual(detectSimulation(overviewOnly), { simulated: true, provenance: 'simulated' });
  assert.match(renderStatusBanner(overviewOnly), /SIMULATED TEST DATA/);

  const explicitLive = {
    state: State.CONNECTED,
    paired: true,
    report: {
      status: { simulated: false, provenance: 'live' },
      overview: { simulated: false, provenance: 'live' },
    },
  };
  assert.deepEqual(detectSimulation(explicitLive), { simulated: false, provenance: null });

  const xssState = {
    state: State.CONNECTED,
    paired: true,
    phone: '127.0.0.1:47824',
    message: 'Connected',
    report: {
      status: { simulated: true, provenance: '<img src=x onerror=alert(1)>' },
      overview: { deviceModel: 'Fixture Phone' },
    },
  };
  const escapedHtml = renderWorkspace(xssState);
  assert.doesNotMatch(escapedHtml, /<img\b/i);
  assert.match(escapedHtml, /&lt;img src=x onerror=alert\(1\)&gt;/);
});
