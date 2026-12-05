// A stand-in for the phone, built from the same protocol primitives as the
// companion and mirroring pc-control-contract's PcControlTransportEngine:
// one request per connection, pairing proof, signed reads, and the error codes
// the real engine returns. It exists so the companion's pairing, reads and
// state mapping can be exercised without a router or a device.

import crypto from 'node:crypto';
import http from 'node:http';

import {
  PAIR_ACK_KIND,
  PAIR_PATH,
  PATHS,
  base64url,
  decodeEnvelope,
  deviceSecret,
  encodeEnvelope,
  pairAckProof,
  pairRequestProof,
  pairingKey,
  sealResponse,
} from '../../lib/protocol.js';

export const DEFAULT_CODE = 'ABCD2345';
export const SESSION_ID = 'session-fixed-00000001';
export const SERVER_ID = 'server-fake-01';
export const FIXTURE_PROVENANCE = 'test-fixture';

const PAYLOADS = {
  [PATHS.status]: {
    kind: 'linkora-status',
    hostRole: 'android-phone',
    simulated: true,
    provenance: FIXTURE_PROVENANCE,
    projectCount: 1,
    runtimeCount: 2,
    deviceModel: 'Google Pixel 8',
    androidVersion: 'Android 15',
    appVersion: '0.7.0',
    activeProject: 'node',
    activeServerRunning: true,
    tunnelState: 'stopped',
    capabilities: ['status.readonly', 'servers.manage'],
  },
  [PATHS.overview]: {
    hostRole: 'android-phone',
    simulated: true,
    provenance: FIXTURE_PROVENANCE,
    available: true,
    deviceModel: 'Google Pixel 8',
    manufacturer: 'Google',
    androidVersion: 'Android 15',
    sdkInt: 35,
    abis: ['arm64-v8a'],
    appVersion: '0.7.0',
    appVersionCode: 11,
    appUptimeSeconds: 245,
    ramTotalBytes: 8_589_934_592,
    ramAvailableBytes: 3_221_225_472,
    ramLowMemory: false,
    storageTotalBytes: 128_000_000_000,
    storageAvailableBytes: 54_000_000_000,
    batteryPercent: 86,
    batteryCharging: true,
    batteryTemperatureC: '31.4',
    thermalStatus: 'none',
    activeProjectName: 'hello-node',
    activeProjectKind: 'node',
    activeServerRunning: true,
    hostingAccess: 'local_network',
    localNetworkUrl: 'http://192.168.1.20:8787',
    tunnelState: 'stopped',
    tunnelHostname: null,
    pairedClientsCount: 1,
    nonRootScope: 'Non-root Android scope: shows Linkora-owned workloads only.',
  },
  [PATHS.projects]: {
    active: 'hello-node',
    projects: [
      {
        name: 'hello-node',
        kind: 'node',
        location: '/storage/emulated/0/Linkora/projects/hello-node',
        entryPoint: 'index.js',
        fileCount: 3,
        localUrl: 'http://127.0.0.1:3000',
        runtimeReady: true,
        running: true,
      },
    ],
  },
  [PATHS.runtime]: {
    runtimes: [
      {
        id: 'node',
        displayName: 'Node.js',
        installState: 'installed',
        version: '24.22.1',
        phase: 'ready',
        message: 'Node 22 ready',
        running: true,
        port: 8787,
      },
    ],
  },
  [PATHS.processes]: {
    scopeNote: 'Non-root Android scope: Linkora-owned processes only.',
    processes: [
      {
        pid: 4120,
        parentPid: 800,
        role: 'linkora-app',
        name: 'top.linkora.mobile',
        state: 'sleeping',
        threads: 24,
        rssKb: 112000,
        uptimeSeconds: 245,
        command: 'top.linkora.mobile',
      },
    ],
  },
  [PATHS.storage]: {
    available: true,
    volumeTotalBytes: 128_000_000_000,
    volumeAvailableBytes: 54_000_000_000,
    volumeFreeBytes: 55_000_000_000,
    appPrivateBytes: 42_000_000,
    nodeProjectsBytes: 12_000_000,
    phpProjectsBytes: 0,
    mariaDbDataBytes: 18_000_000,
    cacheBytes: 4_000_000,
    runtimeDownloadsBytes: 0,
    scopeNote: 'Internal app storage via StatFs and Linkora directories only.',
  },
  [PATHS.network]: {
    available: true,
    hostingAccess: 'local_network',
    bindHost: '0.0.0.0',
    localNetworkUrl: 'http://192.168.1.20:8787',
    activeTransport: 'wifi',
    interfaces: [{ name: 'wlan0', ipv4: '192.168.1.20', ipv6: null, siteLocal: true, up: true }],
    ports: [{ port: 8787, protocol: 'TCP/HTTP', service: 'project-node', bindHost: '0.0.0.0', listening: true, scope: 'lan' }],
    tunnelState: 'stopped',
    tunnelHostname: null,
    scopeNote: 'Non-root SELinux blocks global /proc/net; lists Linkora-owned ports.',
  },
  [PATHS.logs]: {
    lines: [
      { source: 'node', text: 'listening on 3000' },
      { source: 'database', text: 'ready for connections' },
    ],
    total: 2,
    truncated: false,
  },
  [PATHS.events]: {
    events: [
      { type: 'pairing_succeeded', outcome: 'ok', subject: 'test-pc', atEpochMs: 1_800_000_000_000 },
    ],
    total: 1,
  },
  [PATHS.database]: {
    engine: 'mariadb',
    phase: 'ready',
    running: true,
    port: 3307,
    message: 'Accepting connections',
  },
  [PATHS.devices]: {
    available: true,
    extensionInstalled: true,
    extensionPackage: 'top.linkora.extension.pccontrol',
    extensionVersion: '0.1.0',
    extensionTrusted: true,
    protocolVersion: 1,
    listenerState: 'listening',
    lanAddress: '192.168.1.20',
    lanPort: 47824,
    sessionExpiresAtEpochMs: 1_800_001_800_000,
    currentClientId: 'client-1',
    pairedClients: [],
  },
  [PATHS.settings]: {
    available: true,
    appMode: 'linkora_managed',
    hostingAccess: 'local_network',
    bindHost: '0.0.0.0',
    localPort: 8787,
    activeProjectKind: 'node',
    launchCommand: 'node index.js',
    appVersion: '0.7.0',
    protocolVersion: 1,
    sessionDurationMinutes: 30,
    extensionInstalled: true,
  },
};

/**
 * Starts the fake phone.
 *
 * mode: 'on' | 'disabled' | 'expired' | 'unauthorized'
 */
export const MANAGEMENT_REPLIES = {
  [PATHS.serverStart]: { action: 'server.start', accepted: true, runtime: 'node', message: 'Start requested for the node server.' },
  [PATHS.serverStop]: { action: 'server.stop', accepted: true, runtime: 'node', message: 'Stop requested for the node server.' },
  [PATHS.serverRestart]: { action: 'server.restart', accepted: true, runtime: 'node', message: 'Restart requested for the node server.' },
  [PATHS.databaseStart]: { action: 'database.start', accepted: true, runtime: 'database', message: 'Start requested for MariaDB.' },
  [PATHS.databaseStop]: { action: 'database.stop', accepted: true, runtime: 'database', message: 'Stop requested for MariaDB.' },
};

export async function startFakePhone({ code = DEFAULT_CODE, mode = 'on', manage = true } = {}) {
  let manageEnabled = manage;
  const hosts = [];
  const commands = [];
  const seen = new Set();
  const server = http.createServer((request, response) => {
    const chunks = [];
    request.on('data', (chunk) => chunks.push(chunk));
    request.on('end', () => {
      hosts.push({ method: request.method, url: request.url, headers: request.headers });
      const body = Buffer.concat(chunks).toString('utf8');
      const reply = handle(request, body);
      response.writeHead(reply.status, { 'Content-Type': 'application/x-pc-control' });
      response.end(reply.body);
    });
  });

  const pairing = {
    key: pairingKey(code),
    serverKeys: crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' }),
    pairingOpen: true,
    secrets: new Map(),
  };

  function handle(request, body) {
    const url = new URL(request.url, 'http://phone.invalid');
    if (request.method === 'POST' && url.pathname === PAIR_PATH) return handlePair(body);
    return handleRead(request, url);
  }

  function handlePair(body) {
    if (mode === 'disabled') return error(401, 'transport_disabled');
    if (mode === 'expired') return error(401, 'transport_session_expired');
    if (!pairing.pairingOpen) return error(401, 'transport_pairing_closed');
    const envelope = decode(body);
    if (envelope.kind !== 'pair') return error(400, 'transport_malformed');
    const expected = pairRequestProof(
      pairing.key,
      envelope.clientId,
      envelope.clientName,
      envelope.clientPublic,
      Number(envelope.ts),
      envelope.nonce,
    );
    if (!safeEqual(expected, envelope.proof)) return error(401, 'transport_pairing_denied');
    if (seen.has(`pair:${envelope.nonce}`)) return error(409, 'transport_replay');
    seen.add(`pair:${envelope.nonce}`);

    const serverPublic = base64url(pairing.serverKeys.publicKey.export({ type: 'spki', format: 'der' }));
    const clientPublic = crypto.createPublicKey({
      key: Buffer.from(envelope.clientPublic, 'base64url'),
      format: 'der',
      type: 'spki',
    });
    const shared = crypto.diffieHellman({
      privateKey: pairing.serverKeys.privateKey,
      publicKey: clientPublic,
    });
    pairing.secrets.set(envelope.clientId, deviceSecret(shared, envelope.clientId, SERVER_ID));

    return ok(
      encodeEnvelope({
        kind: PAIR_ACK_KIND,
        clientId: envelope.clientId,
        serverId: SERVER_ID,
        serverPublic,
        nonce: envelope.nonce,
        proof: pairAckProof(
          pairing.key,
          envelope.clientId,
          envelope.clientPublic,
          serverPublic,
          envelope.nonce,
        ),
        sessionId: SESSION_ID,
      }),
    );
  }

  function handleRead(request, url) {
    if (mode === 'disabled') return error(403, 'transport_disabled');
    if (mode === 'expired') return error(403, 'transport_session_expired');
    const token = request.headers['x-linkora-request'];
    if (!token) return error(401, 'transport_unauthorized');
    const envelope = decodeToken(token);    if (envelope.path !== url.pathname || envelope.method !== request.method) {
      return error(401, 'transport_unauthorized');
    }
    if (envelope.sessionId !== SESSION_ID) return error(401, 'transport_unauthorized');
    const secret = pairing.secrets.get(envelope.clientId);
    if (!secret) return error(401, 'transport_unauthorized');
    if (Math.abs(Date.now() - Number(envelope.ts)) > 60_000) return error(409, 'transport_stale');
    if (seen.has(`read:${envelope.nonce}`)) return error(409, 'transport_replay');
    seen.add(`read:${envelope.nonce}`);
    if (mode === 'unauthorized') return error(401, 'transport_unauthorized');
    const management = MANAGEMENT_REPLIES[url.pathname];
    if (management) {
      if (request.method !== 'POST') return error(405, 'transport_method_not_allowed');
      commands.push({
        method: request.method,
        path: url.pathname,
        bodyLength: request.headers['content-length'] ? Number(request.headers['content-length']) : 0,
      });
      const accepted = manageEnabled && management.accepted;
      const status = accepted ? 200 : 403;
      const payload = accepted
        ? { ...management, at: Date.now() }
        : {
            action: management.action,
            accepted: false,
            runtime: 'none',
            error: 'transport_capability_denied',
            message: 'Management capability is not available for this paired PC.',
            at: Date.now(),
          };
      const sealed = sealResponse(secret, envelope.clientId, envelope.nonce, status, JSON.stringify(payload));
      return {
        status,
        body: encodeEnvelope({
          kind: 'response',
          clientId: envelope.clientId,
          nonce: envelope.nonce,
          status: String(status),
          cipher: sealed.cipher,
          serverProof: sealed.serverProof,
        }),
      };
    }
    let payload = PAYLOADS[url.pathname];
    if (url.pathname === PATHS.logs && payload) {
      const src = envelope.source;
      const lines = src && src !== 'all'
        ? payload.lines.filter((line) => line.source === src)
        : payload.lines;
      payload = { ...payload, source: src || 'all', lines, total: lines.length };
    }
    if (payload === PAYLOADS[PATHS.status] && !manageEnabled) {
      payload = { ...payload, capabilities: ['status.readonly'] };
    }
    if (!payload) return error(404, 'transport_not_found');
    const sealed = sealResponse(secret, envelope.clientId, envelope.nonce, 200, JSON.stringify(payload));
    return ok(
      encodeEnvelope({
        kind: 'response',
        clientId: envelope.clientId,
        nonce: envelope.nonce,
        status: '200',
        cipher: sealed.cipher,
        serverProof: sealed.serverProof,
      }),
    );
  }

  function decode(text) {
    return decodeEnvelope(text);
  }

  // The wire header carries the envelope's base64url form.
  function decodeToken(token) {
    return decodeEnvelope(Buffer.from(token, 'base64url').toString('utf8'));
  }

  function ok(body) {
    return { status: 200, body };
  }

  function error(status, code) {
    return {
      status,
      body: encodeEnvelope({ kind: 'error', status: String(status), error: code }),
    };
  }

  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  return {
    port,
    hosts,
    commands,
    pairing,
    close: () => new Promise((resolve) => server.close(resolve)),
    setMode(next) {
      mode = next;
    },
    setManage(next) {
      manageEnabled = next;
    },
    closePairingWindow() {
      pairing.pairingOpen = false;
    },
  };
}

function safeEqual(a, b) {
  const left = Buffer.from(String(a));
  const right = Buffer.from(String(b));
  return left.length === right.length && crypto.timingSafeEqual(left, right);
}
