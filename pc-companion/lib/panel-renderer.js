// Shared isothermal Linkora Panel view renderer used by both the SSR HTTP
// server (lib/ui.js) and browser updates (lib/panel-client.js).
// Zero Node imports, zero inline script output; every dynamic value passes
// through escapeHtml().

import { MANAGE_CAPABILITY } from './protocol.js';

export const PANEL_TABS = Object.freeze([
  { id: 'overview', label: 'Overview' },
  { id: 'projects', label: 'Projects' },
  { id: 'runtimes', label: 'Runtimes' },
  { id: 'processes', label: 'Processes' },
  { id: 'storage', label: 'Storage' },
  { id: 'network', label: 'Network & Ports' },
  { id: 'logs', label: 'Logs & Events' },
  { id: 'devices', label: 'Device & Connection' },
  { id: 'settings', label: 'Settings' },
]);

const LOG_SOURCES = ['all', 'static', 'node', 'php', 'database', 'connector'];
const SIMULATED_PROVENANCE_TAGS = new Set([
  'test-fixture',
  'simulated',
  'simulated-test-fixture',
  'fixture',
  'fake',
  'mock',
]);

function provenanceOfPayload(payload) {
  if (!payload || typeof payload !== 'object') return null;
  const raw = typeof payload.provenance === 'string' ? payload.provenance.trim().toLowerCase() : '';
  if (raw && SIMULATED_PROVENANCE_TAGS.has(raw)) {
    return raw;
  }
  if (payload.simulated === true) {
    return raw && raw !== 'live' && raw !== 'real' ? raw : 'simulated';
  }
  return null;
}

/**
 * Detects whether the current state or phone report carries test-fixture /
 * simulation provenance. Never flags normal unpaired or live phone sessions.
 */
export function detectSimulation(state) {
  if (!state || typeof state !== 'object') {
    return { simulated: false, provenance: null };
  }
  for (const candidate of [state, state.report, state.report?.status, state.report?.overview]) {
    const provenance = provenanceOfPayload(candidate);
    if (provenance) {
      return { simulated: true, provenance };
    }
  }
  return { simulated: false, provenance: null };
}

export function renderBrandSubtitle(state) {
  return detectSimulation(state).simulated
    ? 'Simulated test-fixture session — SIMULATED TEST DATA, not connected to a real Android phone'
    : 'Remote dashboard for phone-hosted projects & runtimes';
}

export function escapeHtml(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

export function formatBytes(bytes) {
  if (bytes === null || bytes === undefined || Number.isNaN(Number(bytes))) return 'Unavailable';
  const value = Number(bytes);
  if (value >= 1024 ** 3) return `${(value / 1024 ** 3).toFixed(2)} GB`;
  if (value >= 1024 ** 2) return `${(value / 1024 ** 2).toFixed(1)} MB`;
  if (value >= 1024) return `${(value / 1024).toFixed(1)} KB`;
  return `${Math.round(value)} B`;
}

export function formatDuration(seconds) {
  if (seconds === null || seconds === undefined || Number.isNaN(Number(seconds))) return '—';
  const total = Math.max(0, Math.floor(Number(seconds)));
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  if (h > 0) return `${h}h ${m}m`;
  if (m > 0) return `${m}m ${s}s`;
  return `${s}s`;
}

export function formatTimestamp(epochMs) {
  if (!epochMs) return '—';
  try {
    return new Date(Number(epochMs)).toLocaleString();
  } catch {
    return String(epochMs);
  }
}

export function stateTone(state, simulated = false) {
  switch (state) {
    case 'connected':
      return simulated ? 'badge-warn' : 'badge-ok';
    case 'pairing':
      return 'badge-warn';
    case 'revoked':
    case 'expired':
    case 'disconnected':
      return 'badge-danger';
    default:
      return '';
  }
}

export function stateTitle(state, simulated = false) {
  switch (state) {
    case 'connected':
      return simulated ? 'Simulated Fixture Session' : 'Connected to Phone Host';
    case 'pairing':
      return 'Pairing';
    case 'revoked':
      return 'Access Revoked';
    case 'expired':
      return 'Session Expired';
    case 'disconnected':
      return simulated ? 'Fixture Offline' : 'Phone Offline';
    default:
      return 'Not Paired';
  }
}

export function renderTopbarMeta(state) {
  const sim = detectSimulation(state);
  const hostName =
    state.report?.overview?.deviceModel || state.report?.status?.deviceModel || state.phone || 'No phone paired';
  const activeKind = state.report?.project?.active;
  const hostBadges = sim.simulated
    ? `<span class="badge badge-sim" role="status">SIMULATED TEST DATA</span>
       <span class="badge badge-warn">Source: Test Fixture (Not a Real Phone)</span>`
    : '<span class="badge badge-brand">Host: Android Phone</span>';
  const endpointBadge = sim.simulated
    ? `<span class="badge badge-warn">Fixture: ${escapeHtml(hostName)}</span>`
    : `<span class="badge">${escapeHtml(hostName)}</span>`;
  return `
    ${hostBadges}
    <span class="badge ${stateTone(state.state, sim.simulated)}">${escapeHtml(stateTitle(state.state, sim.simulated))}</span>
    ${endpointBadge}
    ${activeKind ? `<span class="badge">Active: ${escapeHtml(activeKind)}</span>` : ''}
    ${state.paired ? '<button type="button" id="refresh-btn" class="btn btn-secondary btn-sm">Refresh</button>' : ''}
    ${state.paired ? '<button type="button" id="disconnect-btn" class="btn btn-danger btn-sm">Disconnect</button>' : ''}
  `;
}

export function renderNavRail(state, activeTab = 'overview') {
  const report = state.report;
  const counts = {
    projects: report?.project?.projects?.length,
    runtimes: report?.runtime?.runtimes?.length,
    processes: report?.processes?.processes?.length,
    logs: (report?.logs?.lines?.length || 0) + (report?.events?.events?.length || 0) || undefined,
    devices: report?.devices?.pairedClients?.length,
  };
  return `
    <div class="rail-label">Phone Views</div>
    <nav class="nav-list" aria-label="Linkora Panel sections">
      ${PANEL_TABS.map((tab) => {
        const count = counts[tab.id];
        return `
          <button
            type="button"
            class="nav-tab${tab.id === activeTab ? ' is-active' : ''}"
            data-tab="${tab.id}"
            aria-current="${tab.id === activeTab ? 'page' : 'false'}">
            <span>${escapeHtml(tab.label)}</span>
            ${count !== undefined ? `<span class="nav-count">${escapeHtml(count)}</span>` : ''}
          </button>
        `;
      }).join('')}
    </nav>
  `;
}

export function renderPairPanel(state) {
  const hiddenAttr = state.state === 'connected' && state.paired ? ' hidden' : '';
  return `
    <section class="card" id="pair-card"${hiddenAttr}>
      <div class="card-head">
        <div>
          <h2 class="card-title">Pair with Linkora Android Phone</h2>
          <p class="card-subtitle">Linkora runs all projects and runtimes on the Android phone. This PC panel opens on loopback only and stores no secrets on disk.</p>
        </div>
        ${state.state === 'revoked' || state.state === 'expired'
          ? `<span class="badge badge-danger">${escapeHtml(stateTitle(state.state))}</span>`
          : ''}
      </div>
      <form id="pair-form" class="pair-grid" autocomplete="off">
        <div class="field">
          <label for="phone-select">Phones on LAN</label>
          <select id="phone-select" name="phoneSelect" data-discover-url="/api/discover">
            <option value="">Scanning local network…</option>
            <option value="__manual">Enter an address manually</option>
          </select>
        </div>
        <div class="field">
          <label for="phone">Phone IPv4 address</label>
          <input id="phone" name="phone" placeholder="192.168.x.x" value="">
        </div>
        <div class="field">
          <label for="port">Port</label>
          <input id="port" name="port" value="${escapeHtml(state.phonePort || 47824)}">
        </div>
        <div class="field">
          <label for="code">8-character pairing code</label>
          <input id="code" name="code" placeholder="Shown on phone" maxlength="16">
        </div>
        <div class="field">
          <label for="pcName">This PC name</label>
          <input id="pcName" name="name" value="${escapeHtml(state.name)}">
        </div>
        <div class="btn-row">
          <button type="submit" id="pair-submit" class="btn">Pair Phone</button>
          <button type="button" id="discover" class="btn btn-secondary" data-discover-url="/api/discover">Scan LAN</button>
        </div>
      </form>
      <p id="discover-status" class="meta"></p>
      <p id="pair-error" class="notice notice-error" hidden></p>
    </section>
  `;
}

export function renderStatusBanner(state) {
  const sim = detectSimulation(state);
  const toneClass =
    state.state === 'revoked' || state.state === 'expired' || state.state === 'disconnected'
      ? 'notice-error'
      : '';
  const deviceLabel = state.report?.overview
    ? `${state.report.overview.deviceModel} · ${state.report.overview.androidVersion} · Linkora ${state.report.overview.appVersion}`
    : state.report?.status?.deviceModel
      ? `${state.report.status.deviceModel} · ${state.report.status.androidVersion || 'Android'} · Linkora ${state.report.status.appVersion || 'unknown'}`
      : state.phone || 'Waiting for paired phone telemetry';
  const bannerTitle = sim.simulated
    ? 'Simulated Test Fixture Dashboard (Not a Real Phone)'
    : 'Android Phone Server Dashboard';
  const bannerMeta = sim.simulated
    ? `Fixture endpoint ${state.phone || 'local'} · Simulated profile: ${deviceLabel} · Provenance: ${sim.provenance}`
    : `${state.message} · ${deviceLabel}`;
  const simWarning = sim.simulated
    ? `<div class="notice notice-sim" id="simulation-warning" role="alert">
        <strong>SIMULATED TEST DATA — NOT A REAL PAIRED PHONE:</strong>
        Telemetry below originates from a local test fixture (<code>${escapeHtml(sim.provenance)}</code>). Device identity, battery, thermal, RAM, storage, process, and network metrics are synthetic test data, not live readings from an Android phone.
      </div>`
    : '';
  return `
    <div class="card host-banner${sim.simulated ? ' host-banner-sim' : ''}">
      <div class="host-banner-copy">
        <div class="brand-title">${escapeHtml(bannerTitle)}</div>
        <div class="meta">${escapeHtml(bannerMeta)}</div>
      </div>
      <div class="btn-row">
        ${sim.simulated ? '<span class="badge badge-sim">SIMULATED TEST DATA</span>' : ''}
        <span class="badge">${sim.simulated ? 'Transport: pct/1 (Test Fixture)' : 'Transport: pct/1'}</span>
        ${state.report?.at ? `<span class="badge">${sim.simulated ? 'Fixture sample' : 'Updated'} ${escapeHtml(state.report.at)}</span>` : ''}
      </div>
    </div>
    ${simWarning}
    ${toneClass ? `<div class="notice ${toneClass}">${escapeHtml(state.message)}</div>` : ''}
  `;
}

export function renderViewsOnly(state, activeTab = 'overview') {
  const report = state.report;
  const sim = detectSimulation(state);
  const tabHtml = (id, content) => `
    <section class="panel-view" data-view="${id}"${activeTab === id ? '' : ' hidden'}>
      ${content}
    </section>
  `;

  if (!report) {
    return `
      <div class="card">
        <div class="empty-state">
          ${state.state === 'revoked'
            ? 'This PC was revoked on the phone. Open Linkora &gt; Settings &gt; PC Control on your phone to issue a fresh pairing code.'
            : state.state === 'expired'
              ? 'Your phone session expired. Re-open a pairing code in Linkora on your phone.'
              : 'Not connected to a Linkora Android phone yet. Choose a discovered phone above or enter the LAN IP shown on your phone screen.'}
        </div>
      </div>
    `;
  }

  return `
    ${tabHtml('overview', renderOverviewView(state, report, sim))}
    ${tabHtml('projects', renderProjectsView(report, sim))}
    ${tabHtml('runtimes', renderRuntimesView(report, sim))}
    ${tabHtml('processes', renderProcessesView(report, sim))}
    ${tabHtml('storage', renderStorageView(report, sim))}
    ${tabHtml('network', renderNetworkView(report, sim))}
    ${tabHtml('logs', renderLogsAndEventsView(state, report, sim))}
    ${tabHtml('devices', renderDevicesView(state, report, sim))}
    ${tabHtml('settings', renderSettingsView(report, sim))}
  `;
}

export function renderWorkspace(state, activeTab = 'overview') {
  return `
    <div id="status-slot">${renderStatusBanner(state)}</div>
    ${renderPairPanel(state)}
    <div id="views-slot">${renderViewsOnly(state, activeTab)}</div>
  `;
}

function renderOverviewView(state, report, sim = detectSimulation(state)) {
  const ov = report.overview;
  const status = report.status || {};
  const ramTotal = ov?.ramTotalBytes;
  const ramAvail = ov?.ramAvailableBytes;
  const ramUsed = ramTotal && ramAvail !== null && ramAvail !== undefined ? Math.max(0, ramTotal - ramAvail) : null;
  const ramPct = ramTotal && ramUsed !== null ? Math.min(100, Math.round((ramUsed / ramTotal) * 100)) : null;

  const stTotal = ov?.storageTotalBytes ?? report.storage?.volumeTotalBytes;
  const stAvail = ov?.storageAvailableBytes ?? report.storage?.volumeAvailableBytes;
  const stUsed = stTotal && stAvail !== null && stAvail !== undefined ? Math.max(0, stTotal - stAvail) : null;
  const stPct = stTotal && stUsed !== null ? Math.min(100, Math.round((stUsed / stTotal) * 100)) : null;

  const batteryText = ov?.batteryPercent !== null && ov?.batteryPercent !== undefined
    ? `${ov.batteryPercent}%${ov.batteryCharging ? ' · Charging' : ' · Battery'}`
    : 'Unavailable';
  const batteryDetail = [
    ov?.batteryTemperatureC !== null && ov?.batteryTemperatureC !== undefined ? `${ov.batteryTemperatureC}°C` : null,
    ov?.thermalStatus ? `Thermal: ${ov.thermalStatus}` : null,
  ].filter(Boolean).join(' · ') || 'No thermal sensors reported';

  const cardClass = sim.simulated ? 'metric-card metric-card-sim' : 'metric-card';
  const hostDetail = [
    ov?.androidVersion || status.androidVersion,
    ov?.appVersion ? `Linkora ${ov.appVersion}` : null,
    sim.simulated ? 'Simulated fixture (not a real phone)' : null,
  ].filter(Boolean).join(' · ') || (sim.simulated ? 'Simulated test fixture' : 'Phone identity verified');
  const ramDetailBase = ramAvail !== null && ramAvail !== undefined
    ? `${formatBytes(ramAvail)} free${ov?.ramLowMemory ? ' (low memory)' : ''}`
    : 'OS memory metrics omitted';
  const storageDetailBase = stAvail !== null && stAvail !== undefined
    ? `${formatBytes(stAvail)} available`
    : 'StatFs omitted';
  const overviewNotice = sim.simulated
    ? `<div class="notice notice-sim mb-14" id="overview-simulation-warning" role="status">
        <strong>SIMULATED TEST DATA — OVERVIEW FIXTURE:</strong>
        No real Android phone is paired. Device profile, battery, thermal, memory, storage, and server status shown here are synthetic test-fixture values (<code>${escapeHtml(sim.provenance)}</code>), not live phone telemetry.
      </div>`
    : '';
  const serverBadgeClass = sim.simulated ? 'badge-warn' : (ov?.activeServerRunning ? 'badge-ok' : '');
  const serverBadgeLabel = sim.simulated
    ? (ov?.activeServerRunning ? 'Simulated: Origin Running' : 'Simulated: Origin Idle')
    : (ov?.activeServerRunning ? 'Origin Running' : 'Origin Idle');

  return `
    ${overviewNotice}
    <div class="grid-4">
      <div class="${cardClass}">
        <div class="metric-label">${sim.simulated ? 'Simulated Device Profile' : 'Phone Host'}</div>
        <div class="metric-value">${escapeHtml(ov?.deviceModel || status.deviceModel || (sim.simulated ? 'Test Fixture' : 'Android Phone'))}</div>
        <div class="metric-detail">${escapeHtml(hostDetail)}</div>
      </div>
      <div class="${cardClass}">
        <div class="metric-label">${sim.simulated ? 'Simulated RAM (Fixture)' : 'Phone RAM'}</div>
        <div class="metric-value">${ramUsed !== null ? `${formatBytes(ramUsed)} / ${formatBytes(ramTotal)}` : 'Unavailable'}</div>
        <div class="metric-detail">${escapeHtml(sim.simulated ? `${ramDetailBase} · Fixture data` : ramDetailBase)}</div>
        ${ramPct !== null ? `<progress class="meter-bar" max="100" value="${ramPct}"></progress>` : ''}
      </div>
      <div class="${cardClass}">
        <div class="metric-label">${sim.simulated ? 'Simulated Storage (Fixture)' : 'Phone Internal Storage'}</div>
        <div class="metric-value">${stUsed !== null ? `${formatBytes(stUsed)} / ${formatBytes(stTotal)}` : 'Unavailable'}</div>
        <div class="metric-detail">${escapeHtml(sim.simulated ? `${storageDetailBase} · Fixture data` : storageDetailBase)}</div>
        ${stPct !== null ? `<progress class="meter-bar" max="100" value="${stPct}"></progress>` : ''}
      </div>
      <div class="${cardClass}">
        <div class="metric-label">${sim.simulated ? 'Simulated Power & Thermal' : 'Power & Thermal'}</div>
        <div class="metric-value">${escapeHtml(batteryText)}</div>
        <div class="metric-detail">${escapeHtml(sim.simulated ? `${batteryDetail} · Fixture data (not live)` : batteryDetail)}</div>
      </div>
    </div>

    <div class="grid-2 mt-14">
      <div class="card">
        <div class="card-head">
          <div>
            <h2 class="card-title">${sim.simulated ? 'Simulated server management' : 'Server management'}</h2>
            <p class="card-subtitle">${sim.simulated
              ? 'Simulated fixture controls only. Commands exercise the local test fixture, not a real Android phone.'
              : 'Allowlisted phone controls only. Workloads run strictly on the Android phone.'}</p>
          </div>
          <span class="badge ${serverBadgeClass}">${serverBadgeLabel}</span>
        </div>
        ${renderManagement(state)}
      </div>

      <div class="card">
        <div class="card-head">
          <div>
            <h2 class="card-title">${sim.simulated ? 'Simulated Runtime Summary (Fixture)' : 'Host Runtime Summary'}</h2>
            <p class="card-subtitle">${sim.simulated ? 'Fixture uptime' : 'App uptime'} ${formatDuration(ov?.appUptimeSeconds)} · ABIs: ${escapeHtml((ov?.abis || []).join(', ') || 'unavailable')}${sim.simulated ? ' · Simulated' : ''}</p>
          </div>
        </div>
        <table class="kv-table">
          ${kv('Active project', ov?.activeProjectName || report.project?.active)}
          ${kv('Active kind', ov?.activeProjectKind)}
          ${kv('Hosting mode', ov?.hostingAccess)}
          ${kv('LAN URL', ov?.localNetworkUrl || 'Loopback only')}
          ${kv('Public tunnel', ov?.tunnelHostname ? `${ov.tunnelState} (${ov.tunnelHostname})` : ov?.tunnelState)}
          ${kv('Database', `${report.database?.engine || 'MariaDB'} · ${report.database?.running ? 'running' : 'stopped'}`)}
          ${kv('Capabilities', Array.isArray(status.capabilities) ? status.capabilities.join(', ') : '')}
        </table>
      </div>
    </div>

    <div class="card-subtle mt-14">
      <strong>Non-root Android scope:</strong> ${escapeHtml(formatNonRootScope(ov?.nonRootScope))}
    </div>
  `;
}

export function formatNonRootScope(raw) {
  const fallback =
    'Shows Linkora-owned workloads and public Android telemetry only. Third-party apps, system sockets, and arbitrary shell execution are outside non-root scope.';
  const trimmed = String(raw ?? '').trim();
  const stripped = trimmed.replace(/^Non-root Android scope:\s*/i, '').trim();
  return stripped || fallback;
}

function renderProjectsView(report, sim = { simulated: false }) {
  const projectPayload = report.project;
  const items = Array.isArray(projectPayload?.projects) ? projectPayload.projects : [];
  if (items.length === 0) {
    return '<div class="card"><div class="empty-state">No projects reported by the phone.</div></div>';
  }
  const active = projectPayload.active || '';
  return `
    <div class="card">
      <div class="card-head">
        <div>
          <h2 class="card-title">${sim.simulated ? `Simulated Phone Projects (${items.length})` : `Phone Projects (${items.length})`}</h2>
          <p class="card-subtitle">Active runtime slot: <strong>${escapeHtml(active)}</strong>${sim.simulated ? ' · Test fixture data' : ''}</p>
        </div>
      </div>
      <div class="grid-3">
        ${items.map((p) => {
          const isCurrent = p.kind === active || p.name === active;
          const statusBadge = p.running
            ? '<span class="badge badge-ok">Running</span>'
            : p.available === false
              ? '<span class="badge badge-danger">Unavailable</span>'
              : '<span class="badge">Stopped</span>';
          const readyBadge = p.runtimeReady === false
            ? '<span class="badge badge-warn">Runtime Missing</span>'
            : '<span class="badge">Runtime Ready</span>';
          return `
            <article class="card-subtle">
              <div class="card-head mb-8">
                <div>
                  <div class="card-title">${escapeHtml(p.name)}</div>
                  <div class="meta">${escapeHtml(p.kind)}${isCurrent ? ' · Active project' : ''}${p.starter ? ' · Starter' : ''}</div>
                </div>
                ${statusBadge}
              </div>
              <div class="btn-row mb-8">${readyBadge}</div>
              ${p.unavailableReason ? `<p class="notice notice-warn">${escapeHtml(p.unavailableReason)}</p>` : ''}
              <table class="kv-table">
                ${kv('Location', p.location)}
                ${kv('Entry point', p.entryPoint)}
                ${kv('Launch command', p.launchCommand)}
                ${kv('Local URL', p.localUrl)}
                ${kv('Files', p.fileCount)}
                ${kv('Uptime', p.uptimeSeconds !== null && p.uptimeSeconds !== undefined ? formatDuration(p.uptimeSeconds) : null)}
                ${kv('Memory', p.memoryMb !== null && p.memoryMb !== undefined ? `${p.memoryMb} MB` : null)}
                ${kv('Disk usage', p.storageBytes !== null && p.storageBytes !== undefined ? formatBytes(p.storageBytes) : null)}
                ${kv('SQLite drivers', Array.isArray(p.sqliteDrivers) && p.sqliteDrivers.length ? p.sqliteDrivers.join(', ') : null)}
              </table>
            </article>
          `;
        }).join('')}
      </div>
    </div>
  `;
}

function renderRuntimesView(report, sim = { simulated: false }) {
  const items = Array.isArray(report.runtime?.runtimes) ? report.runtime.runtimes : [];
  if (items.length === 0) {
    return '<div class="card"><div class="empty-state">No runtimes installed or reported on the phone.</div></div>';
  }
  const db = report.database;
  return `
    <div class="card">
      <div class="card-head">
        <div>
          <h2 class="card-title">${sim.simulated ? 'Simulated Runtime Packs & Engines' : 'Runtime Packs & Phone Engines'}</h2>
          <p class="card-subtitle">${sim.simulated
            ? 'Simulated runtime fixture entries (not inspected from a live Android phone).'
            : 'Inspected live via signed Linkora RuntimePack verification on Android.'}</p>
        </div>
      </div>
      <div class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>Runtime</th>
              <th>Install State</th>
              <th>Version</th>
              <th>Phase</th>
              <th>Port / Metrics</th>
              <th>Detail</th>
            </tr>
          </thead>
          <tbody>
            ${items.map((r) => {
              const installTone =
                r.installState === 'installed' || r.installState === 'built_in'
                  ? 'badge-ok'
                  : r.installState === 'not_installed'
                    ? 'badge-warn'
                    : r.installState === 'invalid' || r.installState === 'incompatible'
                      ? 'badge-danger'
                      : '';
              const metrics = [
                r.port ? `Port ${r.port}` : null,
                r.uptimeSeconds !== null && r.uptimeSeconds !== undefined ? formatDuration(r.uptimeSeconds) : null,
                r.memoryMb !== null && r.memoryMb !== undefined ? `${r.memoryMb} MB` : null,
              ].filter(Boolean).join(' · ') || '—';
              return `
                <tr>
                  <td>
                    <strong>${escapeHtml(r.displayName || r.id)}</strong>
                    ${r.packageName ? `<div class="meta mono">${escapeHtml(r.packageName)}</div>` : ''}
                  </td>
                  <td><span class="badge ${installTone}">${escapeHtml(r.installState || 'unknown')}</span></td>
                  <td class="mono">${escapeHtml(r.version || '—')}</td>
                  <td><span class="badge ${r.running ? 'badge-ok' : ''}">${escapeHtml(r.phase)}</span></td>
                  <td class="mono">${escapeHtml(metrics)}</td>
                  <td>${escapeHtml(r.message)}</td>
                </tr>
              `;
            }).join('')}
          </tbody>
        </table>
      </div>
    </div>
    ${db ? `
      <div class="card">
        <div class="card-head">
          <div>
            <h2 class="card-title">Database (${escapeHtml(db.engine)})</h2>
            <p class="card-subtitle">${db.initialized ? 'Initialized data directory present on phone' : 'Not yet bootstrapped'}</p>
          </div>
          <span class="badge ${db.running ? 'badge-ok' : ''}">${db.running ? 'Accepting local connections' : escapeHtml(db.phase)}</span>
        </div>
        <table class="kv-table">
          ${kv('Engine', db.engine)}
          ${kv('Version', db.version)}
          ${kv('Install state', db.installState)}
          ${kv('Phase', db.phase)}
          ${kv('Host', db.host)}
          ${kv('Port', db.port)}
          ${kv('Database', db.databaseName)}
          ${kv('Uptime', db.uptimeSeconds !== null && db.uptimeSeconds !== undefined ? formatDuration(db.uptimeSeconds) : null)}
          ${kv('Memory', db.memoryMb !== null && db.memoryMb !== undefined ? `${db.memoryMb} MB` : null)}
          ${kv('Message', db.message)}
        </table>
      </div>
    ` : ''}
  `;
}

function renderProcessesView(report, sim = { simulated: false }) {
  const data = report.processes;
  const list = Array.isArray(data?.processes) ? data.processes : [];
  return `
    <div class="card">
      <div class="card-head">
        <div>
          <h2 class="card-title">${sim.simulated ? `Simulated Linkora Processes (${list.length})` : `Linkora-Owned Phone Processes (${list.length})`}</h2>
          <p class="card-subtitle">${sim.simulated
            ? 'Simulated process fixture entries (not live /proc output).'
            : escapeHtml(data?.scopeNote || 'Non-root /proc tree rooted at Linkora app UID.')}</p>
        </div>
      </div>
      ${list.length === 0
        ? '<div class="empty-state">No per-process entries were provided by this phone session.</div>'
        : `<div class="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>PID</th>
                  <th>Role</th>
                  <th>Name</th>
                  <th>State</th>
                  <th>Threads</th>
                  <th>RSS</th>
                  <th>Uptime</th>
                  <th>Command</th>
                </tr>
              </thead>
              <tbody>
                ${list.map((p) => `
                  <tr>
                    <td class="mono">${escapeHtml(p.pid)}${p.parentPid ? ` <span class="meta">(ppid ${escapeHtml(p.parentPid)})</span>` : ''}</td>
                    <td><span class="badge">${escapeHtml(p.role)}</span></td>
                    <td>${escapeHtml(p.name)}</td>
                    <td>${escapeHtml(p.state)}</td>
                    <td class="mono">${escapeHtml(p.threads ?? '—')}</td>
                    <td class="mono">${p.rssKb !== null && p.rssKb !== undefined ? `${escapeHtml(p.rssKb)} KB` : '—'}</td>
                    <td class="mono">${formatDuration(p.uptimeSeconds)}</td>
                    <td class="mono">${escapeHtml(p.command)}</td>
                  </tr>
                `).join('')}
              </tbody>
            </table>
          </div>`}
    </div>
  `;
}

function renderStorageView(report, sim = { simulated: false }) {
  const st = report.storage;
  if (!st || st.available === false) {
    return '<div class="card"><div class="empty-state">Phone storage telemetry is unavailable from this session.</div></div>';
  }
  const used = st.volumeTotalBytes && st.volumeAvailableBytes !== null
    ? Math.max(0, st.volumeTotalBytes - st.volumeAvailableBytes)
    : null;
  const pct = st.volumeTotalBytes && used !== null ? Math.min(100, Math.round((used / st.volumeTotalBytes) * 100)) : null;
  return `
    <div class="card">
      <div class="card-head">
        <div>
          <h2 class="card-title">${sim.simulated ? 'Simulated Storage & Linkora Directories' : 'Phone Storage & Linkora Directories'}</h2>
          <p class="card-subtitle">${escapeHtml(sim.simulated ? `${st.scopeNote || ''} (Simulated test fixture)`.trim() : (st.scopeNote || ''))}</p>
        </div>
      </div>
      <div class="grid-3 mb-14">
        <div class="metric-card">
          <div class="metric-label">Volume Total</div>
          <div class="metric-value">${formatBytes(st.volumeTotalBytes)}</div>
          ${pct !== null ? `<progress class="meter-bar" max="100" value="${pct}"></progress>` : ''}
        </div>
        <div class="metric-card">
          <div class="metric-label">Available to App</div>
          <div class="metric-value">${formatBytes(st.volumeAvailableBytes)}</div>
          <div class="metric-detail">Free blocks: ${formatBytes(st.volumeFreeBytes)}</div>
        </div>
        <div class="metric-card">
          <div class="metric-label">Linkora Private Root</div>
          <div class="metric-value">${formatBytes(st.appPrivateBytes)}</div>
          <div class="metric-detail">Cache: ${formatBytes(st.cacheBytes)}</div>
        </div>
      </div>
      <table class="kv-table">
        ${kv('Node.js projects directory', formatBytes(st.nodeProjectsBytes))}
        ${kv('PHP projects directory', formatBytes(st.phpProjectsBytes))}
        ${kv('MariaDB data directory', formatBytes(st.mariaDbDataBytes))}
        ${kv('Runtime APK downloads', formatBytes(st.runtimeDownloadsBytes))}
        ${kv('App cache directory', formatBytes(st.cacheBytes))}
      </table>
    </div>
  `;
}

function renderNetworkView(report, sim = { simulated: false }) {
  const net = report.network;
  if (!net || net.available === false) {
    return '<div class="card"><div class="empty-state">Phone network telemetry is unavailable from this session.</div></div>';
  }
  const ifaces = Array.isArray(net.interfaces) ? net.interfaces : [];
  const ports = Array.isArray(net.ports) ? net.ports : [];
  return `
    <div class="card">
      <div class="card-head">
        <div>
          <h2 class="card-title">${sim.simulated ? 'Simulated Network & Linkora Ports' : 'Phone Network & Linkora Ports'}</h2>
          <p class="card-subtitle">${escapeHtml(sim.simulated ? `${net.scopeNote || ''} (Simulated test fixture)`.trim() : (net.scopeNote || ''))}</p>
        </div>
        <span class="badge badge-brand">${sim.simulated ? 'Fixture Transport:' : 'Transport:'} ${escapeHtml(net.activeTransport || 'unknown')}</span>
      </div>
      <table class="kv-table mb-14">
        ${kv('Hosting access mode', net.hostingAccess)}
        ${kv('Origin bind address', net.bindHost)}
        ${kv('LAN URL', net.localNetworkUrl || 'Loopback only')}
        ${kv('Public Cloudflare tunnel', net.tunnelHostname ? `${net.tunnelState} · https://${net.tunnelHostname}` : net.tunnelState)}
      </table>

      <h3 class="card-title subhead">Linkora Listening Ports</h3>
      <div class="table-wrap mb-14">
        <table>
          <thead><tr><th>Port</th><th>Service</th><th>Bind</th><th>Scope</th><th>Status</th></tr></thead>
          <tbody>
            ${ports.map((b) => `
              <tr>
                <td class="mono">${escapeHtml(b.port)} (${escapeHtml(b.protocol)})</td>
                <td>${escapeHtml(b.service)}</td>
                <td class="mono">${escapeHtml(b.bindHost)}</td>
                <td>${escapeHtml(b.scope)}</td>
                <td><span class="badge ${b.listening ? 'badge-ok' : ''}">${b.listening ? 'Listening' : 'Stopped'}</span></td>
              </tr>
            `).join('')}
          </tbody>
        </table>
      </div>

      <h3 class="card-title subhead">Phone Network Interfaces</h3>
      ${ifaces.length === 0
        ? '<div class="empty-state">No active non-loopback network interfaces reported.</div>'
        : `<div class="table-wrap">
            <table>
              <thead><tr><th>Interface</th><th>IPv4</th><th>IPv6</th><th>Site Local</th></tr></thead>
              <tbody>
                ${ifaces.map((i) => `
                  <tr>
                    <td class="mono">${escapeHtml(i.name)}</td>
                    <td class="mono">${escapeHtml(i.ipv4 || '—')}</td>
                    <td class="mono">${escapeHtml(i.ipv6 || '—')}</td>
                    <td>${i.siteLocal ? 'Yes (LAN)' : 'No'}</td>
                  </tr>
                `).join('')}
              </tbody>
            </table>
          </div>`}
    </div>
  `;
}

function renderLogsAndEventsView(state, report, sim = detectSimulation(state)) {
  const logs = report.logs;
  const lines = Array.isArray(logs?.lines) ? logs.lines : [];
  const activeSource = state.logSource || logs?.source || 'all';
  const text = lines.map((l) => `${l.source ? `[${l.source}] ` : ''}${l.text}`).join('\n');
  const events = Array.isArray(report.events?.events) ? report.events.events : [];

  return `
    <div class="card">
      <div class="card-head">
        <div>
          <h2 class="card-title">${sim.simulated ? 'Simulated Phone Logs' : 'Recent Phone Logs'}</h2>
          <p class="card-subtitle">${sim.simulated ? 'Simulated fixture log lines.' : (logs?.truncated ? 'Showing newest bounded/redacted lines.' : 'Redacted phone output.')}</p>
        </div>
        <div class="filter-pills">
          ${LOG_SOURCES.map((src) => `
            <button type="button" class="pill${activeSource === src ? ' is-active' : ''}" data-log-source="${src}">${escapeHtml(src)}</button>
          `).join('')}
        </div>
      </div>
      ${lines.length === 0
        ? '<div class="empty-state">No log output yet for this source.</div>'
        : `<pre class="log-box">${escapeHtml(text)}</pre>`}
    </div>

    <div class="card">
      <div class="card-head">
        <div>
          <h2 class="card-title">Audit & Security Events (${events.length})</h2>
          <p class="card-subtitle">Phone-side pairing, capability, and management command audit log.</p>
        </div>
      </div>
      ${events.length === 0
        ? '<div class="empty-state">No audit events recorded on the phone yet.</div>'
        : `<div class="table-wrap">
            <table>
              <thead><tr><th>Time</th><th>Event</th><th>Outcome</th><th>Subject</th></tr></thead>
              <tbody>
                ${events.map((ev) => `
                  <tr>
                    <td class="mono">${escapeHtml(formatTimestamp(ev.atEpochMs))}</td>
                    <td class="mono">${escapeHtml(ev.type)}</td>
                    <td><span class="badge ${ev.outcome === 'ok' ? 'badge-ok' : 'badge-danger'}">${escapeHtml(ev.outcome)}</span></td>
                    <td>${escapeHtml(ev.subject || '—')}</td>
                  </tr>
                `).join('')}
              </tbody>
            </table>
          </div>`}
    </div>
  `;
}

function renderDevicesView(state, report, sim = detectSimulation(state)) {
  const dev = report.devices;
  const clients = Array.isArray(dev?.pairedClients) ? dev.pairedClients : [];
  const extensionBadge = dev
    ? sim.simulated
      ? '<span class="badge badge-warn">Simulated Extension Fixture</span>'
      : `<span class="badge ${dev.extensionTrusted ? 'badge-ok' : 'badge-danger'}">${dev.extensionTrusted ? 'Signed Extension Verified' : 'Extension Untrusted/Missing'}</span>`
    : '';
  return `
    <div class="card">
      <div class="card-head">
        <div>
          <h2 class="card-title">${sim.simulated ? 'Simulated Extension Bridge & Paired Devices' : 'Extension Bridge & Paired Devices'}</h2>
          <p class="card-subtitle">${sim.simulated ? 'Simulated PC Control device fixture metadata.' : 'Optional PC Control extension state and paired client inventory.'}</p>
        </div>
        ${extensionBadge}
      </div>
      ${dev ? `
        <table class="kv-table mb-14">
          ${kv('Extension package', dev.extensionPackage)}
          ${kv('Extension installed', dev.extensionInstalled ? `Yes (${dev.extensionVersion || 'version unknown'})` : 'No')}
          ${kv('Signing key trusted', dev.extensionTrusted ? 'Yes' : 'No')}
          ${kv('Protocol version', dev.protocolVersion)}
          ${kv('LAN listener', `${dev.listenerState} (${dev.lanAddress || 'unbound'}:${dev.lanPort})`)}
          ${kv('Phone session expires', formatTimestamp(dev.sessionExpiresAtEpochMs))}
          ${kv('Current PC client ID', dev.currentClientId || state.clientId)}
        </table>
      ` : '<p class="meta">Extended device info unavailable on this minimal phone endpoint.</p>'}

      <h3 class="card-title subhead">Paired PCs on Phone (${clients.length})</h3>
      ${clients.length === 0
        ? '<div class="empty-state">Paired client roster unavailable.</div>'
        : `<div class="table-wrap">
            <table>
              <thead><tr><th>Name</th><th>Capabilities</th><th>Paired At</th><th>Last Seen</th></tr></thead>
              <tbody>
                ${clients.map((pc) => `
                  <tr>
                    <td>
                      <strong>${escapeHtml(pc.name)}</strong>
                      ${pc.isCurrent ? ' <span class="badge badge-brand">This Panel</span>' : ''}
                      <div class="meta mono">${escapeHtml(pc.clientId)}</div>
                    </td>
                    <td>${escapeHtml((pc.capabilities || []).join(', '))}</td>
                    <td class="mono">${escapeHtml(formatTimestamp(pc.pairedAtEpochMs))}</td>
                    <td class="mono">${escapeHtml(formatTimestamp(pc.lastSeenAtEpochMs))}</td>
                  </tr>
                `).join('')}
              </tbody>
            </table>
          </div>`}
    </div>
  `;
}

function renderSettingsView(report, sim = { simulated: false }) {
  const s = report.settings;
  if (!s || s.available === false) {
    return '<div class="card"><div class="empty-state">Phone settings summary is unavailable from this session.</div></div>';
  }
  return `
    <div class="card">
      <div class="card-head">
        <div>
          <h2 class="card-title">${sim.simulated ? 'Simulated Phone Settings Fixture (Read-Only)' : 'Phone Linkora Settings (Read-Only)'}</h2>
          <p class="card-subtitle">${sim.simulated
            ? 'Simulated test-fixture settings payload (not read from a real Android phone).'
            : 'Security policies, pairing approvals, and network access modes can only be changed on the Android phone.'}</p>
        </div>
      </div>
      <table class="kv-table">
        ${kv('App service mode', s.appMode)}
        ${kv('Hosting network scope', s.hostingAccess)}
        ${kv('Bind host', s.bindHost)}
        ${kv('Project origin port', s.localPort)}
        ${kv('Active project kind', s.activeProjectKind)}
        ${kv('Active launch command', s.launchCommand || 'Built-in')}
        ${kv('Linkora Mobile version', s.appVersion)}
        ${kv('Transport protocol', `v${s.protocolVersion}`)}
        ${kv('Session lifetime', `${s.sessionDurationMinutes} minutes`)}
        ${kv('Extension installed', s.extensionInstalled ? 'Yes' : 'No')}
      </table>
    </div>
  `;
}

function renderManagement(state) {
  const report = state.report;
  const capabilities = Array.isArray(report?.status?.capabilities) ? report.status.capabilities : [];
  const canManage = capabilities.includes(MANAGE_CAPABILITY);
  const usable = canManage && state.state === 'connected';
  const disabled = usable ? '' : ' disabled';
  const projects = Array.isArray(report?.project?.projects) ? report.project.projects : [];
  const active = report?.project?.active || '';
  const activeProject = projects.find((project) => project.kind === active || project.name === active);
  const activeKind = activeProject?.kind || active || 'none';
  const lastAction = state.lastAction
    ? `<p class="notice ${state.lastAction.accepted ? '' : 'notice-error'} mb-10">${escapeHtml(
        state.lastAction.action,
      )} · ${escapeHtml(state.lastAction.accepted ? 'accepted' : 'refused')} · ${escapeHtml(
        state.lastAction.message,
      )} (${escapeHtml(state.lastAction.at)})</p>`
    : '';
  const note = canManage
    ? `<p class="meta">Commands act only on the phone's active project (${escapeHtml(
        activeProject?.name || active || 'none',
      )}, ${escapeHtml(activeKind)}). Arbitrary commands are disabled by protocol.</p>`
    : '<p class="meta">The phone did not advertise management support, so no controls are offered.</p>';
  return `
    ${lastAction}
    <div class="btn-row" data-action-url="/api/action">
      <button type="button" class="btn action" data-action="server.start"${disabled}>Start server</button>
      <button type="button" class="btn action" data-action="server.stop"${disabled}>Stop server</button>
      <button type="button" class="btn action" data-action="server.restart"${disabled}>Restart server</button>
      <button type="button" class="btn btn-secondary action" data-action="database.start"${disabled}>Start MariaDB</button>
      <button type="button" class="btn btn-secondary action" data-action="database.stop"${disabled}>Stop MariaDB</button>
    </div>
    <div class="mt-8">${note}</div>
  `;
}

function kv(label, value) {
  if (value === undefined || value === null || value === '') return '';
  return `<tr><th>${escapeHtml(label)}</th><td>${escapeHtml(value)}</td></tr>`;
}
