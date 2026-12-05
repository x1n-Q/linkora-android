// Linkora Panel browser controller (external ES module served under strict script-src 'self').

import {
  PANEL_TABS,
  detectSimulation,
  renderBrandSubtitle,
  renderNavRail,
  renderStatusBanner,
  renderTopbarMeta,
  renderViewsOnly,
} from './panel-renderer.js';

const validTabs = new Set(PANEL_TABS.map((t) => t.id));
let currentState = null;
let activeTab = readInitialTab();
let busy = false;
let autoRefreshTimer = null;

function readInitialTab() {
  const hash = window.location.hash.replace(/^#/, '');
  return validTabs.has(hash) ? hash : 'overview';
}

function setActiveTab(tab) {
  if (!validTabs.has(tab)) return;
  activeTab = tab;
  if (window.location.hash !== `#${tab}`) {
    window.history.replaceState(null, '', `#${tab}`);
  }
  document.querySelectorAll('.nav-tab').forEach((btn) => {
    const selected = btn.dataset.tab === tab;
    btn.classList.toggle('is-active', selected);
    btn.setAttribute('aria-current', selected ? 'page' : 'false');
  });
  document.querySelectorAll('.panel-view').forEach((view) => {
    view.hidden = view.dataset.view !== tab;
  });
}

function renderAll(state) {
  currentState = state;
  const sim = detectSimulation(state);
  document.body.classList.toggle('is-simulated', sim.simulated);
  document.title = sim.simulated
    ? `Linkora Panel — SIMULATED TEST DATA (${state.phone || 'Test Fixture'})`
    : `Linkora Panel — ${state.phone || 'Android Phone Host'}`;

  const brandSub = document.getElementById('brand-sub');
  if (brandSub) brandSub.textContent = renderBrandSubtitle(state);

  const topbarMeta = document.getElementById('topbar-meta');
  if (topbarMeta) topbarMeta.innerHTML = renderTopbarMeta(state);

  const navRail = document.getElementById('nav-rail');
  if (navRail) navRail.innerHTML = renderNavRail(state, activeTab);

  const statusSlot = document.getElementById('status-slot');
  if (statusSlot) statusSlot.innerHTML = renderStatusBanner(state);

  const pairCard = document.getElementById('pair-card');
  if (pairCard) {
    pairCard.hidden = state.state === 'connected' && Boolean(state.paired);
  }

  const viewsSlot = document.getElementById('views-slot');
  if (viewsSlot) viewsSlot.innerHTML = renderViewsOnly(state, activeTab);

  bindDynamicControls();
  syncPolling(state);
}

function syncPolling(state) {
  if (autoRefreshTimer) {
    clearInterval(autoRefreshTimer);
    autoRefreshTimer = null;
  }
  if (state?.paired && state.state === 'connected') {
    autoRefreshTimer = setInterval(() => {
      if (!busy && !document.hidden) {
        triggerRefresh().catch(() => {});
      }
    }, 5000);
  }
}

async function postJson(url, body = {}) {
  const response = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  const data = await response.json();
  if (!response.ok) {
    const error = new Error(data.message || data.error || 'Request failed');
    error.code = data.error;
    throw error;
  }
  return data;
}

async function triggerRefresh(extra = {}) {
  busy = true;
  const refreshBtn = document.getElementById('refresh-btn');
  if (refreshBtn) {
    refreshBtn.disabled = true;
    refreshBtn.textContent = 'Refreshing…';
  }
  try {
    const next = await postJson('/api/refresh', extra);
    renderAll(next);
  } finally {
    busy = false;
  }
}

async function scanPhones() {
  const select = document.getElementById('phone-select');
  const statusEl = document.getElementById('discover-status');
  const phoneInput = document.getElementById('phone');
  const portInput = document.getElementById('port');
  if (!select || !statusEl) return;

  statusEl.textContent = 'Scanning local network for Linkora phones…';
  try {
    const response = await fetch('/api/discover');
    const data = await response.json();
    const phones = Array.isArray(data.phones) ? data.phones : [];
    const previous = phoneInput ? phoneInput.value.trim() : '';
    select.innerHTML = '';

    for (const phone of phones) {
      const option = document.createElement('option');
      option.value = `${phone.host}:${phone.port}`;
      option.textContent = `${phone.label || 'Linkora phone'} — ${phone.host}:${phone.port}`;
      select.appendChild(option);
    }
    const manualOption = document.createElement('option');
    manualOption.value = '__manual';
    manualOption.textContent = 'Enter an address manually';
    select.appendChild(manualOption);

    if (phones.length === 1 && !previous && phoneInput) {
      select.value = `${phones[0].host}:${phones[0].port}`;
      phoneInput.value = phones[0].host;
      if (portInput) portInput.value = String(phones[0].port);
      statusEl.textContent = `Found ${phones[0].label || 'Linkora phone'} at ${phones[0].host}:${phones[0].port}.`;
    } else if (phones.length > 0) {
      select.value = previous ? '__manual' : `${phones[0].host}:${phones[0].port}`;
      statusEl.textContent = `Found ${phones.length} phone${phones.length === 1 ? '' : 's'} on this network.`;
    } else {
      select.value = '__manual';
      statusEl.textContent = data.error
        ? 'Discovery unavailable; enter the phone LAN IP manually.'
        : 'No phones answered LAN discovery. Enter the address shown in Linkora > Settings > PC Control.';
    }
  } catch {
    statusEl.textContent = 'Discovery failed; enter the phone LAN address manually.';
  }
}

function bindStaticPairControls() {
  const select = document.getElementById('phone-select');
  const phoneInput = document.getElementById('phone');
  const portInput = document.getElementById('port');
  const discoverBtn = document.getElementById('discover');
  const pairForm = document.getElementById('pair-form');
  const pairError = document.getElementById('pair-error');
  const pairSubmit = document.getElementById('pair-submit');

  select?.addEventListener('change', () => {
    if (!phoneInput) return;
    if (select.value === '__manual' || !select.value) {
      phoneInput.focus();
      return;
    }
    const idx = select.value.lastIndexOf(':');
    if (idx > 0) {
      phoneInput.value = select.value.slice(0, idx);
      if (portInput) portInput.value = select.value.slice(idx + 1);
    }
  });

  discoverBtn?.addEventListener('click', () => {
    scanPhones();
  });

  pairForm?.addEventListener('submit', async (event) => {
    event.preventDefault();
    if (!pairForm || !pairError || !pairSubmit) return;
    pairError.hidden = true;
    pairError.textContent = '';
    const formData = new FormData(pairForm);
    pairSubmit.disabled = true;
    pairSubmit.textContent = 'Pairing…';
    try {
      const next = await postJson('/api/pair', {
        phone: String(formData.get('phone') || ''),
        port: Number(formData.get('port') || 47824),
        code: String(formData.get('code') || ''),
        name: String(formData.get('name') || ''),
      });
      pairForm.querySelector('#code').value = '';
      renderAll(next);
    } catch (error) {
      pairError.textContent = error.message || 'Pairing failed.';
      pairError.hidden = false;
    } finally {
      pairSubmit.disabled = false;
      pairSubmit.textContent = 'Pair Phone';
    }
  });
}

function bindDynamicControls() {
  document.querySelectorAll('.nav-tab').forEach((btn) => {
    btn.addEventListener('click', () => {
      setActiveTab(btn.dataset.tab);
    });
  });

  document.getElementById('refresh-btn')?.addEventListener('click', () => {
    triggerRefresh().catch(() => {});
  });

  document.getElementById('disconnect-btn')?.addEventListener('click', async () => {
    const next = await postJson('/api/disconnect', {});
    renderAll(next);
    scanPhones();
  });

  document.querySelectorAll('[data-log-source]').forEach((btn) => {
    btn.addEventListener('click', () => {
      triggerRefresh({ source: btn.dataset.logSource }).catch(() => {});
    });
  });

  document.querySelectorAll('.action[data-action]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const action = btn.dataset.action;
      if (!action || btn.disabled) return;
      document.querySelectorAll('.action[data-action]').forEach((b) => {
        b.disabled = true;
      });
      try {
        const next = await postJson('/api/action', { action });
        renderAll(next);
      } catch {
        await triggerRefresh().catch(() => {});
      }
    });
  });
}

async function init() {
  bindStaticPairControls();
  bindDynamicControls();
  setActiveTab(activeTab);
  try {
    const response = await fetch('/api/state');
    if (response.ok) {
      currentState = await response.json();
      syncPolling(currentState);
    }
  } catch {
    // Keep server-rendered state if /api/state fails momentarily.
  }
  if (!currentState?.paired) {
    scanPhones();
  }
}

window.addEventListener('hashchange', () => setActiveTab(readInitialTab()));
init();
