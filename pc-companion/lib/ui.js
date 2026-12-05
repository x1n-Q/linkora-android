// Localhost web server for Linkora Panel.
//
// Binds to 127.0.0.1 only: the Android phone is reached outbound over the LAN
// and nothing external can open this loopback dashboard. Pairing codes and
// device secrets travel only in JSON bodies, never URLs or disk files.

import fs from 'node:fs';
import http from 'node:http';
import { discoverPhones } from './discovery.js';
import { ACTIONS } from './protocol.js';
import {
  detectSimulation,
  escapeHtml,
  renderBrandSubtitle,
  renderNavRail,
  renderTopbarMeta,
  renderWorkspace,
} from './panel-renderer.js';

export const UI_HOST = '127.0.0.1';
export const DEFAULT_UI_PORT = 47825;

const MAX_BODY_BYTES = 4096;

const PANEL_CSS = fs.readFileSync(new URL('./panel-styles.css', import.meta.url), 'utf8');
const PANEL_CLIENT_JS = fs.readFileSync(new URL('./panel-client.js', import.meta.url), 'utf8');
const PANEL_RENDERER_JS = fs.readFileSync(new URL('./panel-renderer.js', import.meta.url), 'utf8');

/** Terminal states surfaced to the operator. */
export const State = Object.freeze({
  UNPAIRED: 'unpaired',
  PAIRING: 'pairing',
  CONNECTED: 'connected',
  REVOKED: 'revoked',
  EXPIRED: 'expired',
  DISCONNECTED: 'disconnected',
});

const REVOKED_CODES = new Set(['transport_unauthorized', 'transport_disabled']);
const EXPIRED_CODES = new Set(['transport_session_expired']);

export function classifyError(code) {
  if (REVOKED_CODES.has(code)) return State.REVOKED;
  if (EXPIRED_CODES.has(code)) return State.EXPIRED;
  return State.DISCONNECTED;
}

/**
 * Creates the Linkora Panel HTTP server.
 * `controller` supplies state and phone actions.
 * `discovery` is injectable for offline unit tests.
 */
export function createUiServer(
  controller,
  { port = DEFAULT_UI_PORT, discovery = discoverPhones } = {},
) {
  let discoveryRun = null;
  const server = http.createServer((request, response) => {
    if (!isLocalHost(request.headers.host, request.socket.localPort)) {
      respondJson(response, 403, { error: 'host_not_allowed' });
      return;
    }
    const url = new URL(request.url ?? '/', `http://${UI_HOST}:${port}`);

    if (request.method === 'GET' && url.pathname === '/') {
      const state = controller.snapshot();
      const html = renderPage(state);
      response.writeHead(200, {
        'Content-Type': 'text/html; charset=utf-8',
        'Cache-Control': 'no-store',
        'X-Frame-Options': 'DENY',
        'X-Content-Type-Options': 'nosniff',
        'Content-Security-Policy':
          "default-src 'none'; style-src 'self'; script-src 'self'; img-src 'self'; " +
          "connect-src 'self'; form-action 'none'; base-uri 'none'",
      });
      response.end(html);
      return;
    }

    if (request.method === 'GET' && url.pathname === '/app.css') {
      respondStatic(response, 'text/css; charset=utf-8', PANEL_CSS);
      return;
    }

    if (request.method === 'GET' && url.pathname === '/app.js') {
      respondStatic(response, 'application/javascript; charset=utf-8', PANEL_CLIENT_JS);
      return;
    }

    if (request.method === 'GET' && url.pathname === '/panel-renderer.js') {
      respondStatic(response, 'application/javascript; charset=utf-8', PANEL_RENDERER_JS);
      return;
    }

    if (request.method === 'GET' && url.pathname === '/protocol.js') {
      respondStatic(
        response,
        'application/javascript; charset=utf-8',
        // Browser panel needs only MANAGE_CAPABILITY constant from protocol.js without Node crypto imports.
        "export const MANAGE_CAPABILITY = 'servers.manage';\n",
      );
      return;
    }

    if (request.method === 'GET' && url.pathname === '/api/state') {
      respondJson(response, 200, controller.snapshot());
      return;
    }

    if (request.method === 'GET' && url.pathname === '/api/discover') {
      if (!discoveryRun) {
        discoveryRun = Promise.resolve()
          .then(() => discovery())
          .catch((error) => ({ phones: [], error: error.code || 'discovery_failed' }))
          .then((result) => {
            const timer = setTimeout(() => {
              discoveryRun = null;
            }, 2000);
            timer.unref?.();
            return result;
          });
      }
      discoveryRun.then((result) =>
        respondJson(response, 200, {
          phones: Array.isArray(result.phones) ? result.phones : [],
          error: result.error || null,
        }),
      );
      return;
    }

    if (request.method === 'POST' && url.pathname === '/api/pair') {
      if (!acceptsPost(request, response, port)) return;
      readBody(request)
        .then((body) => controller.pair(body))
        .then((result) => respondJson(response, 200, result))
        .catch((error) => respondJson(response, 400, { error: error.code || 'pairing_failed', message: error.message }))
        .catch(() => respondJson(response, 500, { error: 'internal' }));
      return;
    }

    if (request.method === 'POST' && url.pathname === '/api/action') {
      if (!acceptsPost(request, response, port)) return;
      readBody(request)
        .then((body) => {
          const action = String(body.action || '');
          if (!Object.hasOwn(ACTIONS, action)) {
            const error = new Error('That management action is not allowed.');
            error.code = 'action_not_allowed';
            throw error;
          }
          return controller.command(action);
        })
        .then((state) => respondJson(response, 200, state))
        .catch((error) =>
          respondJson(response, 400, { error: error.code || 'action_failed', message: error.message }),
        )
        .catch(() => respondJson(response, 500, { error: 'internal' }));
      return;
    }

    if (request.method === 'POST' && url.pathname === '/api/refresh') {
      if (!acceptsPost(request, response, port)) return;
      readBody(request)
        .then((body) => controller.refresh(body))
        .then((state) => respondJson(response, 200, state))
        .catch((error) => respondJson(response, 400, { error: error.code || 'refresh_failed', message: error.message }));
      return;
    }

    if (request.method === 'POST' && url.pathname === '/api/disconnect') {
      if (!acceptsPost(request, response, port)) return;
      readBody(request)
        .then(() => controller.disconnect())
        .then((state) => respondJson(response, 200, state))
        .catch((error) => respondJson(response, 400, { error: error.code || 'disconnect_failed', message: error.message }));
      return;
    }

    respondJson(response, 404, { error: 'not_found' });
  });

  return {
    server,
    listen() {
      return new Promise((resolve, reject) => {
        server.once('error', reject);
        server.listen(port, UI_HOST, () => {
          server.removeListener('error', reject);
          resolve(server.address());
        });
      });
    },
    close() {
      return new Promise((resolve) => server.close(() => resolve()));
    },
  };
}

/**
 * Refuses state-changing requests a hostile page could forge.
 *
 * A cross-site page can post a "simple" text/plain body to loopback without a
 * CORS preflight. Requiring application/json forces a preflight this server
 * never grants, and a present Origin must be this page's own address.
 */
function acceptsPost(request, response, port) {
  const contentType = String(request.headers['content-type'] || '')
    .split(';')[0]
    .trim()
    .toLowerCase();
  if (contentType !== 'application/json') {
    respondJson(response, 400, {
      error: 'request_not_json',
      message: 'Send the request as JSON.',
    });
    return false;
  }
  const origin = request.headers.origin;
  if (origin !== undefined) {
    const actual = port || request.socket.localPort;
    const allowed = new Set([
      `http://127.0.0.1:${actual}`,
      `http://localhost:${actual}`,
      `http://[::1]:${actual}`,
    ]);
    if (!allowed.has(String(origin).trim().toLowerCase())) {
      respondJson(response, 403, { error: 'origin_not_allowed' });
      return false;
    }
  }
  return true;
}

function respondStatic(response, contentType, body) {
  response.writeHead(200, {
    'Content-Type': contentType,
    'Cache-Control': 'no-store',
    'X-Content-Type-Options': 'nosniff',
    'Referrer-Policy': 'no-referrer',
  });
  response.end(body);
}

function respondJson(response, status, payload) {
  response.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    'X-Content-Type-Options': 'nosniff',
    'Referrer-Policy': 'no-referrer',
  });
  response.end(JSON.stringify(payload));
}

function readBody(request) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    request.on('data', (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        reject(new Error('Request body too large.'));
        request.destroy();
        return;
      }
      chunks.push(chunk);
    });
    request.on('end', () => {
      try {
        const text = Buffer.concat(chunks).toString('utf8');
        resolve(text ? JSON.parse(text) : {});
      } catch {
        reject(new Error('Request body must be JSON.'));
      }
    });
    request.on('error', reject);
  });
}

function renderPage(state) {
  const sim = detectSimulation(state);
  const titleSuffix = sim.simulated
    ? `SIMULATED TEST DATA (${state.phone || 'Test Fixture'})`
    : state.phone || 'Android Phone Host';
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Linkora Panel — ${escapeHtml(titleSuffix)}</title>
<link rel="stylesheet" href="/app.css">
</head>
<body${sim.simulated ? ' class="is-simulated"' : ''}>
  <header class="topbar">
    <div class="topbar-inner">
      <div class="brand-lockup">
        <span class="brand-mark" aria-hidden="true">
          <svg viewBox="0 0 60 74" fill="none" xmlns="http://www.w3.org/2000/svg">
            <path d="M6,0H20V43L24,39L53,73H35L20,55V73H6Z" fill="#813C42"/>
            <path d="M24,33L37,19H55L33,43Z" fill="#813C42"/>
          </svg>
        </span>
        <div>
          <div class="brand-title">Linkora Panel</div>
          <div class="brand-sub" id="brand-sub">${escapeHtml(renderBrandSubtitle(state))}</div>
        </div>
      </div>
      <div class="topbar-meta" id="topbar-meta">${renderTopbarMeta(state)}</div>
    </div>
  </header>

  <div class="shell">
    <aside class="rail" id="nav-rail">${renderNavRail(state, 'overview')}</aside>
    <main class="main-col" id="panel-workspace">
      ${renderWorkspace(state, 'overview')}
    </main>
  </div>

  <script type="module" src="/app.js"></script>
</body>
</html>`;
}

/** Only loopback Host headers are served; everything else is refused. */
export function isLocalHost(hostHeader, port) {
  if (typeof hostHeader !== 'string' || hostHeader.length === 0) return false;
  const allowed = new Set([
    `127.0.0.1:${port}`,
    `localhost:${port}`,
    `[::1]:${port}`,
  ]);
  return allowed.has(hostHeader.toLowerCase());
}
