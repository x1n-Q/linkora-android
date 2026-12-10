"use strict";

const endpoints = ["overview", "projects", "runtimes", "processes", "storage", "network", "logs", "events", "database", "device", "settings"];
const state = {
  data: {},
  view: "overview",
  projectKind: null,
  loading: false,
  refreshQueued: false,
  revision: 0,
  uploadDraft: false,
  publishingLoading: false,
  databaseEngine: "mariadb",
  databaseLoading: false,
  databaseImporting: false,
  databaseTables: null,
  databaseTable: null,
  panelAuth: {
    checked: false,
    authenticated: false,
    pairingRequired: true,
    pairingOpen: false,
    httpsEnabled: true,
    tlsRequired: true,
    transportScheme: "https",
    tlsFingerprint: "",
    tlsVerified: false,
    warnings: [],
    sessionId: null,
    clientName: "",
    expiresAtEpochMs: null,
    error: null,
    submitting: false,
    codeDraft: "",
    nameDraft: "",
  },
  sqlite: {
    kind: null,
    pack: null,
    databases: null,
    backups: [],
    selectedDatabase: null,
    newDbName: "",
    tables: null,
    selectedTable: null,
    tablePreview: null,
    sql: "SELECT name, type FROM sqlite_master WHERE type IN ('table', 'view') ORDER BY name;",
    allowWrite: false,
    writeConfirmed: false,
    queryResult: null,
    loading: false,
    importing: false,
    error: null,
    message: null,
    abortController: null,
  },
  v2: {
    busyPkg: null,
    logsByPkg: {},
    errorByPkg: {},
    messageByPkg: {},
    artifactsByPkg: {},
    uploadedByPkg: {},
    argsByPkg: {},
  },
  postgres: {
    tables: null,
    selectedTable: null,
    tablePreview: null,
    sql: "SELECT version();",
    queryOutput: null,
    logs: null,
    loading: false,
    error: null,
    message: null,
  },
  valkey: {
    keys: null,
    keyCount: null,
    usedMemoryHuman: null,
    selectedKey: null,
    search: "",
    newKey: "",
    newValue: "",
    newTtl: "",
    cmd: "PING",
    cmdOutput: null,
    cmdElapsedMs: null,
    logs: null,
    loading: false,
    error: null,
    message: null,
  },
  nginx: {
    synced: false,
    mode: "proxy",
    listenPort: "8080",
    lanAccess: false,
    upstreamHost: "127.0.0.1",
    upstreamPort: "8787",
    useCustomConfig: false,
    config: null,
    showConfig: false,
    testOutput: null,
    testOk: null,
    logs: null,
    loading: false,
    error: null,
    message: null,
  },
  modular: {
    synced: false,
    listById: {},
    draftsById: {},
    logsById: {},
    busyId: null,
    errorById: {},
    messageById: {},
  },
};
const view = document.querySelector("#view");
const notice = document.querySelector("#notice");
const projectDialog = document.querySelector("#project-dialog");
const uploadInput = document.querySelector("#upload-files");
const uploadSingleInput = document.querySelector("#upload-single-file");
const uploadFolderPicker = document.querySelector("#upload-folder-picker");
const uploadSinglePicker = document.querySelector("#upload-single-picker");
const uploadFolderCopy = document.querySelector("#upload-folder-copy");
const uploadSingleTitle = document.querySelector("#upload-single-title");
const uploadSingleCopy = document.querySelector("#upload-single-copy");
const uploadFootnote = document.querySelector("#upload-footnote");
const uploadKind = document.querySelector("#upload-kind");
const uploadState = document.querySelector("#upload-state");
const uploadProgress = document.querySelector("#upload-progress");
const uploadProjectButton = document.querySelector("#upload-project");
const uploadDialog = document.querySelector("#upload-dialog");
const uploadDialogSummary = document.querySelector("#upload-dialog-summary");
const uploadDialogStatus = document.querySelector("#upload-dialog-status");
const uploadDialogStart = document.querySelector("#upload-dialog-start");
const renameDialog = document.querySelector("#rename-dialog");
const renameInput = document.querySelector("#rename-project-name");
const renameStatus = document.querySelector("#rename-status");
const renameSave = document.querySelector("#rename-save");
const themeSwitcher = document.querySelector("#theme-switcher");
const themeColor = document.querySelector("#theme-color");
const connectionMeta = document.querySelector("#connection-meta");
const systemTheme = window.matchMedia("(prefers-color-scheme: dark)");
let authPollTimer = null;
state.online = true;
state.lastSyncAt = null;
state.console = { follow: true, clearedKeys: {} };
state.projectsUi = { search: "", filter: "all", compact: false };
state.runtimesUi = { search: "", expanded: {} };
state.processesUi = { sortKey: "pid", sortDir: "asc" };
state.logsUi = { source: "all", search: "", pausedLines: null };
state.uploadActive = false;
state.uploadCancelRequested = false;
state.pendingAction = null;

function readThemeMode() {
  try {
    const saved = localStorage.getItem("linkora-panel-theme");
    if (saved === "light" || saved === "dark" || saved === "system") return saved;
  } catch (_) { /* Storage is optional. */ }
  return "system";
}

function applyTheme(mode, persist = false) {
  const normalized = (mode === "light" || mode === "dark" || mode === "system") ? mode : "system";
  const resolved = normalized === "system" ? (systemTheme.matches ? "dark" : "light") : normalized;
  document.documentElement.dataset.themeMode = normalized;
  document.documentElement.dataset.theme = resolved;
  if (themeColor) themeColor.content = resolved === "dark" ? "#171916" : "#f4f2ec";
  if (themeSwitcher) {
    themeSwitcher.querySelectorAll("[data-theme-mode]").forEach(btn => {
      btn.setAttribute("aria-pressed", btn.dataset.themeMode === normalized ? "true" : "false");
    });
  }
  if (persist) {
    try { localStorage.setItem("linkora-panel-theme", normalized); } catch (_) { /* Storage is optional. */ }
  }
}

applyTheme(readThemeMode(), false);

const esc = (value) => String(value ?? "--").replace(/[&<>"']/g, c => ({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));
const bytes = (value) => {
  if (value == null || Number.isNaN(Number(value))) return "--";
  const units = ["B", "KB", "MB", "GB", "TB"];
  let size = Number(value), i = 0;
  while (size >= 1024 && i < units.length - 1) { size /= 1024; i += 1; }
  return `${size >= 10 || i === 0 ? size.toFixed(0) : size.toFixed(1)} ${units[i]}`;
};
const duration = (seconds) => {
  if (seconds == null) return "--";
  const s = Math.max(0, Number(seconds));
  if (s < 60) return `${s}s`;
  if (s < 3600) return `${Math.floor(s / 60)}m`;
  return `${Math.floor(s / 3600)}h ${Math.floor((s % 3600) / 60)}m`;
};
const percent = (used, total) => total > 0 ? Math.max(0, Math.min(100, Math.round(used / total * 100))) : 0;
const badge = (label, good = true) => `<span class="badge ${good ? "" : "off"}">${esc(label)}</span>`;
const empty = (message) => `<div class="empty">${esc(message)}</div>`;
const phpMariaDbSnippet = `$dsn = sprintf(
    'mysql:host=%s;port=%s;dbname=%s;charset=utf8mb4',
    getenv('DB_HOST'),
    getenv('DB_PORT'),
    getenv('DB_DATABASE')
);

$database = new PDO(
    $dsn,
    getenv('DB_USERNAME'),
    getenv('DB_PASSWORD'),
    [
        PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
        PDO::ATTR_EMULATE_PREPARES => false,
    ]
);`;

const PANEL_TOKEN_STORAGE_KEY = "linkora-panel-session-token";
function readPanelToken() {
  try { return sessionStorage.getItem(PANEL_TOKEN_STORAGE_KEY) || ""; } catch (_) { return ""; }
}
function savePanelToken(token) {
  try {
    if (token) sessionStorage.setItem(PANEL_TOKEN_STORAGE_KEY, token);
    else sessionStorage.removeItem(PANEL_TOKEN_STORAGE_KEY);
  } catch (_) { /* Storage optional. */ }
}
function panelAuthHeaders(extra = {}) {
  const headers = { ...extra };
  const token = readPanelToken();
  if (token) headers.Authorization = `Bearer ${token}`;
  return headers;
}
function clearPanelAuth(message = null) {
  savePanelToken("");
  state.panelAuth.checked = true;
  state.panelAuth.authenticated = false;
  state.panelAuth.sessionId = null;
  state.panelAuth.expiresAtEpochMs = null;
  state.panelAuth.error = message;
  state.data = {};
  state.databaseTables = null;
  state.databaseTable = null;
  state.sqlite.databases = null;
  state.sqlite.backups = [];
  state.sqlite.tables = null;
  state.sqlite.tablePreview = null;
  state.sqlite.queryResult = null;
}
async function request(path, options = {}) {
  const { timeoutMs = 5000, headers = {}, skipAuthRedirect = false, ...fetchOptions } = options;
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetch(path, {
      cache: "no-store",
      ...fetchOptions,
      headers: panelAuthHeaders(headers),
      signal: controller.signal,
    });
    const data = await response.json().catch(() => ({ message: `HTTP ${response.status}` }));
    if (response.status === 401 && !skipAuthRedirect) {
      clearPanelAuth(data.message || "Pair this browser with the pairing code shown on your phone.");
      render();
    }
    if (!response.ok) {
      const err = new Error(data.message || data.error || `HTTP ${response.status}`);
      err.status = response.status;
      err.code = data.error;
      throw err;
    }
    return data;
  } finally {
    clearTimeout(timeout);
  }
}

async function checkPanelAuth() {
  try {
    const status = await request("/api/auth/status", { timeoutMs: 5000, skipAuthRedirect: true });
    state.panelAuth.checked = true;
    state.panelAuth.pairingRequired = status.pairingRequired !== false;
    state.panelAuth.pairingOpen = !!status.pairingOpen;
    const httpsEnabled = status.httpsEnabled !== false && status.tlsRequired !== false;
    state.panelAuth.httpsEnabled = httpsEnabled;
    state.panelAuth.tlsRequired = httpsEnabled;
    state.panelAuth.transportScheme = status.transportScheme || (httpsEnabled ? "https" : "http");
    state.panelAuth.warnings = Array.isArray(status.warnings) ? status.warnings : [];
    const nextFp = httpsEnabled ? (status.tlsFingerprint || "") : "";
    if (!httpsEnabled || (nextFp && state.panelAuth.tlsFingerprint && nextFp !== state.panelAuth.tlsFingerprint)) {
      state.panelAuth.tlsVerified = false;
    }
    state.panelAuth.tlsFingerprint = nextFp;
    if (status.authenticated || !state.panelAuth.pairingRequired) {
      state.panelAuth.authenticated = true;
      state.panelAuth.sessionId = status.sessionId || null;
      state.panelAuth.clientName = status.clientName || (state.panelAuth.pairingRequired ? "LAN browser" : "");
      state.panelAuth.expiresAtEpochMs = status.expiresAtEpochMs || null;
      state.panelAuth.error = null;
      return true;
    }
    clearPanelAuth(status.message || null);
    state.panelAuth.pairingRequired = true;
    state.panelAuth.pairingOpen = !!status.pairingOpen;
    state.panelAuth.httpsEnabled = httpsEnabled;
    state.panelAuth.tlsRequired = httpsEnabled;
    state.panelAuth.transportScheme = status.transportScheme || (httpsEnabled ? "https" : "http");
    state.panelAuth.warnings = Array.isArray(status.warnings) ? status.warnings : [];
    state.panelAuth.tlsFingerprint = nextFp;
    return false;
  } catch (error) {
    state.panelAuth.checked = true;
    state.panelAuth.authenticated = false;
    state.panelAuth.error = error.message || "The Linkora app is unavailable.";
    return false;
  }
}

async function pairPanelBrowser() {
  if (!state.panelAuth.pairingRequired) {
    await checkPanelAuth();
    render();
    return;
  }
  if (state.panelAuth.httpsEnabled) {
    if (window.location.protocol !== "https:") {
      state.panelAuth.error = "Use HTTPS is enabled on the phone. Open the https:// address shown on your phone before pairing.";
      render();
      return;
    }
    if (!state.panelAuth.tlsVerified) {
      state.panelAuth.error = "Confirm that your browser's certificate SHA-256 fingerprint matches the phone screen before pairing.";
      render();
      return;
    }
  }
  const code = (state.panelAuth.codeDraft || "").trim();
  const clientName = (state.panelAuth.nameDraft || "").trim() || "LAN browser";
  if (!code) {
    state.panelAuth.error = "Enter the 8-character pairing code shown on your phone.";
    render();
    return;
  }
  state.panelAuth.submitting = true;
  state.panelAuth.error = null;
  render();
  try {
    const result = await request("/api/auth/pair", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: JSON.stringify({ code, clientName }),
      timeoutMs: 8000,
      skipAuthRedirect: true,
    });
    savePanelToken(result.sessionToken || "");
    const httpsEnabled = result.httpsEnabled !== false && state.panelAuth.httpsEnabled;
    state.panelAuth.checked = true;
    state.panelAuth.authenticated = true;
    state.panelAuth.pairingRequired = true;
    state.panelAuth.httpsEnabled = httpsEnabled;
    state.panelAuth.tlsRequired = httpsEnabled;
    state.panelAuth.transportScheme = result.transportScheme || (httpsEnabled ? "https" : "http");
    state.panelAuth.sessionId = result.sessionId || null;
    state.panelAuth.clientName = result.clientName || clientName;
    state.panelAuth.tlsFingerprint = httpsEnabled ? (result.tlsFingerprint || state.panelAuth.tlsFingerprint) : "";
    if (Array.isArray(result.warnings)) state.panelAuth.warnings = result.warnings;
    state.panelAuth.expiresAtEpochMs = result.expiresAtEpochMs || null;
    state.panelAuth.codeDraft = "";
    state.panelAuth.error = null;
    showNotice(result.message || (httpsEnabled ? "Browser paired with this phone over HTTPS." : "Browser paired with this phone over unencrypted HTTP."));
    await refresh(true);
  } catch (error) {
    state.panelAuth.error = error.message || "Pairing failed. Generate a fresh code on your phone.";
    showNotice(state.panelAuth.error, true);
  } finally {
    state.panelAuth.submitting = false;
    render();
  }
}

async function logoutPanelBrowser() {
  try {
    await request("/api/auth/logout", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: "{}",
      timeoutMs: 5000,
      skipAuthRedirect: true,
    });
  } catch (_) {
    // Clear local session regardless of transport error.
  }
  clearPanelAuth("Signed out. Pair again using a new code from your phone.");
  showNotice("Signed out of this browser session.");
  render();
}

async function refresh(showLoading = false) {
  if (state.loading) {
    state.refreshQueued = true;
    return;
  }
  state.loading = true;
  const refreshRevision = state.revision;
  if (showLoading && !state.panelAuth.checked) {
    view.innerHTML = '<div class="loading">Checking phone pairing status...</div>';
  }
  try {
    if (!state.panelAuth.authenticated) {
      const ok = await checkPanelAuth();
      if (!ok) {
        setConnection(false);
        render();
        return;
      }
    }
    if (showLoading && !Object.keys(state.data).length) view.innerHTML = '<div class="loading">Reading the phone...</div>';
    const fresh = {};
    const failures = [];
    try {
      const snapshot = await request("/api/snapshot", { timeoutMs: 8000 });
      for (const name of endpoints) {
        if (snapshot[name] && typeof snapshot[name] === "object") {
          fresh[name] = snapshot[name];
        } else {
          failures.push({ name, error: new Error(`${name} is missing from the phone snapshot.`) });
        }
      }
    } catch (snapshotError) {
      if (snapshotError.status === 401) {
        setConnection(false);
        render();
        return;
      }
      // Compatibility fallback for an older main app paired with a newer panel.
      // Serial reads keep the small Android listener within its connection cap.
      for (const name of endpoints) {
        try {
          fresh[name] = await request(`/api/${name}${name === "logs" ? "?limit=80" : ""}`);
        } catch (error) {
          if (error.status === 401) {
            setConnection(false);
            render();
            return;
          }
          failures.push({ name, error });
        }
      }
    }
    if (Object.keys(fresh).length) {
      const stale = refreshRevision !== state.revision;
      if (!stale) state.data = { ...state.data, ...fresh };
      setConnection(true);
      if (failures.length) {
        showNotice(`Phone online. ${failures.length} section${failures.length === 1 ? "" : "s"} will retry automatically.`, true);
      } else {
        hideNotice();
      }
      // File inputs and live search/SQL fields cannot be restored mid-typing.
      const editingField = document.activeElement?.matches?.(
        "[data-sqlite-sql], [data-sqlite-new-name], [data-sqlite-search], [data-pg-sql], [data-valkey-search], [data-valkey-key], [data-valkey-value], [data-valkey-ttl], [data-valkey-cmd], [data-nginx-listen-port], [data-nginx-upstream-port], [data-nginx-config], [data-v3-setting-key], [data-database-search], [data-projects-search], [data-runtimes-search], [data-logs-search], [data-v2-args-pkg]",
      );
      if (!stale && !state.databaseImporting && !state.sqlite.importing && !editingField && (state.view !== "projects" || !state.uploadDraft)) render();
    } else {
      const reason = failures[0]?.error?.message || "The phone did not answer.";
      setConnection(false);
      showNotice(reason, true);
      if (!Object.keys(state.data).length) {
        view.innerHTML = empty("The Linkora app is unavailable. Check the phone and refresh.");
      } else {
        render();
      }
    }
  } finally {
    state.loading = false;
    if (state.panelAuth.authenticated && state.view === "runtimes" && !state.modular.synced) {
      const hasV3 = (state.data.runtimes?.runtimes || []).some(r => r.protocol === 3 && r.installState !== "not_installed");
      if (hasV3) queueMicrotask(() => loadModularCatalog(true));
    }
    if (state.panelAuth.authenticated && state.view === "database") {
      if (state.databaseEngine === "mariadb" && state.data.database?.running && !state.databaseTables && !state.databaseLoading) {
        queueMicrotask(() => loadDatabaseTables());
      } else if (state.databaseEngine === "sqlite" && !state.sqlite.databases && !state.sqlite.loading) {
        queueMicrotask(() => loadSqliteDatabases());
      }
    }
    if (state.refreshQueued) {
      state.refreshQueued = false;
      queueMicrotask(() => refresh(false));
    }
  }
}

function setConnection(online) {
  state.online = !!online;
  document.querySelector("#connection-dot").className = `status-dot ${online ? "online" : "error"}`;
  document.querySelector("#connection-label").textContent = online ? "Connected" : "Disconnected";
  if (online) {
    state.lastSyncAt = new Date();
  }
  if (connectionMeta) {
    if (online && state.lastSyncAt) {
      const hh = String(state.lastSyncAt.getHours()).padStart(2, "0");
      const mm = String(state.lastSyncAt.getMinutes()).padStart(2, "0");
      const ss = String(state.lastSyncAt.getSeconds()).padStart(2, "0");
      connectionMeta.textContent = `Updated ${hh}:${mm}:${ss}`;
    } else if (state.lastSyncAt) {
      connectionMeta.textContent = "Stale · Reconnecting";
    } else {
      connectionMeta.textContent = "Phone-hosted panel";
    }
  }
  const ov = state.data.overview || {};
  const androidVersion = String(ov.androidVersion || "").replace(/^Android\s+/i, "");
  document.querySelector("#host-name").textContent = ov.deviceModel || "Android phone";
  document.querySelector("#host-version").textContent = ov.appVersion ? `Android ${androidVersion} | Linkora ${ov.appVersion}` : "Linkora";
}
function showNotice(message, error = false) { notice.hidden = false; notice.className = `notice ${error ? "error" : ""}`; notice.textContent = message; }
function hideNotice() { notice.hidden = true; }

function showUploadComplete(kind, fileCount, result) {
  const isV2 = kind.startsWith("v2:");
  const v2Runtime = isV2 ? findV2Runtime(kind.slice(3)) : null;
  const labels = { static: "static website", node: "Node.js project", php: "PHP project" };
  const label = isV2 ? `${v2Runtime?.displayName || "v2 runtime"} project` : (labels[kind] || "project");
  const command = isV2
    ? `${v2Runtime?.displayName || "v2 runtime"} (${result.fileName || "uploaded file"})`
    : (result.launchCommand || (kind === "static" ? "Linkora static server" : "the detected runtime command"));
  const entry = result.entryPoint ? ` Entry point: ${result.entryPoint}.` : "";
  uploadDialog.dataset.projectKind = kind;
  uploadDialogSummary.textContent = `${fileCount} file${fileCount === 1 ? "" : "s"} from your ${label} ${fileCount === 1 ? "is" : "are"} now stored on this Android phone.`;
  uploadDialogStatus.className = "modal-status";
  uploadDialogStatus.textContent = `Ready to run with ${command}.${entry}`;
  uploadDialogStart.hidden = false;
  uploadDialogStart.disabled = false;
  uploadDialogStart.textContent = "Start project now";
  if (typeof uploadDialog.showModal === "function") uploadDialog.showModal();
  else uploadDialog.setAttribute("open", "");
}

async function startUploadedProject() {
  const kind = uploadDialog.dataset.projectKind;
  if (!kind) return;
  uploadDialogStart.disabled = true;
  uploadDialogStart.textContent = "Starting...";
  uploadDialogStatus.className = "modal-status";
  uploadDialogStatus.textContent = "The Android phone is starting the project runtime.";
  try {
    if (kind.startsWith("v2:")) {
      const pkg = kind.slice(3);
      const runtime = findV2Runtime(pkg);
      const result = await v2Post({ packageName: pkg, action: "runUploaded" }, 20000);
      await sleep(900);
      await refresh(false);
      await loadV2ProjectDetails(pkg, true);
      uploadDialogStatus.textContent = result.message || `${runtime?.displayName || "Runtime"} started on this phone.`;
      uploadDialogStart.hidden = true;
      showNotice(result.message || `${runtime?.displayName || "Runtime"} started.`);
      render();
      return;
    }
    const result = await request("/api/server/start", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: "{}",
    });
    const project = await waitForServerState(kind, true);
    if (!project) {
      const detail = await latestRuntimeFailure(kind);
      throw new Error(detail || "The start request was accepted, but the phone did not report a running server within 8 seconds.");
    }
    uploadDialogStatus.textContent = `${project.name} is running on the Android phone at ${project.localUrl}.`;
    uploadDialogStart.hidden = true;
    showNotice(`${project.name} is running on the Android phone.`);
    render();
  } catch (error) {
    uploadDialogStatus.className = "modal-status error";
    uploadDialogStatus.textContent = error.message || "The phone could not start this project.";
    uploadDialogStart.disabled = false;
    uploadDialogStart.textContent = "Try starting again";
  }
}

function closeUploadDialog() {
  if (typeof uploadDialog.close === "function") uploadDialog.close();
  else uploadDialog.removeAttribute("open");
}

function openUploadedProject() {
  const kind = uploadDialog.dataset.projectKind;
  closeUploadDialog();
  state.uploadDraft = false;
  if (kind) location.hash = `project/${encodeURIComponent(kind)}`;
}

const sleep = milliseconds => new Promise(resolve => setTimeout(resolve, milliseconds));

async function waitForServerState(kind, shouldRun, attempts = 12) {
  for (let attempt = 0; attempt < attempts; attempt += 1) {
    if (attempt > 0) await sleep(650);
    const projects = await request("/api/projects");
    state.data.projects = projects;
    const project = (projects.projects || []).find(item => item.kind === kind);
    if (project && project.running === shouldRun) return project;
  }
  return null;
}

async function waitForDatabaseState(shouldRun, attempts = 24) {
  for (let attempt = 0; attempt < attempts; attempt += 1) {
    if (attempt > 0) await sleep(650);
    const database = await request("/api/database");
    state.data.database = database;
    if (database.running === shouldRun) return database;
    if (/error|failed/i.test(database.phase || "")) {
      throw new Error(database.message || "MariaDB could not change state.");
    }
  }
  return null;
}

async function loadDatabaseTables(force = false) {
  if (state.databaseLoading || (!force && state.databaseTables)) return;
  if (!state.data.database?.running) {
    state.databaseTables = null;
    state.databaseTable = null;
    if (state.view === "database") render();
    return;
  }
  state.databaseLoading = true;
  if (state.view === "database") render();
  try {
    state.databaseTables = await request("/api/database/tables", { timeoutMs: 7000 });
    const selected = state.databaseTable?.table;
    if (selected && !(state.databaseTables.tables || []).some(table => table.name === selected)) {
      state.databaseTable = null;
    }
  } catch (error) {
    state.databaseTables = null;
    showNotice(error.message || "The phone could not read the database tables.", true);
  } finally {
    state.databaseLoading = false;
    if (state.view === "database") render();
  }
}

async function openDatabaseTable(tableName, button) {
  button.disabled = true;
  state.databaseLoading = true;
  render();
  try {
    state.databaseTable = await request("/api/database/table", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: JSON.stringify({ table: tableName }),
      timeoutMs: 7000,
    });
  } catch (error) {
    showNotice(error.message || "The phone could not read this table.", true);
  } finally {
    state.databaseLoading = false;
    render();
  }
}

function selectedSqliteKind() {
  if (state.sqlite.kind) return state.sqlite.kind;
  const active = state.data.projects?.active;
  if (active) return active;
  return state.data.projects?.projects?.[0]?.kind || "static";
}

function cancelSqliteOperation() {
  if (state.sqlite.abortController) {
    state.sqlite.abortController.abort();
    state.sqlite.abortController = null;
    state.sqlite.loading = false;
    state.sqlite.message = "SQLite request cancelled.";
    render();
  }
}

async function sqlitePost(path, payload, timeoutMs = 5500) {
  if (state.sqlite.abortController) state.sqlite.abortController.abort();
  const controller = new AbortController();
  state.sqlite.abortController = controller;
  const timeout = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetch(path, {
      method: "POST",
      cache: "no-store",
      headers: panelAuthHeaders({ "X-Linkora-Panel": "1", "Content-Type": "application/json" }),
      body: JSON.stringify(payload),
      signal: controller.signal,
    });
    const data = await response.json().catch(() => ({ message: `HTTP ${response.status}` }));
    if (response.status === 401) {
      clearPanelAuth(data.message || "Pair this browser with the pairing code shown on your phone.");
      render();
    }
    if (!response.ok) {
      const error = new Error(data.message || data.error || `HTTP ${response.status}`);
      error.status = response.status;
      error.code = data.error;
      error.packState = data.packState;
      throw error;
    }
    return data;
  } finally {
    clearTimeout(timeout);
    if (state.sqlite.abortController === controller) state.sqlite.abortController = null;
  }
}

async function v2Post(payload, timeoutMs = 25000) {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetch("/api/v2/runtime/action", {
      method: "POST",
      cache: "no-store",
      headers: panelAuthHeaders({ "X-Linkora-Panel": "1", "Content-Type": "application/json" }),
      body: JSON.stringify(payload),
      signal: controller.signal,
    });
    const data = await response.json().catch(() => ({ message: `HTTP ${response.status}` }));
    if (response.status === 401) {
      clearPanelAuth(data.message || "Pair this browser with the pairing code shown on your phone.");
      render();
    }
    if (!response.ok || data.ok === false) {
      throw new Error(data.message || data.output || data.error || `HTTP ${response.status}`);
    }
    return data;
  } finally {
    clearTimeout(timeout);
  }
}

function installedV2Runtimes() {
  return (state.data.runtimes?.runtimes || []).filter(r => r.protocol === 2 && r.installState === "installed");
}

function findV2Runtime(packageName) {
  return installedV2Runtimes().find(r => r.packageName === packageName) || null;
}

function installedPostgresRuntime() {
  return installedV2Runtimes().find(r => (r.capabilities || []).includes("database.postgresql")) || null;
}

function installedPythonRuntime() {
  return installedV2Runtimes().find(r => (r.capabilities || []).includes("python.script.execution")) || null;
}

function installedOpenJdkRuntime() {
  return installedV2Runtimes().find(r => (r.capabilities || []).includes("java.jar.execution")) || null;
}

function installedRunnableV2Runtimes() {
  return installedV2Runtimes().filter(r => {
    const caps = r.capabilities || [];
    return caps.includes("python.script.execution") || caps.includes("java.jar.execution");
  });
}

function isCoreRuntimeInstalled(kind) {
  if (kind === "static") return true;
  const rt = (state.data.runtimes?.runtimes || []).find(r => r.protocol !== 2 && r.id === kind);
  return rt?.installState === "installed" || rt?.installState === "built_in";
}

function v2RuntimeExt(runtime) {
  const caps = runtime?.capabilities || [];
  if (caps.includes("python.script.execution")) return ".py";
  if (caps.includes("java.jar.execution")) return ".jar";
  return "";
}

function v2RuntimeMaxBytes(runtime) {
  const caps = runtime?.capabilities || [];
  if (caps.includes("java.jar.execution")) return 32 * 1024 * 1024;
  if (caps.includes("python.script.execution")) return 8 * 1024 * 1024;
  return null;
}

async function loadV2ProjectDetails(packageName, force = false) {
  const runtime = findV2Runtime(packageName);
  if (!runtime) return;
  if (!force && state.v2.artifactsByPkg[packageName] && state.v2.logsByPkg[packageName] != null) return;
  try {
    const [listData, logsData] = await Promise.all([
      v2Post({ packageName, action: "list" }, 12000).catch(() => null),
      v2Post({ packageName, action: "logs" }, 12000).catch(() => null),
    ]);
    if (listData) {
      state.v2.artifactsByPkg[packageName] = listData.artifacts || [];
      if (listData.uploadedName) {
        state.v2.uploadedByPkg[packageName] = {
          fileName: listData.uploadedName,
          bytes: listData.uploadedBytes || 0,
        };
      }
    }
    if (logsData) {
      delete state.console.clearedKeys[`v2:${packageName}`];
      state.v2.logsByPkg[packageName] = logsData.output || "No output yet.";
    }
    render();
  } catch (error) {
    state.v2.errorByPkg[packageName] = error.message || "Could not load runtime details.";
    render();
  }
}

async function runV2RuntimeAction(packageName, action) {
  if (!packageName || state.v2.busyPkg || state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.v2.busyPkg = packageName;
  state.pendingAction = `v2:${action}:${packageName}`;
  state.v2.errorByPkg[packageName] = null;
  state.v2.messageByPkg[packageName] = null;
  render();
  try {
    const data = await v2Post({ packageName, action }, 25000);
    if (action === "logs") {
      delete state.console.clearedKeys[`v2:${packageName}`];
      state.v2.logsByPkg[packageName] = data.output || "No output yet.";
      state.v2.messageByPkg[packageName] = "Logs refreshed.";
    } else {
      state.v2.messageByPkg[packageName] = data.message || `${action} completed (${data.status || "ok"}).`;
      showNotice(state.v2.messageByPkg[packageName]);
      if (action === "start" || action === "restart" || action === "runLast" || action === "runUploaded") {
        await sleep(800);
      }
      await refresh(false);
      if (state.view === "project" && state.projectKind === `v2:${packageName}`) {
        await loadV2ProjectDetails(packageName, true);
      }
    }
  } catch (error) {
    state.v2.errorByPkg[packageName] = error.message || `Action ${action} failed.`;
    showNotice(state.v2.errorByPkg[packageName], true);
  } finally {
    state.v2.busyPkg = null;
    state.pendingAction = null;
    render();
  }
}

async function runV2StoredArtifact(packageName, artifactId) {
  if (!packageName || !artifactId || state.v2.busyPkg || state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.v2.busyPkg = packageName;
  state.pendingAction = `v2:run:${packageName}`;
  state.v2.errorByPkg[packageName] = null;
  state.v2.messageByPkg[packageName] = null;
  render();
  try {
    const rawArgs = (state.v2.argsByPkg[packageName] || "").trim();
    const data = await v2Post({
      packageName,
      action: "run",
      artifactId,
      arguments: rawArgs,
    }, 25000);
    state.v2.messageByPkg[packageName] = data.message || "Started on this phone.";
    await sleep(900);
    await refresh(false);
    await loadV2ProjectDetails(packageName, true);
  } catch (error) {
    state.v2.errorByPkg[packageName] = error.message || "Could not run selected file.";
  } finally {
    state.v2.busyPkg = null;
    state.pendingAction = null;
    render();
  }
}

async function uploadV2Artifact(packageName, file, { autoStart = false, onProgress = null } = {}) {
  const runtime = findV2Runtime(packageName);
  if (!runtime) throw new Error("This runtime is not installed on the phone.");
  const ext = v2RuntimeExt(runtime);
  const safeName = file.name.replace(/[^A-Za-z0-9._-]/g, "_").replace(/^\.+/, "");
  if (ext && !safeName.toLowerCase().endsWith(ext)) {
    throw new Error(`${runtime.displayName} expects a ${ext} file.`);
  }
  const maxBytes = v2RuntimeMaxBytes(runtime);
  if (!file.size) {
    throw new Error(`${file.name} is empty.`);
  }
  if (maxBytes != null && file.size > maxBytes) {
    throw new Error(`${file.name} exceeds the ${Math.round(maxBytes / (1024 * 1024))} MB limit for ${runtime.displayName}.`);
  }
  const begin = await v2Post({
    packageName,
    action: "uploadBegin",
    fileName: safeName,
    totalBytes: file.size,
  }, 15000);
  const chunkSize = 96 * 1024;
  let sent = 0;
  for (let offset = 0; offset < file.size; offset += chunkSize) {
    const slice = file.slice(offset, Math.min(file.size, offset + chunkSize));
    const content = await fileBase64(slice);
    await v2Post({
      packageName,
      action: "uploadChunk",
      uploadId: begin.uploadId,
      content,
    }, 20000);
    sent = Math.min(file.size, offset + chunkSize);
    if (onProgress) onProgress(sent, file.size);
  }
  const finished = await v2Post({
    packageName,
    action: "uploadFinish",
    uploadId: begin.uploadId,
    autoStart,
  }, 25000);
  state.v2.uploadedByPkg[packageName] = { fileName: finished.fileName || safeName, bytes: finished.bytes || file.size };
  return finished;
}

async function uploadV2FromProjectPage(packageName, input) {
  const file = input.files?.[0];
  if (!file || state.v2.busyPkg) { input.value = ""; return; }
  state.v2.busyPkg = packageName;
  state.v2.errorByPkg[packageName] = null;
  state.v2.messageByPkg[packageName] = `Uploading ${file.name}...`;
  render();
  try {
    const res = await uploadV2Artifact(packageName, file, {
      autoStart: true,
      onProgress: (sent, total) => {
        const pct = Math.min(100, Math.round((sent / total) * 100));
        state.v2.messageByPkg[packageName] = `Uploading ${file.name}: ${pct}%`;
      },
    });
    state.v2.messageByPkg[packageName] = res.message || `Uploaded and started ${file.name}.`;
    showNotice(state.v2.messageByPkg[packageName]);
    await sleep(900);
    await refresh(false);
    await loadV2ProjectDetails(packageName, true);
  } catch (error) {
    state.v2.errorByPkg[packageName] = error.message || "Upload failed.";
    showNotice(state.v2.errorByPkg[packageName], true);
  } finally {
    state.v2.busyPkg = null;
    input.value = "";
    render();
  }
}

async function runPostgresServerAction(action) {
  const pg = installedPostgresRuntime();
  if (!pg || state.postgres.loading || state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.postgres.loading = true;
  state.pendingAction = `pg:${action}`;
  state.postgres.error = null;
  state.postgres.message = null;
  render();
  try {
    const data = await v2Post({ packageName: pg.packageName, action });
    state.postgres.message = data.message || `PostgreSQL ${action}: ${data.status || "ok"}.`;
    await refresh(false);
    if (action === "start" || action === "restart") {
      await loadPostgresTables(true);
    } else if (action === "stop") {
      state.postgres.tables = null;
      state.postgres.selectedTable = null;
      state.postgres.tablePreview = null;
    }
  } catch (error) {
    state.postgres.error = error.message || `PostgreSQL ${action} failed.`;
  } finally {
    state.postgres.loading = false;
    state.pendingAction = null;
    render();
  }
}

async function loadPostgresTables(force = false) {
  const pg = installedPostgresRuntime();
  if (!pg || !pg.running) return;
  if (state.postgres.loading && !force) return;
  state.postgres.loading = true;
  state.postgres.error = null;
  if (state.view === "database" && state.databaseEngine === "postgresql") render();
  try {
    const data = await v2Post({ packageName: pg.packageName, action: "tables" });
    state.postgres.tables = data.tables || [];
  } catch (error) {
    state.postgres.error = error.message || "Could not list PostgreSQL tables.";
  } finally {
    state.postgres.loading = false;
    if (state.view === "database" && state.databaseEngine === "postgresql") render();
  }
}

async function openPostgresTable(schema, tableName) {
  const pg = installedPostgresRuntime();
  if (!pg || !pg.running || !tableName) return;
  state.postgres.selectedTable = `${schema}.${tableName}`;
  state.postgres.loading = true;
  state.postgres.error = null;
  render();
  try {
    state.postgres.tablePreview = await v2Post({
      packageName: pg.packageName,
      action: "table",
      schema,
      table: tableName,
    });
  } catch (error) {
    state.postgres.error = error.message || `Could not preview ${schema}.${tableName}.`;
  } finally {
    state.postgres.loading = false;
    render();
  }
}

async function runPostgresSql(queryOverride = null) {
  const pg = installedPostgresRuntime();
  if (!pg || !pg.running) return;
  const query = (queryOverride != null ? queryOverride : state.postgres.sql || "").trim();
  if (!query) {
    state.postgres.error = "Enter a SQL query first.";
    render();
    return;
  }
  state.postgres.sql = query;
  state.postgres.loading = true;
  state.postgres.error = null;
  state.postgres.message = null;
  render();
  try {
    const data = await v2Post({ packageName: pg.packageName, action: "sql", query });
    state.postgres.queryOutput = data.output || "(ok, no rows returned)";
    state.postgres.message = "Query completed.";
  } catch (error) {
    state.postgres.error = error.message || "SQL query failed.";
  } finally {
    state.postgres.loading = false;
    render();
  }
}

async function loadPostgresLogs() {
  const pg = installedPostgresRuntime();
  if (!pg) return;
  state.postgres.loading = true;
  state.postgres.error = null;
  render();
  try {
    const data = await v2Post({ packageName: pg.packageName, action: "logs" });
    state.postgres.logs = data.output || "No PostgreSQL server logs yet.";
  } catch (error) {
    state.postgres.error = error.message || "Could not load PostgreSQL logs.";
  } finally {
    state.postgres.loading = false;
    render();
  }
}

async function loadSqliteDatabases(force = false, kindOverride = null) {
  const kind = kindOverride || selectedSqliteKind();
  const changedProject = state.sqlite.kind !== kind;
  if (changedProject) {
    state.sqlite.kind = kind;
    state.sqlite.selectedDatabase = null;
    state.sqlite.tables = null;
    state.sqlite.selectedTable = null;
    state.sqlite.tablePreview = null;
    state.sqlite.queryResult = null;
    state.sqlite.allowWrite = false;
    state.sqlite.writeConfirmed = false;
  }
  if (state.sqlite.loading && !force) return;
  state.sqlite.loading = true;
  state.sqlite.error = null;
  if (state.view === "database" && state.databaseEngine === "sqlite") render();
  try {
    const result = await sqlitePost("/api/sqlite/databases", { kind });
    state.sqlite.kind = result.kind || kind;
    state.sqlite.pack = result.pack || null;
    state.sqlite.databases = result.databases || [];
    const current = state.sqlite.selectedDatabase;
    const stillExists = current && state.sqlite.databases.some(db => db.path === current);
    state.sqlite.selectedDatabase = stillExists ? current : (state.sqlite.databases[0]?.path || null);
    if (state.sqlite.pack?.ready && state.sqlite.selectedDatabase) {
      const tablesResult = await sqlitePost("/api/sqlite/tables", {
        kind: state.sqlite.kind,
        database: state.sqlite.selectedDatabase,
      });
      state.sqlite.tables = tablesResult;
      if (state.sqlite.selectedTable && !(tablesResult.tables || []).some(t => t.name === state.sqlite.selectedTable)) {
        state.sqlite.selectedTable = null;
        state.sqlite.tablePreview = null;
      }
    } else {
      state.sqlite.tables = null;
      state.sqlite.selectedTable = null;
      state.sqlite.tablePreview = null;
    }
    if (state.sqlite.pack?.ready) {
      const backupsResult = await sqlitePost("/api/sqlite/backups", {
        kind: state.sqlite.kind,
        action: "list",
      }).catch(() => ({ backups: [] }));
      state.sqlite.backups = backupsResult.backups || [];
    } else {
      state.sqlite.backups = [];
    }
  } catch (error) {
    if (error.name !== "AbortError") {
      state.sqlite.error = error.message || "The phone could not list SQLite databases.";
      showNotice(state.sqlite.error, true);
    }
  } finally {
    state.sqlite.loading = false;
    if (state.view === "database" && state.databaseEngine === "sqlite") render();
  }
}

async function selectSqliteDatabase(dbPath) {
  const kind = selectedSqliteKind();
  state.sqlite.selectedDatabase = dbPath;
  state.sqlite.selectedTable = null;
  state.sqlite.tablePreview = null;
  state.sqlite.queryResult = null;
  state.sqlite.allowWrite = false;
  state.sqlite.writeConfirmed = false;
  state.sqlite.loading = true;
  state.sqlite.error = null;
  state.sqlite.message = null;
  render();
  try {
    state.sqlite.tables = await sqlitePost("/api/sqlite/tables", { kind, database: dbPath });
  } catch (error) {
    if (error.name !== "AbortError") {
      state.sqlite.tables = null;
      state.sqlite.error = error.message || "The phone could not read SQLite tables.";
      showNotice(state.sqlite.error, true);
    }
  } finally {
    state.sqlite.loading = false;
    render();
  }
}

async function createSqliteDatabase() {
  const kind = selectedSqliteKind();
  const name = (state.sqlite.newDbName || "").trim();
  if (!name) {
    state.sqlite.error = "Enter a database file name (for example app.db).";
    render();
    return;
  }
  const confirmed = window.confirm(`Create SQLite database "${name}" inside the ${kind} project on this phone?`);
  if (!confirmed) return;
  state.sqlite.loading = true;
  state.sqlite.error = null;
  state.sqlite.message = null;
  render();
  try {
    const created = await sqlitePost("/api/sqlite/create", { kind, name, confirmCreate: true });
    state.sqlite.newDbName = "";
    state.sqlite.selectedDatabase = created.path;
    state.sqlite.allowWrite = false;
    state.sqlite.writeConfirmed = false;
    state.sqlite.message = created.message || `Created ${created.path}.`;
    showNotice(state.sqlite.message);
    await loadSqliteDatabases(true, kind);
  } catch (error) {
    if (error.name !== "AbortError") {
      state.sqlite.error = error.message || "The phone could not create this SQLite database.";
      showNotice(state.sqlite.error, true);
    }
    state.sqlite.loading = false;
    render();
  }
}

async function openSqliteTable(tableName) {
  const kind = selectedSqliteKind();
  const database = state.sqlite.selectedDatabase;
  if (!database) return;
  state.sqlite.selectedTable = tableName;
  state.sqlite.tablePreview = null;
  state.sqlite.loading = true;
  state.sqlite.error = null;
  render();
  try {
    state.sqlite.tablePreview = await sqlitePost("/api/sqlite/table", {
      kind,
      database,
      table: tableName,
    });
  } catch (error) {
    if (error.name !== "AbortError") {
      state.sqlite.error = error.message || "The phone could not preview this SQLite table.";
      showNotice(state.sqlite.error, true);
    }
  } finally {
    state.sqlite.loading = false;
    render();
  }
}

function toggleSqliteWriteMode() {
  if (state.sqlite.allowWrite) {
    state.sqlite.allowWrite = false;
    state.sqlite.writeConfirmed = false;
    state.sqlite.message = "Read-only mode active.";
    state.sqlite.error = null;
    render();
    return;
  }
  const db = state.sqlite.selectedDatabase || "the selected SQLite database";
  const confirmed = window.confirm(
    `Enable SQLite write mode for "${db}"?\n\nThis allows CREATE, INSERT, UPDATE, DELETE, and transactions against this project database file.`,
  );
  if (!confirmed) return;
  state.sqlite.allowWrite = true;
  state.sqlite.writeConfirmed = true;
  state.sqlite.error = null;
  state.sqlite.message = "Write mode enabled for this database.";
  render();
}

async function runSqliteQuery() {
  const kind = selectedSqliteKind();
  const database = state.sqlite.selectedDatabase;
  if (!database) {
    state.sqlite.error = "Select or create a SQLite database first.";
    render();
    return;
  }
  state.sqlite.loading = true;
  state.sqlite.error = null;
  state.sqlite.message = null;
  render();
  try {
    const result = await sqlitePost("/api/sqlite/query", {
      kind,
      database,
      sql: state.sqlite.sql,
      allowWrite: state.sqlite.allowWrite,
      writeConfirmed: state.sqlite.allowWrite && state.sqlite.writeConfirmed,
    }, 5500);
    state.sqlite.queryResult = result;
    state.sqlite.message = result.message || "Query completed.";
    if (state.sqlite.allowWrite) {
      state.sqlite.tables = await sqlitePost("/api/sqlite/tables", { kind, database }).catch(() => state.sqlite.tables);
    }
  } catch (error) {
    if (error.name !== "AbortError") {
      state.sqlite.error = error.message || "SQLite could not run that query.";
      showNotice(state.sqlite.error, true);
    }
  } finally {
    state.sqlite.loading = false;
    render();
  }
}

function openProjectSqlite(kind) {
  state.databaseEngine = "sqlite";
  state.sqlite.kind = kind;
  location.hash = "database";
  if (state.view === "database") {
    render();
    loadSqliteDatabases(true, kind);
  }
}

async function importSqlite(input) {
  const file = input.files?.[0];
  if (!file) return;
  const kind = selectedSqliteKind();
  const area = input.closest("[data-sqlite-import-area]");
  const status = area?.querySelector("[data-sqlite-import-status]");
  const lowerName = file.name.toLowerCase();
  const isSql = lowerName.endsWith(".sql");
  const isBinary = lowerName.endsWith(".db") || lowerName.endsWith(".sqlite") || lowerName.endsWith(".sqlite3");
  if (!isSql && !isBinary) {
    showNotice("Choose a SQLite .sql, .db, .sqlite, or .sqlite3 file.", true);
    input.value = "";
    return;
  }

  let database = state.sqlite.selectedDatabase;
  let replace = false;
  let overwriteConfirmed = false;
  const format = isBinary ? "sqlite_file" : "sql";

  if (isSql) {
    if (!database) {
      showNotice("Select or create a SQLite database before importing a .sql dump.", true);
      input.value = "";
      return;
    }
    const maximumBytes = 16 * 1024 * 1024;
    if (!file.size || file.size > maximumBytes) {
      showNotice("The SQL file must be smaller than 16 MB.", true);
      input.value = "";
      return;
    }
    replace = !!area?.querySelector("[data-sqlite-import-replace]")?.checked;
    const replaceNote = replace
      ? "\n\nLinkora will first save a verified SQLite backup, then replace existing tables inside one transaction."
      : "";
    const confirmed = window.confirm(
      `Import "${file.name}" into "${database}" (${kind} project)?${replaceNote}`,
    );
    if (!confirmed) {
      input.value = "";
      return;
    }
  } else {
    const maximumBytes = 32 * 1024 * 1024;
    if (!file.size || file.size > maximumBytes) {
      showNotice("The SQLite database file must be smaller than 32 MB.", true);
      input.value = "";
      return;
    }
    const defaultTarget = database || file.name;
    const chosenTarget = window.prompt(
      `Target project database path inside ${kind} project (e.g. app.db):`,
      defaultTarget,
    );
    if (!chosenTarget || !chosenTarget.trim()) {
      input.value = "";
      return;
    }
    database = chosenTarget.trim();
    const existingList = state.sqlite.databases || [];
    const normalizedMatch = database.includes(".") ? database : `${database}.db`;
    const willOverwrite = existingList.some(item => item.path === database || item.path === normalizedMatch);
    if (willOverwrite) {
      const overwriteOk = window.confirm(
        `Database "${database}" already exists in the ${kind} project.\n\nLinkora will first create and verify a recoverable SQLite backup, validate "${file.name}" with PRAGMA integrity_check, and overwrite "${database}" using SQLite's online backup engine. Continue?`,
      );
      if (!overwriteOk) {
        input.value = "";
        return;
      }
      overwriteConfirmed = true;
    } else {
      const importOk = window.confirm(
        `Validate and import "${file.name}" as "${database}" in the ${kind} project?`,
      );
      if (!importOk) {
        input.value = "";
        return;
      }
    }
  }

  state.sqlite.importing = true;
  state.sqlite.error = null;
  state.sqlite.message = null;
  input.disabled = true;
  if (status) status.textContent = `Preparing ${file.name}...`;
  try {
    const upload = await request("/api/sqlite/import", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: JSON.stringify({
        action: "begin",
        kind,
        database,
        fileName: file.name,
        totalBytes: file.size,
        format,
        replace,
        overwriteConfirmed,
        confirmImport: true,
      }),
      timeoutMs: 12000,
    });
    const chunkBytes = 64 * 1024;
    for (let offset = 0; offset < file.size; offset += chunkBytes) {
      const chunk = file.slice(offset, Math.min(file.size, offset + chunkBytes));
      const result = await request("/api/sqlite/import", {
        method: "POST",
        headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
        body: JSON.stringify({
          action: "chunk",
          uploadId: upload.uploadId,
          offset,
          encoding: "base64",
          content: await fileBase64(chunk),
        }),
        timeoutMs: 15000,
      });
      const progress = Math.min(100, Math.round(result.receivedBytes / result.totalBytes * 100));
      if (status) status.textContent = `Uploading ${file.name}: ${progress}%`;
    }
    if (status) status.textContent = `Validating and importing into ${database} on the Android phone...`;
    const result = await request("/api/sqlite/import", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: JSON.stringify({ action: "finish", uploadId: upload.uploadId }),
      timeoutMs: 60000,
    });
    if (result.database) state.sqlite.selectedDatabase = result.database;
    state.sqlite.selectedTable = null;
    state.sqlite.tablePreview = null;
    state.sqlite.message = result.message || `Imported ${file.name} into ${database}.`;
    showNotice(state.sqlite.message);
    if (status) status.textContent = state.sqlite.message;
    await loadSqliteDatabases(true, kind);
  } catch (error) {
    state.sqlite.error = error.message || "The phone could not import this SQLite file.";
    if (status) status.textContent = state.sqlite.error;
    showNotice(state.sqlite.error, true);
  } finally {
    state.sqlite.importing = false;
    input.disabled = false;
    input.value = "";
    if (state.view === "database" && state.databaseEngine === "sqlite") render();
  }
}

async function restoreSqliteBackup(backupName) {
  const kind = selectedSqliteKind();
  const database = state.sqlite.selectedDatabase;
  if (!database) {
    showNotice("Select a SQLite database to restore into.", true);
    return;
  }
  const confirmed = window.confirm(
    `Restore verified backup "${backupName}" into "${database}" (${kind} project)?\n\nSQLite will verify backup integrity first and restore safely through its online backup engine.`,
  );
  if (!confirmed) return;
  state.sqlite.loading = true;
  state.sqlite.error = null;
  state.sqlite.message = null;
  render();
  try {
    const result = await sqlitePost("/api/sqlite/backups", {
      kind,
      action: "restore",
      database,
      backupName,
      confirmRestore: true,
    }, 45000);
    state.sqlite.selectedTable = null;
    state.sqlite.tablePreview = null;
    state.sqlite.queryResult = null;
    state.sqlite.message = result.message || `Restored ${backupName} into ${database}.`;
    showNotice(state.sqlite.message);
    await loadSqliteDatabases(true, kind);
  } catch (error) {
    if (error.name !== "AbortError") {
      state.sqlite.error = error.message || "The phone could not restore this SQLite backup.";
      showNotice(state.sqlite.error, true);
    }
    state.sqlite.loading = false;
    render();
  }
}

async function importDatabase(input) {
  const file = input.files?.[0];
  if (!file) return;
  const area = input.closest("[data-database-import-area]");
  const status = area?.querySelector("[data-database-import-status]");
  const maximumBytes = 64 * 1024 * 1024;
  if (!file.name.toLowerCase().endsWith(".sql")) {
    showNotice("Choose a MariaDB or MySQL .sql dump.", true);
    input.value = "";
    return;
  }
  if (!file.size || file.size > maximumBytes) {
    showNotice("The SQL dump must be smaller than 64 MB.", true);
    input.value = "";
    return;
  }
  const confirmed = window.confirm(
    `Run an additive MariaDB import for "${file.name}"?\n\nExisting tables will not be dropped (replacing MariaDB tables is disabled until a complete verified backup and restore workflow is available).`,
  );
  if (!confirmed) {
    input.value = "";
    return;
  }
  state.databaseImporting = true;
  input.disabled = true;
  if (status) status.textContent = `Preparing ${file.name}...`;
  try {
    const upload = await request("/api/database/import", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: JSON.stringify({ action: "begin", fileName: file.name, totalBytes: file.size, replace: false }),
      timeoutMs: 12000,
    });
    const chunkBytes = 64 * 1024;
    for (let offset = 0; offset < file.size; offset += chunkBytes) {
      const chunk = file.slice(offset, Math.min(file.size, offset + chunkBytes));
      const result = await request("/api/database/import", {
        method: "POST",
        headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
        body: JSON.stringify({
          action: "chunk",
          uploadId: upload.uploadId,
          offset,
          encoding: "base64",
          content: await fileBase64(chunk),
        }),
        timeoutMs: 15000,
      });
      const progress = Math.min(100, Math.round(result.receivedBytes / result.totalBytes * 100));
      if (status) status.textContent = `Uploading ${file.name}: ${progress}%`;
    }
    if (status) status.textContent = "Importing tables on the Android phone...";
    const result = await request("/api/database/import", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: JSON.stringify({ action: "finish", uploadId: upload.uploadId }),
      timeoutMs: 120000,
    });
    state.databaseTables = null;
    state.databaseTable = null;
    showNotice(result.message || `Imported ${file.name}.`);
    if (state.view === "database") await loadDatabaseTables(true);
    else await refresh(false);
  } catch (error) {
    showNotice(error.message || "The phone could not import this SQL dump.", true);
    if (status) status.textContent = error.message || "Import failed.";
  } finally {
    state.databaseImporting = false;
    input.disabled = false;
    input.value = "";
  }
}

async function latestRuntimeFailure(kind) {
  const logs = await request("/api/logs?limit=80").catch(() => null);
  if (!logs) return null;
  state.data.logs = logs;
  const lines = (logs.lines || []).filter(line => line.source === kind);
  const failure = [...lines].reverse().find(line => /fail|error|invalid|missing|refused|unavailable/i.test(line.text || ""));
  return failure?.text || null;
}

function metric(label, value, detail, amount) {
  return `<article class="metric"><div class="metric-label">${esc(label)}</div><div class="metric-value">${esc(value)}</div><div class="metric-detail">${esc(detail)}</div><div class="bar"><span style="width:${amount}%"></span></div></article>`;
}

function renderOverview() {
  const ov = state.data.overview || {}, storage = state.data.storage || {}, db = state.data.database || {};
  const ramUsed = Math.max(0, (ov.ramTotalBytes || 0) - (ov.ramAvailableBytes || 0));
  const diskUsed = Math.max(0, (storage.volumeTotalBytes || 0) - (storage.volumeAvailableBytes || 0));
  const project = (state.data.projects?.projects || []).find(item => item.kind === state.data.projects?.active);
  const projectAction = !project
    ? `<button class="button" type="button" data-open-project-dialog>Add your first project</button>`
    : project.running
      ? `<a class="button button-link" href="#project/${encodeURIComponent(project.kind)}">Manage running project</a><button class="button danger" type="button" data-action="server/stop">Stop</button>`
      : project.runtimeReady
        ? `<button class="button" type="button" data-run-project="${esc(project.kind)}">Run project</button><a class="button secondary button-link" href="#project/${encodeURIComponent(project.kind)}">Project settings</a>`
        : `<a class="button button-link" href="#runtimes">Set up ${esc(project.kind)} runtime</a><a class="button secondary button-link" href="#project/${encodeURIComponent(project.kind)}">Project settings</a>`;
  const dbAvail = databaseProviderAvailability();
  const dbCardBody = dbAvail.mariadb.ready
    ? `<p class="status-copy">${esc(db.message || "MariaDB is installed on this phone.")}</p><div class="action-row project-actions"><button class="button" data-action="database/start" ${db.running ? "disabled" : ""}>Start MariaDB</button><button class="button danger" data-action="database/stop" ${db.running ? "" : "disabled"}>Stop</button></div>`
    : dbAvail.postgresql.ready
      ? `<p class="status-copy">${esc(dbAvail.postgresql.message || "PostgreSQL is installed on this phone.")}</p><div class="action-row project-actions"><button class="button" type="button" data-pg-action="start" ${dbAvail.postgresql.runtime?.running ? "disabled" : ""}>Start PostgreSQL</button><button class="button danger" type="button" data-pg-action="stop" ${dbAvail.postgresql.runtime?.running ? "" : "disabled"}>Stop</button></div>`
      : dbAvail.sqlite.ready
        ? `<p class="status-copy">SQLite v${esc(dbAvail.sqlite.version || "")} is ready for project-scoped databases.</p><div class="action-row project-actions"><a class="button secondary button-link" href="#database">Browse SQLite</a></div>`
        : `<p class="status-copy">No database module is installed on this phone yet.</p><div class="action-row project-actions"><a class="button secondary button-link" href="#database">Database info</a></div>`;
  return `
    <section class="workspace-command">
      <div class="workspace-state"><span class="status-dot ${project?.running ? "online" : ""}"></span><div><p class="eyebrow">${project ? "Active project" : "Ready for a project"}</p><h2>${esc(project?.name || "Run a project from this Android phone")}</h2><p>${project ? (project.running ? `${project.kind} is running on the phone.` : `${project.kind} is ready but not running.`) : "Upload a project folder, Python script, or Java JAR from this PC."}</p></div></div>
      <div class="workspace-actions">${projectAction}<button class="button secondary" type="button" data-open-project-dialog>Add project</button></div>
    </section>
    <div class="section-head resource-heading"><div><h2>Phone resources</h2><p>${state.online ? `Live capacity reported by ${esc(ov.deviceModel || "the Android host")}.` : "Showing last cached snapshot while disconnected."}</p></div>${badge(ov.activeServerRunning ? "Server running" : "Server stopped", !!ov.activeServerRunning)}</div>
    <div class="grid metrics">
      ${metric("Device RAM", bytes(ramUsed), `${bytes(ov.ramAvailableBytes)} free of ${bytes(ov.ramTotalBytes)}`, percent(ramUsed, ov.ramTotalBytes))}
      ${metric("Device storage", bytes(diskUsed), `${bytes(storage.volumeAvailableBytes)} free of ${bytes(storage.volumeTotalBytes)}`, percent(diskUsed, storage.volumeTotalBytes))}
      ${metric("Battery", ov.batteryPercent == null ? "--" : `${ov.batteryPercent}%`, ov.batteryCharging ? "Charging" : "On battery", ov.batteryPercent || 0)}
      ${metric("App uptime", duration(ov.appUptimeSeconds), `Thermal: ${ov.thermalStatus || "unavailable"}`, Math.min(100, (ov.appUptimeSeconds || 0) / 864))}
    </div>
    <div class="grid overview-layout">
      <section class="panel"><div class="panel-title-row"><h3>Project details</h3>${project ? `<a class="text-link" href="#projects">All projects</a>` : ""}</div><dl class="facts">
        <dt>Name</dt><dd>${esc(ov.activeProjectName)}</dd><dt>Type</dt><dd>${esc(ov.activeProjectKind)}</dd>
        <dt>Location</dt><dd>${esc(project?.location || "--")}</dd><dt>Local URL</dt><dd>${esc(project?.localUrl || ov.localNetworkUrl || "Not running")}</dd>
        <dt>Entry point</dt><dd>${esc(project?.entryPoint || "--")}</dd><dt>Files</dt><dd>${esc(project?.fileCount ?? "--")}</dd>
      </dl></section>
      <section class="panel"><div class="panel-title-row"><h3>Database</h3><a class="text-link" href="#database">Open database</a></div>${dbCardBody}</section>
    </div>`;
}

function table(headers, rows) {
  if (!rows.length) return empty("Nothing to show yet.");
  return `<div class="table-wrap"><table><thead><tr>${headers.map(h => `<th>${esc(h)}</th>`).join("")}</tr></thead><tbody>${rows.join("")}</tbody></table></div>`;
}
function renderProjects() {
  const data = state.data.projects || {};
  const visibleCore = (data.projects || []).filter(p => p.kind === "static" || p.runtimeReady || p.kind === data.active || !p.isStarter);
  const v2List = installedRunnableV2Runtimes();
  const q = (state.projectsUi.search || "").trim().toLowerCase();
  const f = state.projectsUi.filter || "all";
  const compact = !!state.projectsUi.compact;

  const filteredCore = visibleCore.filter(p => {
    if (f === "runtimes") return false;
    if (f === "running" && !p.running) return false;
    if (q && !`${p.name} ${p.kind} ${p.location}`.toLowerCase().includes(q)) return false;
    return true;
  });
  const filteredV2 = v2List.filter(r => {
    if (f === "web") return false;
    if (f === "running" && !r.running) return false;
    if (q && !`${r.displayName} ${r.packageName} ${r.message || ""}`.toLowerCase().includes(q)) return false;
    return true;
  });

  const coreItems = filteredCore.map(p => {
    const active = p.kind === data.active;
    const primary = p.running
      ? `<a class="button button-link" href="#project/${encodeURIComponent(p.kind)}">Manage</a>`
      : p.runtimeReady
        ? `<button class="button" type="button" data-run-project="${esc(p.kind)}">Run</button>`
        : `<a class="button button-link" href="#runtimes">Set up</a>`;
    if (compact) {
      return `<tr>
        <td><strong>${esc(p.name)}</strong><small>${esc(p.kind)} · ${esc(p.location)}</small></td>
        <td>${p.running ? badge("Running") : active ? badge("Active", false) : badge("Stopped", false)}</td>
        <td>${esc(p.fileCount)} files · ${bytes(p.storageBytes)}</td>
        <td><div class="action-row">${primary}<a class="button secondary button-link" href="#project/${encodeURIComponent(p.kind)}">Settings</a>${p.running ? `<button class="button danger" type="button" data-action="server/stop">Stop</button>` : ""}</div></td>
      </tr>`;
    }
    return `<article class="project-card ${active ? "active" : ""}">
      <div class="project-card-head"><div><span class="project-kind">${esc(p.kind)}</span><h3>${esc(p.name)}</h3></div>${p.running ? badge("Running") : active ? badge("Active", false) : ""}</div>
      <p>${esc(p.location)}</p>
      <dl class="project-card-facts"><div><dt>Runtime</dt><dd>${p.runtimeReady ? "Ready" : "Missing"}</dd></div><div><dt>Files</dt><dd>${esc(p.fileCount)}</dd></div><div><dt>Storage</dt><dd>${bytes(p.storageBytes)}</dd></div></dl>
      <div class="project-card-actions">${primary}<a class="button secondary button-link" href="#project/${encodeURIComponent(p.kind)}">Settings</a>${p.running ? `<button class="button danger" type="button" data-action="server/stop">Stop</button>` : ""}</div>
    </article>`;
  });
  const v2Items = filteredV2.map(r => {
    const pkg = r.packageName || "";
    const isQa = pkg.endsWith(".qa");
    const kindKey = `v2:${pkg}`;
    const ext = v2RuntimeExt(r);
    const busy = state.v2.busyPkg === pkg;
    const st = normalizeRuntimeState(r, "Ready");
    const primary = r.running
      ? `<a class="button button-link" href="#project/${encodeURIComponent(kindKey)}">Manage</a>`
      : `<button class="button" type="button" data-v2-action="runLast" data-v2-pkg="${esc(pkg)}" ${busy ? "disabled" : ""}>Run ${ext === ".jar" ? "JAR" : "script"}</button>`;
    const titleLabel = isQa ? `${r.displayName} (QA)` : r.displayName;
    if (compact) {
      return `<tr>
        <td><strong>${esc(titleLabel)}</strong><small>${ext === ".jar" ? "Java JAR" : "Python script"} · v${esc(String(r.version || "2").replace(/^v/, ""))}</small></td>
        <td>${badge(st.label, st.online)}</td>
        <td>${esc(r.message || "Ready")}</td>
        <td><div class="action-row">${primary}<a class="button secondary button-link" href="#project/${encodeURIComponent(kindKey)}">Manage</a>${r.running ? `<button class="button danger" type="button" data-v2-action="stop" data-v2-pkg="${esc(pkg)}" ${busy ? "disabled" : ""}>Stop</button>` : ""}</div></td>
      </tr>`;
    }
    return `<article class="project-card ${r.running ? "active" : ""}">
      <div class="project-card-head"><div><span class="project-kind">${esc(titleLabel)}</span><h3>${esc(r.displayName)} Runtime</h3></div>${badge(st.label, st.online)}</div>
      <p>${esc(r.message || `Installed v${String(r.version || "2").replace(/^v/, "")} runtime on this phone.`)}</p>
      <dl class="project-card-facts"><div><dt>Runtime</dt><dd>v${esc(String(r.version || "2").replace(/^v/, ""))}</dd></div><div><dt>Type</dt><dd>${ext === ".jar" ? "Java JAR" : "Python script"}</dd></div><div><dt>State</dt><dd>${esc(st.label)}</dd></div></dl>
      <div class="project-card-actions">${primary}<a class="button secondary button-link" href="#project/${encodeURIComponent(kindKey)}">Manage</a>${r.running ? `<button class="button danger" type="button" data-v2-action="stop" data-v2-pkg="${esc(pkg)}" ${busy ? "disabled" : ""}>Stop</button>` : ""}</div>
    </article>`;
  });
  const totalCount = visibleCore.length + v2List.length;
  const runningCount = visibleCore.filter(p => p.running).length + v2List.filter(r => r.running).length;
  const allItems = [...coreItems, ...v2Items];
  const filterBar = totalCount ? `<div class="filter-bar">
    <input class="filter-search" type="search" placeholder="Search projects & runtimes…" value="${esc(state.projectsUi.search)}" data-projects-search>
    <div class="filter-pills" role="group" aria-label="Filter projects">
      ${[
        ["all", `All (${totalCount})`],
        ["running", `Running (${runningCount})`],
        ["web", `Web (${visibleCore.length})`],
        ["runtimes", `Runtimes (${v2List.length})`],
      ].map(([id, label]) => `<button class="filter-pill ${f === id ? "active" : ""}" type="button" data-projects-filter="${id}">${esc(label)}</button>`).join("")}
    </div>
    <button class="button secondary" type="button" data-projects-toggle-view style="min-height:34px;padding:0 12px;font-size:12px;">${compact ? "Card view" : "Compact list"}</button>
  </div>` : "";
  const body = allItems.length
    ? (compact ? table(["Project", "State", "Details", "Actions"], allItems) : `<div class="project-cards">${allItems.join("")}</div>`)
    : totalCount
      ? empty(`No projects match "${q || f}".`)
      : `<section class="empty-projects"><h3>No projects yet</h3><p>Choose a folder or script from this PC and Linkora will copy it to the phone.</p><button class="button" type="button" data-open-project-dialog>Add your first project</button></section>`;
  return `<div class="section-head"><div><h2>Projects on this phone</h2><p>Choose a project to run, upload scripts or JARs, configure, or publish.</p></div><button class="button" type="button" data-open-project-dialog>Add project</button></div>
    ${filterBar}
    ${body}`;
}

function renderPublishing(project, active, network, connector) {
  const publishing = state.data.publishing;
  const tunnelOnline = active && network.tunnelState === "running" && network.tunnelHostname;
  if (tunnelOnline) {
    return `<p class="status-copy">This project is publicly available through Linkora.</p>
      <a class="public-url" href="https://${esc(network.tunnelHostname)}" target="_blank" rel="noopener">https://${esc(network.tunnelHostname)}</a>
      <div class="panel-footer"><a class="button secondary button-link" href="https://${esc(network.tunnelHostname)}" target="_blank" rel="noopener">Open public site</a><button class="button danger" type="button" data-publish-stop>Stop public access</button></div>`;
  }
  if (!active) {
    return `<p class="status-copy">Make this project active before publishing it. The active project owns the phone's local service port.</p><div class="panel-footer"><button class="button" type="button" data-activate-project="${esc(project.kind)}">Make active</button></div>`;
  }
  if (connector.installState !== "installed") {
    return `<p class="status-copy">Install the Linkora Connector Runtime Pack before publishing this project.</p>`;
  }
  if (state.publishingLoading && !publishing) {
    return `<p class="status-copy">Checking the Linkora account and available hostnames...</p>`;
  }
  if (!publishing) {
    return `<p class="status-copy">Connect this phone to your Linkora account, then choose a free hostname for the running project.</p><div class="panel-footer"><button class="button" type="button" data-publish-load>Set up public access</button></div>`;
  }
  if (publishing.state === "awaiting_approval") {
    return `<p class="status-copy">Approve this phone from your PC browser. Your password is entered only on linkora.top.</p>
      <div class="device-code"><span>Device code</span><strong>${esc(publishing.userCode)}</strong></div>
      <div class="panel-footer"><a class="button button-link" href="${esc(publishing.verificationUrl)}" target="_blank" rel="noopener">Continue sign in</a><button class="button secondary" type="button" data-account-poll>I've approved it</button></div>`;
  }
  if (publishing.state !== "signed_in") {
    return `<p class="status-copy">Sign in from this PC to reserve or connect a free Linkora hostname. The access token will remain encrypted on the phone.</p><div class="panel-footer"><button class="button" type="button" data-account-start>Sign in to Linkora</button></div>`;
  }
  const existing = (publishing.hostnames || []).map(hostname => `
    <div class="publish-row"><div><strong>${esc(hostname.hostname)}</strong><small>${esc(hostname.status || "Available")}</small></div><button class="button secondary" type="button" data-publish-connect="${esc(hostname.id)}" ${hostname.tunnelId ? "" : "disabled"}>Connect</button></div>`).join("");
  const pools = (publishing.pools || []).map(pool => `<option value="${esc(pool.id)}">.${esc(pool.domain)}</option>`).join("");
  const reserve = pools
    ? `<div class="publish-form"><label class="field">New hostname<input type="text" data-publish-label maxlength="63" placeholder="my-project" autocomplete="off"></label><label class="field">Domain<select data-publish-pool>${pools}</select></label><button class="button" type="button" data-publish-claim>${project.running ? "Reserve and publish" : "Start, reserve and publish"}</button></div>`
    : `<p class="status-copy">No active Linkora domain pool is available.</p>`;
  return `<div class="publish-account"><div><span>Signed in</span><strong>${esc(publishing.email)}</strong><small>Up to ${esc(publishing.hostnameQuota)} free hostnames</small></div><button class="text-button" type="button" data-account-signout>Sign out</button></div>
    ${existing ? `<div class="publish-list"><p class="publish-label">Existing Linkora hostnames</p>${existing}</div>` : ""}
    <div class="publish-list"><p class="publish-label">New Linkora hostname</p>${reserve}</div>`;
}

function renderDatabaseSetup(project) {
  if (project.kind !== "php") return "";
  const database = state.data.database || {};
  const installed = database.installState === "installed";
  const running = !!database.running;
  const host = database.host || "127.0.0.1";
  const port = database.port || 3307;
  const databaseName = database.databaseName || "linkora";
  const databaseState = running ? "Running" : installed ? (database.phase || "Stopped") : "Runtime missing";
  const setupState = [
    ["1", "MariaDB Runtime Pack", installed ? `Installed ${database.version || ""}`.trim() : "Install it on the phone", installed],
    ["2", "Database service", running ? `Listening on ${host}:${port}` : "Start MariaDB", running],
    ["3", "PHP project", project.running ? "Running with database variables" : "Start the project", project.running],
  ].map(item => `<li class="setup-step ${item[3] ? "complete" : ""}"><span>${item[0]}</span><div><strong>${esc(item[1])}</strong><small>${esc(item[2])}</small></div></li>`).join("");
  const controls = installed
    ? `<button class="button" type="button" data-action="database/start" ${running ? "disabled" : ""}>Start MariaDB</button><button class="button danger" type="button" data-action="database/stop" ${running ? "" : "disabled"}>Stop MariaDB</button><a class="button secondary button-link" href="#database">Browse database</a>`
    : `<a class="button secondary button-link" href="#runtimes">View runtime status</a>`;
  return `<section class="panel database-panel">
    <div class="panel-title-row"><div><p class="eyebrow">Project database</p><h3>MariaDB connection</h3></div>${running ? badge("Running") : badge(databaseState, false)}</div>
    <p class="status-copy">${esc(database.message || "MariaDB is optional for this PHP project.")}</p>
    <ol class="setup-steps">${setupState}</ol>
    <div class="action-row project-actions">${controls}</div>
    ${running ? `<details class="collapsible-panel">
      <summary>Import SQL dump (additive, up to 64 MB)</summary>
      <div class="database-import-inline" data-database-import-area>
        <div><strong>Additive import only</strong><small>Existing tables are preserved inside MariaDB on this phone.</small></div>
        <label class="button secondary file-button">Import SQL<input type="file" accept=".sql,text/sql,application/sql" data-database-import></label>
        <span class="database-import-status" data-database-import-status>Ready for .sql import.</span>
      </div>
    </details>` : ""}
    <details class="collapsible-panel">
      <summary>Connection values &amp; PDO example (<code>${esc(host)}:${esc(port)}</code> · <code>${esc(databaseName)}</code>)</summary>
      <div class="database-layout">
        <div>
          <h4>Connection values</h4>
          <dl class="facts project-facts"><dt>Host</dt><dd><code>${esc(host)}</code></dd><dt>Port</dt><dd><code>${esc(port)}</code></dd><dt>Database</dt><dd><code>${esc(databaseName)}</code></dd><dt>Username</dt><dd><code>DB_USERNAME</code> (injected)</dd><dt>Password</dt><dd><code>DB_PASSWORD</code> (injected)</dd><dt>Access</dt><dd>Loopback only</dd></dl>
        </div>
        <div>
          <div class="code-title"><h4>PDO connection</h4><button class="text-button copy-button" type="button" data-copy-php-database>Copy code</button></div>
          <pre class="code-block"><code>${esc(phpMariaDbSnippet)}</code></pre>
          <div class="env-list" aria-label="Injected database environment variables"><code>DB_HOST</code><code>DB_PORT</code><code>DB_DATABASE</code><code>DB_USERNAME</code><code>DB_PASSWORD</code></div>
        </div>
      </div>
    </details>
  </section>`;
}

function normalizeRuntimeState(runtime, fallback = "Stopped") {
  if (!runtime) return { label: "Unknown", online: false };
  if (runtime.running) return { label: "Running", online: true };
  const phase = String(runtime.phase || "").toLowerCase();
  const msg = String(runtime.message || "").toLowerCase();
  if (phase === "starting") return { label: "Starting", online: false };
  if (phase === "stopping") return { label: "Stopping", online: false };
  if (phase === "error" || phase === "failed") return { label: "Failed", online: false };
  if (phase === "completed" || phase === "finished" || msg.includes("exit code 0") || msg.includes("(exit 0)")) {
    return { label: "Completed", online: true };
  }
  if (phase === "ready") return { label: "Ready", online: false };
  return { label: fallback, online: false };
}

function renderConsoleToolbar(consoleKey, extraButtons = "") {
  return `<div class="console-toolbar">
    ${extraButtons}
    <button class="button secondary" type="button" data-console-copy="${esc(consoleKey)}">Copy</button>
    <button class="button secondary" type="button" data-console-clear="${esc(consoleKey)}" title="Clear display only (does not delete stored logs)">Clear view</button>
    <label class="console-follow"><input type="checkbox" data-console-follow ${state.console.follow ? "checked" : ""}>Follow</label>
  </div>`;
}

function renderV2Project(packageName) {
  const runtime = findV2Runtime(packageName);
  if (!runtime) {
    return `<div class="detail-toolbar"><a class="back-link" href="#projects">Projects</a></div>${empty("Runtime not installed.")}`;
  }
  const ext = v2RuntimeExt(runtime);
  const noun = ext === ".jar" ? "JAR" : "script";
  const busy = state.v2.busyPkg === packageName;
  const artifacts = state.v2.artifactsByPkg[packageName] || [];
  const uploaded = state.v2.uploadedByPkg[packageName] || null;
  const rawLogs = state.v2.logsByPkg[packageName];
  const consoleKey = `v2:${packageName}`;
  const logs = state.console.clearedKeys[consoleKey] ? "" : rawLogs;
  const err = state.v2.errorByPkg[packageName];
  const msg = state.v2.messageByPkg[packageName];
  const argsDraft = state.v2.argsByPkg[packageName] || "";
  const st = normalizeRuntimeState(runtime, artifacts.length || uploaded ? "Ready" : "Stopped");
  const statusBanner = err
    ? `<div class="notice error sqlite-inline-notice">${esc(err)}</div>`
    : msg ? `<div class="notice sqlite-inline-notice">${esc(msg)}</div>` : "";
  const artifactRows = artifacts.map(item => `
    <tr>
      <td><code>${esc(item.name)}</code></td>
      <td>${bytes(item.sizeBytes)}</td>
      <td><button class="button secondary" type="button" data-v2-run-artifact="${esc(item.id)}" data-v2-pkg="${esc(packageName)}" ${busy ? "disabled" : ""}>Run</button></td>
    </tr>`);
  return `
    <div class="detail-toolbar"><a class="back-link" href="#projects">Projects</a>${badge(st.label, st.online)}</div>
    <div class="section-head project-heading">
      <div><p class="eyebrow">${esc(runtime.displayName)} · v${esc(runtime.version || "2")}</p><h2>${esc(runtime.displayName)}</h2></div>
      <div class="action-row">
        <label class="button file-button">Upload &amp; run ${esc(ext || "file")}<input type="file" accept="${esc(ext || "*")}" data-v2-upload-pkg="${esc(packageName)}" ${busy ? "disabled" : ""}></label>
        <button class="button secondary" type="button" data-v2-refresh-pkg="${esc(packageName)}" ${busy ? "disabled" : ""}>Refresh</button>
      </div>
    </div>
    <section class="project-commandbar">
      <div><span class="status-dot ${runtime.running ? "online" : ""}"></span><div><strong>${esc(st.label)}</strong><small>${esc(runtime.message || `${artifacts.length} stored ${noun}${artifacts.length === 1 ? "" : "s"}`)}</small></div></div>
      <div class="action-row">
        <button class="button" type="button" data-v2-action="${uploaded && !artifacts.length ? "runUploaded" : "runLast"}" data-v2-pkg="${esc(packageName)}" ${busy || runtime.running ? "disabled" : ""}>Run last ${esc(noun)}</button>
        <button class="button secondary" type="button" data-v2-action="restart" data-v2-pkg="${esc(packageName)}" ${busy || (!runtime.running && !artifacts.length && !uploaded) ? "disabled" : ""}>Restart</button>
        <button class="button danger" type="button" data-v2-action="stop" data-v2-pkg="${esc(packageName)}" ${busy || !runtime.running ? "disabled" : ""}>Stop</button>
      </div>
    </section>
    ${statusBanner}
    <div class="project-stats">
      <div class="project-stat"><span>State</span><strong>${esc(st.label)}</strong><small>One-shot / process runner</small></div>
      <div class="project-stat"><span>Version</span><strong>v${esc(runtime.version || "2")}</strong><small><code>${esc(packageName)}</code></small></div>
      <div class="project-stat"><span>Stored files</span><strong>${esc(artifacts.length)}</strong><small>${uploaded ? esc(uploaded.fileName) : (v2RuntimeMaxBytes(runtime) != null ? `Max ${Math.round(v2RuntimeMaxBytes(runtime) / (1024 * 1024))} MB` : "Validated on upload")}</small></div>
    </div>
    <div class="grid project-layout lower">
      <section class="panel">
        <div class="panel-title-row"><h3>Files</h3><span class="muted-text">${esc(artifacts.length)} stored</span></div>
        <label class="field" style="margin-bottom:10px;">CLI arguments (one per line)<textarea rows="2" placeholder="--port&#10;8000" data-v2-args-pkg="${esc(packageName)}">${esc(argsDraft)}</textarea></label>
        ${artifactRows.length ? table(["File", "Size", "Action"], artifactRows) : empty(`No ${noun} uploaded yet.`)}
      </section>
      <section class="panel">
        <div class="panel-title-row"><h3>Output</h3>${renderConsoleToolbar(consoleKey, `<button class="button secondary" type="button" data-v2-action="logs" data-v2-pkg="${esc(packageName)}" ${busy ? "disabled" : ""}>Refresh</button>`)}</div>
        <pre class="log project-log" data-console-box="${esc(consoleKey)}">${esc(logs ? logs : "No output yet.")}</pre>
      </section>
    </div>`;
}

function renderProject() {
  if (state.projectKind && state.projectKind.startsWith("v2:")) {
    return renderV2Project(state.projectKind.slice(3));
  }
  const projects = state.data.projects || {};
  const project = (projects.projects || []).find(item => item.kind === state.projectKind);
  if (!project) {
    return `<div class="detail-toolbar"><a class="back-link" href="#projects">Projects</a></div>${empty("Project not found.")}`;
  }
  const active = project.kind === projects.active;
  const runtime = (state.data.runtimes?.runtimes || []).find(item => item.id === project.kind) || {};
  const connector = (state.data.runtimes?.runtimes || []).find(item => item.id === "connector") || {};
  const network = state.data.network || {};
  const tunnelOnline = active && network.tunnelState === "running" && network.tunnelHostname;
  const consoleKey = `proj:${project.kind}`;
  const runtimeLogs = state.console.clearedKeys[consoleKey] ? [] : (state.data.logs?.lines || []).filter(line => line.source === project.kind);
  const controls = active
    ? `<button class="button" type="button" data-action="server/start" ${project.running || !project.runtimeReady ? "disabled" : ""}>Start</button><button class="button secondary" type="button" data-action="server/restart" ${project.runtimeReady ? "" : "disabled"}>Restart</button><button class="button danger" type="button" data-action="server/stop" ${project.running ? "" : "disabled"}>Stop</button>`
    : `<button class="button" type="button" data-activate-project="${esc(project.kind)}">Set active</button>`;
  const publishContent = renderPublishing(project, active, network, connector);
  const fileRows = (project.files || []).map(file => `<li><code>${esc(file)}</code></li>`).join("");
  const logRows = runtimeLogs.length
    ? runtimeLogs.map(line => `<span class="log-line"><span class="log-source">${esc(line.source)}</span><span>${esc(line.text)}</span></span>`).join("")
    : "No output yet.";
  const databaseSetup = renderDatabaseSetup(project);
  const nextAction = !project.runtimeReady
    ? `<a class="button button-link" href="#runtimes">Install runtime</a>`
    : !active
      ? `<button class="button" type="button" data-run-project="${esc(project.kind)}">Activate &amp; run</button>`
      : project.running
        ? `<button class="button secondary" type="button" data-action="server/restart">Restart</button><button class="button danger" type="button" data-action="server/stop">Stop</button>`
        : `<button class="button" type="button" data-action="server/start">Start server</button>`;
  return `
    <div class="detail-toolbar"><a class="back-link" href="#projects">Projects</a>${project.running ? badge("Running") : active ? badge("Ready", false) : badge("Inactive", false)}</div>
    <div class="section-head project-heading"><div><p class="eyebrow">${esc(project.kind)}</p><h2>${esc(project.name)}</h2></div><div class="action-row"><button class="button secondary" type="button" data-open-project-sqlite="${esc(project.kind)}">SQLite</button><button class="button secondary" type="button" data-project-rename="${esc(project.kind)}">Rename</button></div></div>
    <section class="project-commandbar"><div><span class="status-dot ${project.running ? "online" : ""}"></span><div><strong>${project.running ? "Running" : !project.runtimeReady ? "Runtime missing" : active ? "Stopped" : "Inactive"}</strong><small>${project.running ? `Uptime ${duration(project.uptimeSeconds)} · ${esc(project.localUrl || "127.0.0.1:8787")}` : !project.runtimeReady ? `Install ${project.kind} on the phone.` : active ? esc(project.localUrl || "Ready to start") : "Activating stops the current project."}</small></div></div><div class="action-row">${nextAction}${tunnelOnline ? `<a class="button button-link" href="https://${esc(network.tunnelHostname)}" target="_blank" rel="noopener">Open public URL</a>` : `<a class="button secondary button-link" href="#public-access">Public access</a>`}</div></section>
    <div class="project-stats">
      <div class="project-stat"><span>Server</span><strong>${project.running ? "Running" : "Stopped"}</strong><small>${project.running ? duration(project.uptimeSeconds) : "Local only"}</small></div>
      <div class="project-stat"><span>Runtime</span><strong>${esc(runtime.version || runtime.installState || "Unavailable")}</strong><small>${project.runtimeReady ? "Ready" : "Missing"}</small></div>
      <div class="project-stat"><span>Process RAM</span><strong>${project.memoryMb == null ? "--" : `${esc(project.memoryMb)} MB`}</strong><small>${project.running ? "Active process" : "Idle"}</small></div>
      <div class="project-stat"><span>Storage</span><strong>${bytes(project.storageBytes)}</strong><small>${esc(project.fileCount)} files</small></div>
    </div>
    <div class="grid project-layout">
      <section class="panel"><div class="panel-title-row"><h3>Local server</h3>${project.runtimeReady ? badge("Ready") : badge("Missing", false)}</div><div class="action-row project-actions">${controls}</div><dl class="facts project-facts"><dt>Local URL</dt><dd>${esc(project.localUrl || "--")}</dd><dt>Entry</dt><dd>${esc(project.entryPoint || "Built-in")}</dd><dt>Command</dt><dd>${esc(project.launchCommand || "Managed")}</dd><dt>Location</dt><dd>${esc(project.location)}</dd></dl></section>
      <section id="public-access" class="panel"><div class="panel-title-row"><h3>Public access</h3>${tunnelOnline ? badge("Running") : badge(network.tunnelState || "Stopped", false)}</div>${publishContent}<dl class="facts project-facts"><dt>Connector</dt><dd>${connector.installState === "installed" ? `v${esc(connector.version || "")}` : "Not installed"}</dd></dl></section>
    </div>
    ${databaseSetup}
    <div class="grid project-layout lower">
      <section class="panel"><div class="panel-title-row"><h3>Files</h3><span class="muted-text">${esc(project.fileCount)}</span></div>${fileRows ? `<ul class="file-list">${fileRows}</ul>` : empty("No files.")}</section>
      <section class="panel"><div class="panel-title-row"><h3>Output</h3>${renderConsoleToolbar(consoleKey, `<a class="button secondary button-link" href="#logs">All logs</a>`)}</div><pre class="log project-log" data-console-box="${esc(consoleKey)}">${logRows}</pre></section>
    </div>`;
}
function renderRuntimes() {
  const allRuntimes = state.data.runtimes?.runtimes || [];
  const coreRuntimes = allRuntimes.filter(r => r.protocol !== 2 && r.protocol !== 3 && r.installState !== "not_installed");
  const v3List = allRuntimes.filter(r => r.protocol === 3 && r.installState !== "not_installed");
  const v2List = installedV2Runtimes();
  const q = (state.runtimesUi.search || "").trim().toLowerCase();
  const filteredCore = coreRuntimes.filter(r => !q || `${r.displayName} ${r.id} ${r.version || ""}`.toLowerCase().includes(q));
  const filteredV3 = v3List.filter(r => !q || `${r.displayName} ${r.id} ${r.packageName || ""} ${r.version || ""} modular`.toLowerCase().includes(q));
  const filteredV2 = v2List.filter(r => !q || `${r.displayName} ${r.packageName || ""} ${r.version || ""}`.toLowerCase().includes(q));

  const coreRows = filteredCore.map(r => {
    const key = `core:${r.id}`;
    const isOpen = !!state.runtimesUi.expanded[key];
    const st = normalizeRuntimeState(r, r.installState === "installed" ? "Ready" : "Stopped");
    const meta = [r.version ? `v${r.version.replace(/^v/, "")}` : null, r.port ? `:${r.port}` : null, r.memoryMb != null ? `${r.memoryMb} MB` : null].filter(Boolean).join(" · ");
    const isValkey = r.id === "valkey";
    const isNginx = r.id === "nginx";
    const valkeyBusy = !!state.valkey.loading;
    const nginxBusy = !!state.nginx.loading;
    const primaryAction = isValkey
      ? (r.running
          ? `<button class="button danger" type="button" data-valkey-action="stop" ${valkeyBusy ? "disabled" : ""}>Stop</button>`
          : `<button class="button" type="button" data-valkey-action="start" ${valkeyBusy ? "disabled" : ""}>Start</button>`)
      : isNginx
        ? (r.running
            ? `<button class="button danger" type="button" data-nginx-action="stop" ${nginxBusy ? "disabled" : ""}>Stop</button>`
            : `<button class="button" type="button" data-nginx-action="start" ${nginxBusy ? "disabled" : ""}>Start</button>`)
        : "";
    let detailBodyExtra = "";
    if (isValkey) {
      detailBodyExtra = `<div class="action-row"><button class="button secondary" type="button" data-valkey-action="restart" ${valkeyBusy || !r.running ? "disabled" : ""}>Restart</button><button class="button secondary" type="button" data-open-valkey-db>Open in Database</button></div>`;
    } else if (isNginx) {
      const ng = state.nginx;
      const modeVal = ng.mode === "static" ? "static" : "proxy";
      const listenPortVal = ng.listenPort || String(r.port || 8080);
      const upstreamPortVal = ng.upstreamPort || "8787";
      const ngBanner = ng.error
        ? `<div class="notice error sqlite-inline-notice">${esc(ng.error)}</div>`
        : ng.message ? `<div class="notice sqlite-inline-notice">${esc(ng.message)}</div>` : "";
      const ngTestBanner = ng.testOutput != null
        ? `<div class="notice ${ng.testOk ? "" : "error"} sqlite-inline-notice"><div><strong>nginx -t:</strong> <code>${esc(ng.testOutput)}</code></div></div>`
        : "";
      const ngConfigEditor = ng.showConfig
        ? `<div style="margin-top:10px;">
            <label class="field">nginx.conf${ng.useCustomConfig ? " (custom)" : " (managed)"}<textarea class="sqlite-sql-input" rows="10" data-nginx-config ${nginxBusy ? "disabled" : ""}>${esc(ng.config ?? "")}</textarea></label>
            <div class="action-row" style="margin-top:8px;">
              <button class="button" type="button" data-nginx-save-config ${nginxBusy ? "disabled" : ""}>Validate &amp; Save</button>
              <button class="button secondary" type="button" data-nginx-reset-config ${nginxBusy ? "disabled" : ""}>Reset default</button>
            </div>
          </div>`
        : "";
      const ngLogs = ng.logs != null
        ? `<pre class="log project-log" style="margin-top:10px;">${esc(ng.logs || "No Nginx logs yet.")}</pre>`
        : "";
      detailBodyExtra = `
        <div class="sqlite-toolbar" style="margin-top:10px;">
          <label class="field">Mode<select data-nginx-mode ${nginxBusy ? "disabled" : ""}>
            <option value="proxy" ${modeVal === "proxy" ? "selected" : ""}>Reverse proxy</option>
            <option value="static" ${modeVal === "static" ? "selected" : ""}>Static site</option>
          </select></label>
          <label class="field">Listen port<input type="number" min="1024" max="65535" value="${esc(listenPortVal)}" data-nginx-listen-port ${nginxBusy ? "disabled" : ""}></label>
          ${modeVal === "proxy" ? `<label class="field">Upstream port<input type="number" min="1" max="65535" value="${esc(upstreamPortVal)}" data-nginx-upstream-port ${nginxBusy ? "disabled" : ""}></label>` : ""}
        </div>
        <div style="margin-top:8px;">
          <label class="console-follow" style="display:inline-flex;align-items:center;gap:8px;cursor:pointer;">
            <input type="checkbox" data-nginx-lan ${ng.lanAccess ? "checked" : ""} ${nginxBusy ? "disabled" : ""} style="width:16px;height:16px;margin:0;">
            <span>Allow LAN access (bind 0.0.0.0)</span>
          </label>
        </div>
        <div class="action-row" style="margin-top:10px;">
          <button class="button secondary" type="button" data-nginx-action="restart" ${nginxBusy || !r.running ? "disabled" : ""}>Restart</button>
          <button class="button secondary" type="button" data-nginx-save-settings ${nginxBusy ? "disabled" : ""}>Apply settings</button>
          <button class="button secondary" type="button" data-nginx-test ${nginxBusy ? "disabled" : ""}>Test (nginx -t)</button>
          <button class="button secondary" type="button" data-nginx-toggle-config ${nginxBusy ? "disabled" : ""}>${ng.showConfig ? "Hide nginx.conf" : "Edit nginx.conf"}</button>
          <button class="button secondary" type="button" data-nginx-logs ${nginxBusy ? "disabled" : ""}>Logs</button>
        </div>
        ${ngBanner}${ngTestBanner}${ngConfigEditor}${ngLogs}`;
    }
    return `<details class="runtime-row" data-runtime-key="${esc(key)}" ${isOpen ? "open" : ""}>
      <summary>
        <div class="runtime-row-main">
          <div class="runtime-row-title"><strong>${esc(r.displayName)}</strong><small>${esc(meta || r.installState)}</small></div>
        </div>
        <div class="runtime-row-controls">${badge(st.label, st.online)}${primaryAction}</div>
      </summary>
      <div class="runtime-row-body">
        <dl class="facts"><dt>Status</dt><dd>${esc(r.message || st.label)}</dd><dt>Install</dt><dd>${esc(r.installState)}</dd><dt>Port</dt><dd>${esc(r.port || "--")}</dd><dt>Process RAM</dt><dd>${r.memoryMb == null ? "--" : `${esc(r.memoryMb)} MB`}</dd></dl>
        ${detailBodyExtra}
      </div>
    </details>`;
  });
  const v3Rows = filteredV3.map(r => {
    const id = r.id;
    const key = `v3:${id}`;
    const detail = state.modular.listById[id] || null;
    const busy = state.modular.busyId === id || !!detail?.busy;
    const err = state.modular.errorById[id] || detail?.lastError || null;
    const msg = state.modular.messageById[id] || detail?.lastActionMessage || null;
    const logs = state.modular.logsById[id];
    const running = detail ? !!detail.running : !!r.running;
    const port = detail?.port ?? r.port;
    const memMb = detail?.memoryMb ?? r.memoryMb;
    const trustLabel = detail?.trustLabel || "Modular v3";
    const statusMessage = detail?.message || r.message || (running ? "Running" : "Stopped");
    const st = normalizeRuntimeState({ ...r, running, phase: detail?.state || r.phase }, "Ready");
    const isOpen = state.runtimesUi.expanded[key] != null ? !!state.runtimesUi.expanded[key] : (logs != null || !!err);
    const meta = [
      r.version ? `v${String(r.version).replace(/^v/, "")}` : null,
      "Modular v3",
      detail?.trustLabel || null,
      port ? `:${port}` : null,
      memMb != null ? `${memMb} MB` : null,
    ].filter(Boolean).join(" · ");
    const primaryAction = running
      ? `<button class="button danger" type="button" data-v3-action="stop" data-v3-id="${esc(id)}" ${busy ? "disabled" : ""}>Stop</button>`
      : `<button class="button" type="button" data-v3-action="start" data-v3-id="${esc(id)}" ${busy ? "disabled" : ""}>Start</button>`;

    const spec = Array.isArray(detail?.settingsSpec) ? detail.settingsSpec : [];
    const savedVals = detail?.settingsValues || {};
    const draftVals = state.modular.draftsById[id] || {};
    let settingsHtml = "";
    if (spec.length) {
      const fields = spec.map(s => {
        const val = draftVals[s.key] != null ? String(draftVals[s.key]) : (savedVals[s.key] != null ? String(savedVals[s.key]) : (s.default != null ? String(s.default) : ""));
        if (s.type === "choice" && Array.isArray(s.options) && s.options.length) {
          const opts = s.options.map(opt => `<option value="${esc(opt)}" ${val === opt ? "selected" : ""}>${esc(opt)}</option>`).join("");
          return `<label class="field">${esc(s.label)}<select data-v3-setting-id="${esc(id)}" data-v3-setting-key="${esc(s.key)}" ${busy ? "disabled" : ""}>${opts}</select></label>`;
        }
        if (s.type === "bool") {
          const checked = val === "true" || val === "1";
          return `<label class="console-follow" style="display:inline-flex;align-items:center;gap:8px;cursor:pointer;margin-top:6px;">
            <input type="checkbox" data-v3-setting-id="${esc(id)}" data-v3-setting-key="${esc(s.key)}" data-v3-setting-type="bool" ${checked ? "checked" : ""} ${busy ? "disabled" : ""} style="width:16px;height:16px;margin:0;">
            <span>${esc(s.label)}</span>
          </label>`;
        }
        if (s.type === "env") {
          return `<label class="field">${esc(s.label)}<textarea class="sqlite-sql-input" rows="3" data-v3-setting-id="${esc(id)}" data-v3-setting-key="${esc(s.key)}" ${busy ? "disabled" : ""}>${esc(val)}</textarea></label>`;
        }
        const inputType = s.type === "int" ? "number" : (s.type === "secret" ? "password" : "text");
        const bounds = `${s.min != null ? ` min="${esc(s.min)}"` : ""}${s.max != null ? ` max="${esc(s.max)}"` : ""}`;
        return `<label class="field">${esc(s.label)}<input type="${inputType}"${bounds} value="${esc(val)}" data-v3-setting-id="${esc(id)}" data-v3-setting-key="${esc(s.key)}" ${busy ? "disabled" : ""}></label>`;
      }).join("");
      settingsHtml = `<div class="sqlite-toolbar" style="margin-top:10px;">${fields}</div>`;
    }

    const customActions = Array.isArray(detail?.actions) ? detail.actions : [];
    const customActionButtons = customActions.map(a =>
      `<button class="button secondary" type="button" data-v3-invoke-id="${esc(id)}" data-v3-invoke-action="${esc(a.id)}" ${busy ? "disabled" : ""}>${esc(a.label)}</button>`
    ).join("");
    const saveButton = spec.length
      ? `<button class="button secondary" type="button" data-v3-save-settings="${esc(id)}" ${busy ? "disabled" : ""}>Save settings</button>`
      : "";
    const banner = err
      ? `<div class="notice error sqlite-inline-notice">${esc(err)}</div>`
      : msg ? `<div class="notice sqlite-inline-notice">${esc(msg)}</div>` : "";
    const logBlock = logs != null
      ? `<pre class="log project-log" style="margin-top:10px;">${esc(logs || "No logs yet.")}</pre>`
      : "";

    return `<details class="runtime-row" data-runtime-key="${esc(key)}" ${isOpen ? "open" : ""}>
      <summary>
        <div class="runtime-row-main">
          <div class="runtime-row-title"><strong>${esc(r.displayName)}</strong><small>${esc(meta)}</small></div>
        </div>
        <div class="runtime-row-controls">${badge(st.label, st.online)}${primaryAction}</div>
      </summary>
      <div class="runtime-row-body">
        <dl class="facts">
          <dt>Package</dt><dd><code>${esc(r.packageName || id)}</code></dd>
          <dt>Trust</dt><dd>${esc(trustLabel)}</dd>
          <dt>Status</dt><dd>${esc(statusMessage)}</dd>
          <dt>Port</dt><dd>${esc(port || "--")}</dd>
          <dt>Process RAM</dt><dd>${memMb == null ? "--" : `${esc(memMb)} MB`}</dd>
        </dl>
        ${settingsHtml}
        <div class="action-row" style="margin-top:10px;">
          <button class="button secondary" type="button" data-v3-action="restart" data-v3-id="${esc(id)}" ${busy || !running ? "disabled" : ""}>Restart</button>
          ${saveButton}
          ${customActionButtons}
          <button class="button secondary" type="button" data-v3-logs="${esc(id)}" ${busy ? "disabled" : ""}>Logs</button>
        </div>
        ${banner}${logBlock}
      </div>
    </details>`;
  });
  const v2Rows = filteredV2.map(r => {
    const pkg = r.packageName || "";
    const key = `v2:${pkg}`;
    const isQa = pkg.endsWith(".qa");
    const caps = r.capabilities || [];
    const isPg = caps.includes("database.postgresql");
    const isRunnable = caps.includes("python.script.execution") || caps.includes("java.jar.execution");
    const busy = state.v2.busyPkg === pkg;
    const logs = state.v2.logsByPkg[pkg];
    const err = state.v2.errorByPkg[pkg];
    const msg = state.v2.messageByPkg[pkg];
    const st = normalizeRuntimeState(r, "Ready");
    const isOpen = state.runtimesUi.expanded[key] != null ? !!state.runtimesUi.expanded[key] : (logs != null || !!err);
    const primaryAction = isPg
      ? (r.running
          ? `<button class="button danger" type="button" data-v2-action="stop" data-v2-pkg="${esc(pkg)}" ${busy ? "disabled" : ""}>Stop</button>`
          : `<button class="button" type="button" data-v2-action="start" data-v2-pkg="${esc(pkg)}" ${busy ? "disabled" : ""}>Start</button>`)
      : isRunnable
        ? `<a class="button secondary button-link" href="#project/${encodeURIComponent(`v2:${pkg}`)}">Open</a>`
        : `<button class="button secondary" type="button" data-v2-action="status" data-v2-pkg="${esc(pkg)}" ${busy ? "disabled" : ""}>Check</button>`;
    const detailActions = isPg
      ? `<button class="button secondary" type="button" data-v2-action="restart" data-v2-pkg="${esc(pkg)}" ${busy || !r.running ? "disabled" : ""}>Restart</button>
         <button class="button secondary" type="button" data-v2-action="logs" data-v2-pkg="${esc(pkg)}" ${busy ? "disabled" : ""}>Logs</button>
         <button class="button secondary" type="button" data-open-postgres-db>Open in Database</button>`
      : isRunnable
        ? `<button class="button" type="button" data-v2-action="runLast" data-v2-pkg="${esc(pkg)}" ${busy || r.running ? "disabled" : ""}>Run last</button>
           <button class="button danger" type="button" data-v2-action="stop" data-v2-pkg="${esc(pkg)}" ${busy || !r.running ? "disabled" : ""}>Stop</button>
           <button class="button secondary" type="button" data-v2-action="logs" data-v2-pkg="${esc(pkg)}" ${busy ? "disabled" : ""}>Logs</button>`
        : "";
    const banner = err
      ? `<div class="notice error sqlite-inline-notice">${esc(err)}</div>`
      : msg ? `<div class="notice sqlite-inline-notice">${esc(msg)}</div>` : "";
    const logBlock = logs != null ? `<pre class="log project-log">${esc(logs)}</pre>` : "";
    const meta = [`v${String(r.version || "2").replace(/^v/, "")}`, isQa ? "QA" : null, r.port ? `127.0.0.1:${r.port}` : null].filter(Boolean).join(" · ");
    return `<details class="runtime-row" data-runtime-key="${esc(key)}" ${isOpen ? "open" : ""}>
      <summary>
        <div class="runtime-row-main">
          <div class="runtime-row-title"><strong>${esc(isQa ? `${r.displayName} (QA)` : r.displayName)}</strong><small>${esc(meta)}</small></div>
        </div>
        <div class="runtime-row-controls">${badge(st.label, st.online)}${primaryAction}</div>
      </summary>
      <div class="runtime-row-body">
        <dl class="facts"><dt>Package</dt><dd><code>${esc(pkg)}</code></dd><dt>Status</dt><dd>${esc(r.message || st.label)}</dd></dl>
        ${detailActions ? `<div class="action-row">${detailActions}</div>` : ""}
        ${banner}${logBlock}
      </div>
    </details>`;
  });
  const totalInstalled = coreRuntimes.length + v3List.length + v2List.length;
  const allRows = [...coreRows, ...v3Rows, ...v2Rows].join("");
  const searchBar = totalInstalled
    ? `<div class="filter-bar"><input class="filter-search" type="search" placeholder="Search runtimes…" value="${esc(state.runtimesUi.search)}" data-runtimes-search></div>`
    : "";
  return `<div class="section-head"><div><h2>Runtimes</h2><p>${totalInstalled} installed</p></div></div>${searchBar}${allRows ? `<div class="runtime-list">${allRows}</div>` : empty(q ? `No runtimes match "${q}".` : "No optional runtimes installed.")}`;
}
function renderProcesses() {
  const data = state.data.processes || {};
  const list = [...(data.processes || [])];
  const { sortKey, sortDir } = state.processesUi;
  const dir = sortDir === "desc" ? -1 : 1;
  list.sort((a, b) => {
    if (sortKey === "memory") return ((a.rssKb ?? -1) - (b.rssKb ?? -1)) * dir;
    if (sortKey === "uptime") return ((a.uptimeSeconds ?? -1) - (b.uptimeSeconds ?? -1)) * dir;
    return (Number(a.pid || 0) - Number(b.pid || 0)) * dir;
  });
  const sortLabel = (key, label) => {
    const active = sortKey === key;
    const arrow = active ? (sortDir === "desc" ? " ↓" : " ↑") : "";
    return `<button class="sort-th ${active ? "active" : ""}" type="button" data-process-sort="${key}">${esc(label)}${arrow}</button>`;
  };
  const rows = list.map(p => `<tr><td>${esc(p.pid)}</td><td><strong>${esc(p.name)}</strong><small>${esc(p.role)}</small></td><td>${esc(p.state)}</td><td>${p.rssKb == null ? "--" : bytes(p.rssKb * 1024)}</td><td>${duration(p.uptimeSeconds)}</td><td>${esc(p.command)}</td></tr>`);
  const tableHtml = rows.length
    ? `<div class="table-wrap"><table><thead><tr><th>${sortLabel("pid", "PID")}</th><th>Process</th><th>State</th><th>${sortLabel("memory", "Memory")}</th><th>${sortLabel("uptime", "Uptime")}</th><th>Command</th></tr></thead><tbody>${rows.join("")}</tbody></table></div>`
    : empty("No Linkora-owned processes are running.");
  return `<div class="section-head"><div><h2>Processes</h2><p>Linkora-owned processes on this phone</p></div>${badge(`${list.length} active`, list.length > 0)}</div>${tableHtml}`;
}
function renderStorage() {
  const s = state.data.storage || {};
  const usedBytes = Math.max(0, (s.volumeTotalBytes || 0) - (s.volumeAvailableBytes || 0));
  return `<div class="section-head"><div><h2>Storage</h2><p>Device volume capacity and Linkora-owned data</p></div></div>
    <div class="grid overview-layout">
      <section class="panel">
        <div class="panel-title-row"><h3>Device storage</h3><span>${percent(usedBytes, s.volumeTotalBytes)}% used</span></div>
        <div class="bar" style="margin-bottom:14px;"><span style="width:${percent(usedBytes, s.volumeTotalBytes)}%"></span></div>
        <dl class="facts">
          <dt>Total</dt><dd>${bytes(s.volumeTotalBytes)}</dd>
          <dt>Used</dt><dd>${bytes(usedBytes)}</dd>
          <dt>Available</dt><dd>${bytes(s.volumeAvailableBytes)}</dd>
        </dl>
      </section>
      <section class="panel">
        <div class="panel-title-row"><h3>Linkora data</h3></div>
        <dl class="facts">
          <dt>App private data</dt><dd>${bytes(s.appPrivateBytes)}</dd>
          <dt>Node projects</dt><dd>${bytes(s.nodeProjectsBytes)}</dd>
          <dt>PHP projects</dt><dd>${bytes(s.phpProjectsBytes)}</dd>
          <dt>MariaDB data</dt><dd>${bytes(s.mariaDbDataBytes)}</dd>
          <dt>Runtime downloads</dt><dd>${bytes(s.runtimeDownloadsBytes)}</dd>
          <dt>Cache</dt><dd>${bytes(s.cacheBytes)}</dd>
        </dl>
      </section>
    </div>`;
}
function databaseProviderAvailability() {
  const database = state.data.database || {};
  const runtimes = state.data.runtimes?.runtimes || [];
  const sqliteRuntime = runtimes.find(r => r.id === "sqlite");
  const mariaRuntime = runtimes.find(r => r.id === "database" || r.id === "mariadb");
  const valkeyRuntime = runtimes.find(r => r.id === "valkey");
  const postgresRuntime = installedPostgresRuntime();
  const sqlitePack = state.sqlite.pack || (sqliteRuntime ? {
    state: sqliteRuntime.installState === "installed" ? "ready" : (sqliteRuntime.installState === "not_installed" ? "missing" : sqliteRuntime.installState),
    ready: sqliteRuntime.installState === "installed",
    version: sqliteRuntime.version || "",
    message: sqliteRuntime.message || "",
  } : null);
  const mariaState = database.installState || mariaRuntime?.installState || "not_installed";
  const mariaReady = mariaState === "installed";
  const sqliteReady = sqlitePack?.ready === true;
  const valkeyState = valkeyRuntime?.installState || "not_installed";
  const valkeyReady = valkeyState === "installed";
  const postgresReady = !!postgresRuntime;
  return {
    mariadb: {
      ready: mariaReady,
      state: mariaState,
      message: database.message || mariaRuntime?.message || "",
      version: database.version || mariaRuntime?.version || "",
    },
    sqlite: {
      ready: sqliteReady,
      state: sqlitePack?.state || "missing",
      message: sqlitePack?.message || "",
      version: sqlitePack?.version || "",
      pack: sqlitePack,
    },
    valkey: {
      ready: valkeyReady,
      state: valkeyState,
      runtime: valkeyRuntime,
      version: valkeyRuntime?.version || "",
      message: valkeyRuntime?.message || "",
    },
    postgresql: {
      ready: postgresReady,
      state: postgresReady ? "installed" : "not_installed",
      runtime: postgresRuntime,
      version: postgresRuntime?.version || "",
      message: postgresRuntime?.message || "",
    },
  };
}
function renderDatabaseEngineSwitcher(availability) {
  const buttons = [];
  if (availability.sqlite.ready) {
    buttons.push(`<button class="button ${state.databaseEngine === "sqlite" ? "" : "secondary"}" type="button" data-database-engine="sqlite">SQLite (project files)</button>`);
  }
  if (availability.mariadb.ready) {
    buttons.push(`<button class="button ${state.databaseEngine === "mariadb" ? "" : "secondary"}" type="button" data-database-engine="mariadb">MariaDB (SQL server)</button>`);
  }
  if (availability.valkey.ready) {
    buttons.push(`<button class="button ${state.databaseEngine === "valkey" ? "" : "secondary"}" type="button" data-database-engine="valkey">Valkey (key-value)</button>`);
  }
  if (availability.postgresql.ready) {
    buttons.push(`<button class="button ${state.databaseEngine === "postgresql" ? "" : "secondary"}" type="button" data-database-engine="postgresql">PostgreSQL (SQL server)</button>`);
  }
  if (buttons.length <= 1) return "";
  return `<div class="action-row sqlite-engine-switch">${buttons.join("")}</div>`;
}
function renderDatabaseEmptyState(availability) {
  const diagnostics = [];
  if (availability.sqlite.state === "invalid" || availability.sqlite.state === "incompatible") {
    diagnostics.push(`<div class="notice error sqlite-inline-notice"><strong>SQLite (${esc(availability.sqlite.state)}):</strong> ${esc(availability.sqlite.message || "Verification failed on the phone.")}</div>`);
  }
  if (availability.mariadb.state === "invalid" || availability.mariadb.state === "incompatible") {
    diagnostics.push(`<div class="notice error sqlite-inline-notice"><strong>MariaDB (${esc(availability.mariadb.state)}):</strong> ${esc(availability.mariadb.message || "Verification failed on the phone.")}</div>`);
  }
  return `<div class="section-head"><div><h2>Databases</h2><p>Optional project database files and local database servers on this Android phone.</p></div>${badge("No provider installed", false)}</div>
    ${diagnostics.join("")}
    <section class="panel">
      <h3>No verified database provider is installed</h3>
      <p class="status-copy">Database modules are optional. Linkora never installs modules automatically or starts a database server until you install and explicitly start one on the phone.</p>
      <div class="panel-footer"><a class="button secondary button-link" href="#runtimes">View runtime status</a></div>
    </section>
    <div class="database-browser-space"></div>
    <section class="panel">
      <h3>Database models in Linkora</h3>
      <dl class="facts">
        <dt>SQLite</dt><dd>Project-scoped <code>.db</code> / <code>.sqlite</code> files inside each project folder. No server process or open port is required.</dd>
        <dt>MariaDB &amp; PostgreSQL</dt><dd>Local relational SQL servers with manual start/stop lifecycle, authentication, databases, tables, and SQL. Controls appear only after a verified runtime module is installed.</dd>
        <dt>Valkey</dt><dd>In-memory key-value server with keys, values, expiry (TTL), and memory controls rather than SQL tables. Shown only once a verified runtime module passes validation.</dd>
        <dt>App client libraries</dt><dd>PHP and Node.js database libraries (such as PDO, sqlite3, pg, or Redis/Valkey clients) are separate from standalone database modules.</dd>
      </dl>
      <p class="status-copy">Open <strong>Marketplace</strong> or <strong>Runtimes</strong> in the Linkora app on your phone to install a compatible database module.</p>
    </section>`;
}
function renderSqliteDatabase(availability) {
  const sq = state.sqlite;
  const pack = availability.sqlite.pack;
  const packReady = availability.sqlite.ready;
  const packBadge = packReady
    ? badge(sq.allowWrite ? "Writes enabled" : "Read only", !sq.allowWrite)
    : badge(pack?.state === "invalid" ? "Verification failed" : pack?.state === "incompatible" ? "Unsupported" : "Not installed", false);
  const projects = state.data.projects?.projects || [
    { kind: "static", name: "Static project" },
    { kind: "node", name: "Node.js project" },
    { kind: "php", name: "PHP project" },
  ];
  const currentKind = selectedSqliteKind();
  const projectOptions = projects.map(p => `<option value="${esc(p.kind)}" ${p.kind === currentKind ? "selected" : ""}>${esc(p.name)} (${esc(p.kind)})</option>`).join("");
  const databases = sq.databases || [];
  const dbButtons = databases.map(db => `<button class="database-table-item ${db.path === sq.selectedDatabase ? "active" : ""}" type="button" data-sqlite-db="${esc(db.path)}"><span>${esc(db.path)}</span><small>${esc(bytes(db.sizeBytes))}</small></button>`).join("");
  const tables = sq.tables?.tables || [];
  const tableItems = tables.map(item => `<button class="database-table-item ${sq.selectedTable === item.name ? "active" : ""}" type="button" data-sqlite-table="${esc(item.name)}"><span>${esc(item.name)}</span><small>${esc(item.type)}</small></button>`).join("");
  const backups = sq.backups || [];
  const backupRows = backups.slice(0, 8).map(item => `<tr><td><code>${esc(item.name)}</code></td><td>${esc(bytes(item.sizeBytes))}</td><td><button class="button secondary" type="button" data-sqlite-restore-backup="${esc(item.name)}" ${sq.loading || !sq.selectedDatabase ? "disabled" : ""}>Restore</button></td></tr>`);
  const backupsPanel = backups.length && sq.selectedDatabase
    ? `<div class="database-browser-space"></div><section class="panel"><div class="panel-title-row"><div><h3>Verified SQLite backups</h3><p class="status-copy">Created via SQLite online backup before overwrite or replace. Restores apply to <code>${esc(sq.selectedDatabase)}</code>.</p></div></div>${table(["Backup", "Size", "Action"], backupRows)}</section>`
    : "";
  const preview = sq.tablePreview
    ? `<div class="database-preview-head"><div><p class="eyebrow">Table preview</p><h3>${esc(sq.tablePreview.table)}</h3><p>${esc((sq.tablePreview.rows || []).length)} row${(sq.tablePreview.rows || []).length === 1 ? "" : "s"}${sq.tablePreview.truncated ? " shown, result truncated" : ""} (${esc(sq.tablePreview.durationMs)} ms)</p></div><button class="button secondary" type="button" data-sqlite-table="${esc(sq.tablePreview.table)}">Refresh table</button></div>
      <div class="database-result">${table((sq.tablePreview.columns || []).map(col => col.type ? `${col.name} (${col.type})` : col.name), (sq.tablePreview.rows || []).map(row => `<tr>${row.map(value => `<td class="${value == null ? "database-null" : ""}">${value == null ? "NULL" : esc(value)}</td>`).join("")}</tr>`))}</div>`
    : empty(tables.length ? "Choose a table to preview its rows." : "No tables in this database yet.");
  const queryRows = sq.queryResult
    ? (sq.queryResult.rows || []).map(row => `<tr>${row.map(value => `<td class="${value == null ? "database-null" : ""}">${value == null ? "NULL" : esc(value)}</td>`).join("")}</tr>`)
    : [];
  const queryOutput = sq.queryResult
    ? ((sq.queryResult.columns || []).length
      ? `<p class="status-copy">${esc(sq.queryResult.message || "")}${sq.queryResult.truncated ? " (truncated)" : ""}</p><div class="database-result">${table(sq.queryResult.columns, queryRows)}</div>`
      : `<p class="status-copy">${esc(sq.queryResult.message || "Query completed.")}</p>`)
    : "";
  const statusBanner = sq.error
    ? `<div class="notice error sqlite-inline-notice">${esc(sq.error)}</div>`
    : sq.message
      ? `<div class="notice sqlite-inline-notice">${esc(sq.message)}</div>`
      : "";
  const body = !packReady
    ? `<section class="panel"><h3>${esc(pack?.state === "invalid" ? "SQLite failed verification" : pack?.state === "incompatible" ? "SQLite is unsupported on this device" : "SQLite is not installed")}</h3><p class="status-copy">${esc(pack?.message || "Install the verified SQLite pack on the phone before browsing project databases.")}</p><div class="panel-footer"><button class="button secondary" type="button" data-sqlite-refresh>Recheck</button><a class="button secondary button-link" href="#runtimes">View runtimes</a></div></section>`
    : `<section class="panel sqlite-controls">
        <div class="sqlite-toolbar">
          <label class="field">Project<select data-sqlite-project>${projectOptions}</select></label>
          <div class="sqlite-create-row">
            <label class="field">New project database<input type="text" placeholder="app.db" value="${esc(sq.newDbName || "")}" data-sqlite-new-name ${sq.loading ? "disabled" : ""}></label>
            <button class="button secondary" type="button" data-sqlite-create ${sq.loading ? "disabled" : ""}>Create</button>
            <button class="button secondary" type="button" data-sqlite-refresh ${sq.loading ? "disabled" : ""}>Refresh</button>
            ${sq.loading ? `<button class="button danger" type="button" data-sqlite-cancel>Cancel</button>` : ""}
          </div>
        </div>
        <div class="sqlite-db-list">${sq.loading && sq.databases == null ? '<div class="loading compact">Reading project databases...</div>' : (dbButtons || empty("No SQLite databases in this project yet. Create one above or import a .db/.sqlite file."))}</div>
        <div class="database-import-inline database-page-import" data-sqlite-import-area><div><strong>Import .sql or .db file</strong><small>${sq.selectedDatabase ? `Import a .sql dump (max 16 MB) into ${esc(sq.selectedDatabase)} or a verified .db/.sqlite/.sqlite3 file (max 32 MB). Overwrites save a verified backup first.` : "Import a verified .db, .sqlite, or .sqlite3 database file (max 32 MB) into this project."}</small></div>${sq.selectedDatabase ? `<label class="database-replace"><input type="checkbox" data-sqlite-import-replace> Replace tables (.sql only; saves verified backup)</label>` : ""}<label class="button secondary file-button">Choose file<input type="file" accept=".sql,.db,.sqlite,.sqlite3,text/sql,application/sql,application/octet-stream" data-sqlite-import></label><span class="database-import-status" data-sqlite-import-status>Overwriting an existing database requires confirmation and creates a verified backup.</span></div>
      </section>
      ${statusBanner}
      ${sq.selectedDatabase ? `<div class="database-browser-space"></div>
      <div class="database-browser-grid">
        <section class="panel database-table-panel">
          <div class="panel-title-row"><div><h3>${esc(sq.selectedDatabase)}</h3><p class="status-copy">${tables.length} table${tables.length === 1 ? "" : "s"}${sq.tables?.limited ? ", first 200 shown" : ""}</p></div></div>
          <label class="field database-search">Find a table<input type="search" placeholder="Search table names" data-sqlite-search></label>
          <div class="database-table-list">${sq.loading && !sq.tables ? '<div class="loading compact">Reading tables...</div>' : (tableItems || empty("No tables found."))}</div>
        </section>
        <section class="panel database-preview-panel">
          ${sq.loading && sq.selectedTable && !sq.tablePreview ? '<div class="loading compact">Reading table...</div>' : preview}
          <div class="sqlite-query-panel">
            <div class="panel-title-row">
              <div><h3>SQLite query</h3><p class="status-copy">${sq.allowWrite ? "Writes enabled for this project database." : "Read-only by default. Enable writes explicitly before modifying data."}</p></div>
              <button class="button ${sq.allowWrite ? "danger" : "secondary"}" type="button" data-sqlite-toggle-write ${sq.loading ? "disabled" : ""}>${sq.allowWrite ? "Switch read-only" : "Enable writes"}</button>
            </div>
            <label class="field">SQL<textarea class="sqlite-sql-input" rows="5" data-sqlite-sql ${sq.loading ? "disabled" : ""}>${esc(sq.sql || "")}</textarea></label>
            <div class="action-row">
              <button class="button" type="button" data-sqlite-run ${sq.loading ? "disabled" : ""}>${sq.allowWrite ? "Run SQL (writes enabled)" : "Run read-only query"}</button>
              ${sq.loading ? `<button class="button secondary" type="button" data-sqlite-cancel>Cancel</button>` : ""}
            </div>
            ${queryOutput}
          </div>
        </section>
      </div>` : ""}
      ${backupsPanel}`;
  return `<div class="section-head"><div><h2>Database browser</h2><p>Project-scoped SQLite database files on this Android phone (no background server required).</p></div>${packBadge}</div>
    ${renderDatabaseEngineSwitcher(availability)}
    <div class="database-browser-space"></div>${body}`;
}
function renderPostgresqlDatabase(availability) {
  const runtime = availability.postgresql.runtime;
  const pg = state.postgres;
  const running = !!runtime?.running;
  const tables = pg.tables || [];
  const tableItems = tables.map(item => {
    const key = `${item.schema}.${item.name}`;
    const active = pg.selectedTable === key;
    return `<button class="database-table-item ${active ? "active" : ""}" type="button" data-pg-table-schema="${esc(item.schema)}" data-pg-table-name="${esc(item.name)}"><span>${esc(key)}</span><small>${esc(item.type || "TABLE")}</small></button>`;
  }).join("");
  const preview = pg.tablePreview
    ? `<div class="database-preview-head"><div><p class="eyebrow">Table preview</p><h3>${esc(pg.tablePreview.schema)}.${esc(pg.tablePreview.table)}</h3><p>${esc((pg.tablePreview.rows || []).length)} row${(pg.tablePreview.rows || []).length === 1 ? "" : "s"}${pg.tablePreview.truncated ? " shown, first 100" : ""}</p></div><button class="button secondary" type="button" data-pg-table-schema="${esc(pg.tablePreview.schema)}" data-pg-table-name="${esc(pg.tablePreview.table)}">Refresh table</button></div>
      <div class="database-result">${table(pg.tablePreview.columns || [], (pg.tablePreview.rows || []).map(row => `<tr>${row.map(value => `<td class="${value == null ? "database-null" : ""}">${value == null ? "NULL" : esc(value)}</td>`).join("")}</tr>`))}</div>`
    : empty(tables.length ? "Choose a table to preview up to 100 rows." : "No user tables in PostgreSQL yet. Run a CREATE TABLE query below or refresh.");
  const statusBanner = pg.error
    ? `<div class="notice error sqlite-inline-notice">${esc(pg.error)}</div>`
    : pg.message
      ? `<div class="notice sqlite-inline-notice">${esc(pg.message)}</div>`
      : "";
  const browser = !running
    ? `<section class="panel">${empty("PostgreSQL is stopped. Start it explicitly to browse tables and run SQL from Server Management.")}<div class="panel-footer"><button class="button" type="button" data-pg-action="start" ${pg.loading ? "disabled" : ""}>Start PostgreSQL</button><button class="button secondary" type="button" data-pg-logs ${pg.loading ? "disabled" : ""}>View logs</button></div></section>`
    : `<div class="database-browser-grid">
        <section class="panel database-table-panel">
          <div class="panel-title-row"><div><h3>Tables</h3><p class="status-copy">${tables.length} table${tables.length === 1 ? "" : "s"}</p></div><button class="button secondary" type="button" data-pg-refresh ${pg.loading ? "disabled" : ""}>Refresh</button></div>
          <div class="database-table-list">${pg.loading && pg.tables == null ? '<div class="loading compact">Reading PostgreSQL tables...</div>' : (tableItems || empty("No tables found."))}</div>
        </section>
        <section class="panel database-preview-panel">
          ${preview}
          <div class="sqlite-query-panel">
            <div class="panel-title-row">
              <div><h3>PostgreSQL SQL console</h3><p class="status-copy">Executes via SCRAM-authenticated loopback <code>psql</code>.</p></div>
              <div class="action-row">
                <button class="button secondary" type="button" data-pg-preset="SELECT version();" ${pg.loading ? "disabled" : ""}>Version</button>
                <button class="button secondary" type="button" data-pg-preset="SELECT datname FROM pg_database WHERE NOT datistemplate ORDER BY 1;" ${pg.loading ? "disabled" : ""}>Databases</button>
              </div>
            </div>
            <label class="field">SQL<textarea class="sqlite-sql-input" rows="4" data-pg-sql ${pg.loading ? "disabled" : ""}>${esc(pg.sql || "")}</textarea></label>
            <div class="action-row">
              <button class="button" type="button" data-pg-run ${pg.loading ? "disabled" : ""}>Run SQL</button>
              <button class="button secondary" type="button" data-pg-logs ${pg.loading ? "disabled" : ""}>Server logs</button>
            </div>
            ${pg.queryOutput != null ? `<pre class="log project-log">${esc(pg.queryOutput)}</pre>` : ""}
          </div>
        </section>
      </div>`;
  const logsPanel = pg.logs != null
    ? `<div class="database-browser-space"></div><section class="panel"><div class="panel-title-row"><h3>PostgreSQL server logs</h3><button class="button secondary" type="button" data-pg-logs ${pg.loading ? "disabled" : ""}>Refresh logs</button></div><pre class="log project-log">${esc(pg.logs)}</pre></section>`
    : "";
  return `<div class="section-head"><div><h2>Database browser</h2><p>Independent PostgreSQL v2 runtime on this Android phone (loopback SCRAM-SHA-256).</p></div>${running ? badge("Running") : badge("Stopped", false)}</div>
    ${renderDatabaseEngineSwitcher(availability)}
    <div class="database-browser-space"></div>
    <section class="panel database-summary">
      <dl class="facts">
        <dt>Engine</dt><dd>PostgreSQL (v2 module)</dd>
        <dt>Version</dt><dd>${esc(runtime?.version || "--")}</dd>
        <dt>Package</dt><dd><code>${esc(runtime?.packageName || "--")}</code></dd>
        <dt>Binding</dt><dd>${running ? `127.0.0.1:${esc(runtime?.port || 5432)}` : "Not listening"}</dd>
        <dt>Access</dt><dd>Loopback only · SCRAM-SHA-256 · Private storage</dd>
      </dl>
      <div class="action-row">
        <button class="button" type="button" data-pg-action="start" ${running || pg.loading ? "disabled" : ""}>Start</button>
        <button class="button secondary" type="button" data-pg-action="restart" ${!running || pg.loading ? "disabled" : ""}>Restart</button>
        <button class="button danger" type="button" data-pg-action="stop" ${!running || pg.loading ? "disabled" : ""}>Stop</button>
      </div>
    </section>
    ${statusBanner}
    <div class="database-browser-space"></div>
    ${browser}
    ${logsPanel}`;
}
function renderValkeyDatabase(availability) {
  const vk = state.valkey;
  const rt = availability.valkey.runtime || {};
  const running = !!rt.running;
  const endpoint = rt.port ? `127.0.0.1:${rt.port}` : "127.0.0.1:6379";
  const banner = vk.error
    ? `<div class="notice error sqlite-inline-notice">${esc(vk.error)}</div>`
    : vk.message
      ? `<div class="notice sqlite-inline-notice">${esc(vk.message)}</div>`
      : "";
  const allKeys = vk.keys || [];
  const q = (vk.search || "").trim().toLowerCase();
  const filteredKeys = allKeys.filter(item => !q || String(item.key || "").toLowerCase().includes(q));
  const keyItems = filteredKeys.map(item => {
    const active = vk.selectedKey?.key === item.key;
    const ttl = item.ttlSeconds != null && item.ttlSeconds >= 0 ? `${item.ttlSeconds}s` : "No TTL";
    return `<button class="database-table-item ${active ? "active" : ""}" type="button" data-valkey-select-key="${esc(item.key)}"><span>${esc(item.key)}</span><small>${esc(String(item.type || "string").toUpperCase())} · ${esc(ttl)}</small></button>`;
  }).join("");
  const selected = vk.selectedKey;
  const preview = selected
    ? `<div class="database-preview-head"><div><p class="eyebrow">${esc(String(selected.type || "string").toUpperCase())}</p><h3>${esc(selected.key)}</h3><p>${selected.ttlSeconds != null && selected.ttlSeconds >= 0 ? `Expires in ${esc(selected.ttlSeconds)}s` : "Persistent (no TTL)"}</p></div><div class="action-row"><button class="button secondary" type="button" data-copy-text="${esc(selected.value || "")}">Copy</button><button class="button danger" type="button" data-valkey-delete="${esc(selected.key)}" ${vk.loading ? "disabled" : ""}>Delete</button></div></div><pre class="log project-log">${esc(selected.value || "(empty)")}</pre>`
    : empty(allKeys.length ? "Select a key to inspect its value." : "No keys stored yet. Add a key or run SET below.");
  const presets = ["PING", "DBSIZE", "INFO memory", "SET hello world", "GET hello"]
    .map(cmd => `<button class="button secondary" type="button" data-valkey-preset="${esc(cmd)}" ${vk.loading ? "disabled" : ""}>${esc(cmd)}</button>`)
    .join("");
  const workspace = !running
    ? `<section class="panel">${empty("Valkey is stopped. Start it to browse keys and run commands on this phone.")}<div class="panel-footer"><button class="button" type="button" data-valkey-action="start" ${vk.loading ? "disabled" : ""}>Start Valkey</button><button class="button secondary" type="button" data-valkey-logs ${vk.loading ? "disabled" : ""}>View logs</button></div></section>`
    : `<div class="database-browser-grid">
        <section class="panel database-table-panel">
          <div class="panel-title-row"><div><h3>Keys</h3><p class="status-copy">${vk.keyCount != null ? `${esc(vk.keyCount)} total` : `${allKeys.length} loaded`}</p></div><button class="button secondary" type="button" data-valkey-refresh ${vk.loading ? "disabled" : ""}>Refresh</button></div>
          <label class="field database-search">Filter keys<input type="search" placeholder="Search keys" value="${esc(vk.search || "")}" data-valkey-search></label>
          <div class="database-table-list">${vk.loading && !vk.keys ? '<div class="loading compact">Scanning keys...</div>' : (keyItems || empty(q ? `No keys match "${q}".` : "No keys found."))}</div>
        </section>
        <section class="panel database-preview-panel">
          ${preview}
          <div class="database-browser-space"></div>
          <div class="panel-title-row"><div><h3>Set string key</h3></div></div>
          <div class="sqlite-toolbar">
            <label class="field">Key<input type="text" placeholder="session:demo" value="${esc(vk.newKey || "")}" data-valkey-key ${vk.loading ? "disabled" : ""}></label>
            <label class="field">Value<input type="text" placeholder="hello" value="${esc(vk.newValue || "")}" data-valkey-value ${vk.loading ? "disabled" : ""}></label>
            <label class="field">TTL sec (optional)<input type="number" min="1" placeholder="60" value="${esc(vk.newTtl || "")}" data-valkey-ttl ${vk.loading ? "disabled" : ""}></label>
          </div>
          <div class="action-row" style="margin-top:10px;"><button class="button" type="button" data-valkey-set ${vk.loading ? "disabled" : ""}>Save key</button></div>
        </section>
      </div>
      <div class="database-browser-space"></div>
      <section class="panel">
        <div class="panel-title-row"><div><h3>Command console</h3><p class="status-copy">Safe allowlisted RESP2 commands</p></div></div>
        <div class="action-row" style="margin-bottom:10px;">${presets}</div>
        <div class="sqlite-toolbar">
          <label class="field" style="flex:1;">Command<input type="text" placeholder="PING" value="${esc(vk.cmd || "")}" data-valkey-cmd ${vk.loading ? "disabled" : ""}></label>
        </div>
        <div class="action-row" style="margin-top:10px;">
          <button class="button" type="button" data-valkey-run-cmd ${vk.loading ? "disabled" : ""}>Run command</button>
          <button class="button secondary" type="button" data-valkey-logs ${vk.loading ? "disabled" : ""}>Refresh logs</button>
          ${vk.cmdOutput != null ? `<button class="button secondary" type="button" data-copy-text="${esc(vk.cmdOutput)}">Copy output</button>` : ""}
        </div>
        ${vk.cmdOutput != null ? `<p class="status-copy" style="margin-top:8px;">${vk.cmdElapsedMs != null ? `Completed in ${esc(vk.cmdElapsedMs)} ms` : "Output"}</p><pre class="log project-log">${esc(vk.cmdOutput)}</pre>` : ""}
      </section>`;
  const logsBlock = vk.logs != null
    ? `<div class="database-browser-space"></div><section class="panel"><div class="panel-title-row"><div><h3>Valkey logs</h3></div><button class="button secondary" type="button" data-valkey-logs ${vk.loading ? "disabled" : ""}>Refresh</button></div><pre class="log project-log">${esc(vk.logs || "No Valkey log output yet.")}</pre></section>`
    : "";
  return `<div class="section-head"><div><h2>Valkey</h2><p>In-memory Redis-compatible key-value server on this Android phone.</p></div>${running ? badge("Running") : badge("Stopped", false)}</div>
    ${renderDatabaseEngineSwitcher(availability)}
    <div class="database-browser-space"></div>
    ${banner}
    <section class="panel database-summary">
      <dl class="facts">
        <dt>Engine</dt><dd>Valkey ${esc(rt.version || "9.2.1")}</dd>
        <dt>Binding</dt><dd>${running ? `<code>${esc(endpoint)}</code>` : "Not listening"}</dd>
        <dt>Keys</dt><dd>${vk.keyCount != null ? esc(vk.keyCount) : "--"}</dd>
        <dt>Memory</dt><dd>${vk.usedMemoryHuman ? esc(vk.usedMemoryHuman) : (rt.memoryMb != null ? `${esc(rt.memoryMb)} MB` : "--")}</dd>
        <dt>Access</dt><dd>Loopback only · password-protected</dd>
      </dl>
      <div class="action-row">
        <button class="button" type="button" data-valkey-action="start" ${running || vk.loading ? "disabled" : ""}>Start</button>
        <button class="button secondary" type="button" data-valkey-action="restart" ${!running || vk.loading ? "disabled" : ""}>Restart</button>
        <button class="button danger" type="button" data-valkey-action="stop" ${!running || vk.loading ? "disabled" : ""}>Stop</button>
      </div>
    </section>
    <div class="database-browser-space"></div>
    ${workspace}${logsBlock}`;
}
function renderDatabase() {
  const availability = databaseProviderAvailability();
  if (!availability.mariadb.ready && !availability.sqlite.ready && !availability.postgresql.ready && !availability.valkey.ready) {
    return renderDatabaseEmptyState(availability);
  }
  const engineReady = (engine) => (
    (engine === "sqlite" && availability.sqlite.ready) ||
    (engine === "mariadb" && availability.mariadb.ready) ||
    (engine === "valkey" && availability.valkey.ready) ||
    (engine === "postgresql" && availability.postgresql.ready)
  );
  if (!engineReady(state.databaseEngine)) {
    if (availability.sqlite.ready) {
      state.databaseEngine = "sqlite";
      if (state.sqlite.databases == null && !state.sqlite.loading) setTimeout(() => loadSqliteDatabases(false), 0);
    } else if (availability.mariadb.ready) {
      state.databaseEngine = "mariadb";
    } else if (availability.valkey.ready) {
      state.databaseEngine = "valkey";
      if (availability.valkey.runtime?.running && state.valkey.keys == null && !state.valkey.loading) {
        setTimeout(() => loadValkeyKeys(false), 0);
      }
    } else if (availability.postgresql.ready) {
      state.databaseEngine = "postgresql";
      if (availability.postgresql.runtime?.running && state.postgres.tables == null && !state.postgres.loading) {
        setTimeout(() => loadPostgresTables(false), 0);
      }
    }
  }
  if (state.databaseEngine === "sqlite") return renderSqliteDatabase(availability);
  if (state.databaseEngine === "valkey") return renderValkeyDatabase(availability);
  if (state.databaseEngine === "postgresql") return renderPostgresqlDatabase(availability);
  const database = state.data.database || {};
  const installed = availability.mariadb.ready;
  const running = !!database.running;
  const tables = state.databaseTables?.tables || [];
  const selected = state.databaseTable;
  const tableItems = tables.map(item => {
    const active = selected?.table === item.name;
    const detail = `${item.estimatedRows == null ? "Unknown rows" : `~${item.estimatedRows} rows`} | ${bytes(item.sizeBytes)}`;
    return `<button class="database-table-item ${active ? "active" : ""}" type="button" data-database-table="${esc(item.name)}"><span>${esc(item.name)}</span><small>${esc(detail)}</small></button>`;
  }).join("");
  const previewRows = selected ? (selected.rows || []).map(row => `<tr>${row.map(value => `<td class="${value == null ? "database-null" : ""}">${value == null ? "NULL" : esc(value)}</td>`).join("")}</tr>`) : [];
  const preview = selected
    ? `<div class="database-preview-head"><div><p class="eyebrow">Table preview</p><h3>${esc(selected.table)}</h3><p>${esc((selected.rows || []).length)} row${(selected.rows || []).length === 1 ? "" : "s"}${selected.truncated ? " shown, result truncated" : ""}</p></div><button class="button secondary" type="button" data-database-table="${esc(selected.table)}">Refresh table</button></div>
      <div class="database-result">${table((selected.columns || []).map(column => `${column.name} (${column.type})`), previewRows)}</div>`
    : empty(tables.length ? "Choose a table to preview its rows." : "No application tables exist yet. Start your project once, then refresh.");
  const browser = !running
    ? `<section class="panel">${empty("MariaDB is stopped. Start it explicitly to inspect databases stored on this phone.")}<div class="panel-footer"><button class="button" type="button" data-action="database/start">Start MariaDB</button></div></section>`
    : `<div class="database-browser-grid"><section class="panel database-table-panel"><div class="panel-title-row"><div><h3>${esc(state.databaseTables?.databaseName || database.databaseName || "linkora")}</h3><p class="status-copy">${tables.length} table${tables.length === 1 ? "" : "s"} on this phone${state.databaseTables?.limited ? ", first 1,000 shown" : ""}</p></div><button class="button secondary" type="button" data-database-refresh>Refresh</button></div><label class="field database-search">Find a table<input type="search" placeholder="Search table names" data-database-search></label><div class="database-table-list">${state.databaseLoading && !state.databaseTables ? '<div class="loading compact">Reading tables...</div>' : (tableItems || empty("No tables found."))}</div></section><section class="panel database-preview-panel">${state.databaseLoading && !selected ? '<div class="loading">Reading the database...</div>' : preview}</section></div>`;
  return `<div class="section-head"><div><h2>Database browser</h2><p>Local MariaDB server tables and rows on this Android phone (read-only browsing).</p></div>${running ? badge("Read only") : badge("Stopped", false)}</div>
    ${renderDatabaseEngineSwitcher(availability)}
    <div class="database-browser-space"></div>
    <section class="panel database-summary"><dl class="facts"><dt>Engine</dt><dd>${esc(database.engine || "MariaDB")}</dd><dt>Version</dt><dd>${esc(database.version || "--")}</dd><dt>Database</dt><dd>${esc(database.databaseName || "linkora")}</dd><dt>Binding</dt><dd>${running ? `${esc(database.host)}:${esc(database.port)}` : "Not listening"}</dd><dt>Access</dt><dd>Loopback only; managed through this panel</dd></dl><div class="action-row"><button class="button" type="button" data-action="database/start" ${running || !installed ? "disabled" : ""}>Start</button><button class="button danger" type="button" data-action="database/stop" ${running ? "" : "disabled"}>Stop</button></div>${running ? `<div class="database-import-inline database-page-import" data-database-import-area><div><strong>Import SQL dump (additive)</strong><small>Import a MariaDB or MySQL .sql dump on this phone. Replacing existing tables is disabled until a complete verified backup workflow is available.</small></div><label class="button secondary file-button">Choose .sql file<input type="file" accept=".sql,text/sql,application/sql" data-database-import></label><span class="database-import-status" data-database-import-status>Additive import only. Maximum file size: 64 MB.</span></div>` : ""}</section><div class="database-browser-space"></div>${browser}`;
}
function renderNetwork() {
  const n = state.data.network || {};
  const copyBtn = (val, label = "Copy") => val
    ? `<button class="inline-copy-btn" type="button" data-copy-text="${esc(val)}">${esc(label)}</button>`
    : "";
  const ports = (n.ports || []).map(p => {
    const binding = `${p.bindHost}:${p.port}`;
    return `<tr><td>${esc(p.service)}</td><td><code>${esc(binding)}</code> ${copyBtn(binding)}</td><td>${esc(p.protocol)}</td><td>${p.listening ? badge("Listening") : badge("Closed", false)}</td><td>${esc(p.scope)}</td></tr>`;
  });
  const interfaces = (n.interfaces || []).map(i => `<tr><td>${esc(i.name)}</td><td>${esc(i.ipv4 || "--")}</td><td>${esc(i.ipv6 || "--")}</td><td>${i.up ? badge("Up") : badge("Down", false)}</td></tr>`);
  return `<div class="section-head"><div><h2>Network</h2><p>${esc(n.scopeNote || "Phone network status")}</p></div>${badge(n.hostingAccess || "device only", n.hostingAccess !== "device_only")}</div>
    <section class="panel"><dl class="facts">
      <dt>Panel address</dt><dd><code>${esc(location.origin)}</code> ${copyBtn(location.origin)}</dd>
      <dt>Project URL</dt><dd>${n.localNetworkUrl ? `<code>${esc(n.localNetworkUrl)}</code> ${copyBtn(n.localNetworkUrl)}` : "Not exposed"}</dd>
      <dt>Tunnel</dt><dd>${esc(n.tunnelState || "Stopped")}${n.tunnelHostname ? ` | ${esc(n.tunnelHostname)}` : ""}</dd>
    </dl></section><div style="height:14px"></div>${table(["Service", "Binding", "Protocol", "State", "Scope"], ports)}<div style="height:14px"></div>${table(["Interface", "IPv4", "IPv6", "State"], interfaces)}`;
}
function renderLogs() {
  const consoleKey = "global:logs";
  const rawLines = state.logsUi.pausedLines != null ? state.logsUi.pausedLines : (state.data.logs?.lines || []);
  const sources = Array.from(new Set(rawLines.map(l => String(l.source || "app")).filter(Boolean))).sort();
  const activeSource = state.logsUi.source || "all";
  const q = (state.logsUi.search || "").trim().toLowerCase();
  const cleared = !!state.console.clearedKeys[consoleKey];
  const filtered = cleared ? [] : rawLines.filter(line => {
    if (activeSource !== "all" && String(line.source || "app") !== activeSource) return false;
    if (q && !`${line.source || ""} ${line.text || ""}`.toLowerCase().includes(q)) return false;
    return true;
  });
  const content = cleared
    ? "View cleared (stored logs preserved). Click Refresh to restore."
    : filtered.length
      ? filtered.slice(-300).map(line => `<span class="log-line"><span class="log-source">${esc(line.source)}</span><span>${esc(line.text)}</span></span>`).join("")
      : rawLines.length
        ? `No log lines match "${esc(q || activeSource)}".`
        : "No logs yet.";
  const pauseBtn = `<button class="button secondary" type="button" data-logs-pause>${state.logsUi.pausedLines != null ? "Resume" : "Pause"}</button>`;
  const filterControls = `<div class="filter-bar">
    <select class="filter-select" data-logs-source aria-label="Filter logs by source">
      <option value="all" ${activeSource === "all" ? "selected" : ""}>All sources (${rawLines.length})</option>
      ${sources.map(src => `<option value="${esc(src)}" ${activeSource === src ? "selected" : ""}>${esc(src)}</option>`).join("")}
    </select>
    <input class="filter-search" type="search" placeholder="Search logs…" value="${esc(state.logsUi.search)}" data-logs-search>
  </div>`;
  return `<div class="section-head"><div><h2>Logs</h2><p>${filtered.length} of ${rawLines.length} lines${state.logsUi.pausedLines != null ? " · Paused" : ""}</p></div>${renderConsoleToolbar(consoleKey, pauseBtn)}</div>${filterControls}<pre class="log" data-console-box="${esc(consoleKey)}">${content}</pre>`;
}

function renderStaleBanner() {
  if (state.online || !state.lastSyncAt) return "";
  const hh = String(state.lastSyncAt.getHours()).padStart(2, "0");
  const mm = String(state.lastSyncAt.getMinutes()).padStart(2, "0");
  const ss = String(state.lastSyncAt.getSeconds()).padStart(2, "0");
  return `<div class="stale-banner" role="status">
    <div><strong>Disconnected · Showing stale data</strong><span>Last synced at ${hh}:${mm}:${ss}. Live status and actions require a connection to the phone.</span></div>
    <button class="button secondary" type="button" data-panel-reconnect>Reconnect</button>
  </div>`;
}

function collectSecurityWarnings() {
  const auth = state.panelAuth;
  const items = [];
  if (Array.isArray(auth.warnings) && auth.warnings.length) {
    auth.warnings.forEach(text => {
      if (text) items.push(text);
    });
  } else {
    if (!auth.httpsEnabled) {
      items.push(
        auth.pairingRequired
          ? "Unencrypted HTTP is active. Panel traffic—including pairing codes, session tokens, project files, and database queries—can be observed or altered by others on this network."
          : "Unencrypted HTTP is active. Panel traffic—including project files and database queries—can be observed or altered by others on this network."
      );
    }
    if (!auth.pairingRequired) {
      items.push(
        "Browser pairing is disabled. Any device on the same local network can open the panel and perform project, server, and database operations without a paired session."
      );
    }
  }
  return items;
}

function renderSecurityWarnings() {
  const items = collectSecurityWarnings();
  if (!items.length) return "";
  return items
    .map(msg => `<div class="notice error sqlite-inline-notice" data-security-warning>${esc(msg)}</div>`)
    .join("");
}

function renderSecurityBar() {
  const auth = state.panelAuth;
  const warnings = collectSecurityWarnings();
  const httpsEnabled = !!auth.httpsEnabled;
  const paired = !!auth.pairingRequired;
  const transportText = httpsEnabled
    ? (auth.tlsFingerprint ? `HTTPS · ${auth.tlsFingerprint.slice(0, 12)}…` : "HTTPS")
    : "Unencrypted HTTP";
  const signOutButton = paired
    ? `<button class="button secondary" type="button" data-panel-logout style="min-height:30px;padding:0 10px;font-size:11.5px;">Sign out</button>`
    : "";
  if (!warnings.length) {
    return `<div class="security-bar"><div class="security-bar-summary"><div class="security-bar-left"><span class="security-pill">Secured</span><span>Paired: <strong>${esc(auth.clientName || "LAN browser")}</strong> · ${esc(transportText)}</span></div><div class="security-bar-actions">${signOutButton}</div></div></div>`;
  }
  const flags = [];
  if (!httpsEnabled) flags.push("Unencrypted HTTP");
  if (!paired) flags.push("Unpaired LAN");
  const severity = (!httpsEnabled && !paired) ? "is-danger" : "is-warn";
  const detailsOpen = state.securityDetailsOpen ? "open" : "";
  return `<details class="security-bar ${severity}" data-security-bar ${detailsOpen}>
    <summary class="security-bar-summary" style="list-style:none;cursor:pointer;">
      <div class="security-bar-left">
        <span class="security-pill">${esc(flags.join(" · ") || "Security warning")}</span>
        <span>${paired ? `Session: ${esc(auth.clientName || "LAN browser")}` : "Open to LAN devices"} · Tap for details &amp; fix</span>
      </div>
      <div class="security-bar-actions">${signOutButton}</div>
    </summary>
    <div class="security-bar-details" data-security-warning>
      <ul>${warnings.map(msg => `<li>${esc(msg)}</li>`).join("")}</ul>
      <p class="security-remediation"><strong>Fix on phone:</strong> Open <strong>Linkora → System → Server Management</strong> and enable <strong>Use HTTPS</strong> and <strong>Require pairing</strong>.</p>
    </div>
  </details>`;
}

function renderPairingGate() {
  const auth = state.panelAuth;
  const httpsEnabled = auth.httpsEnabled !== false;
  const isHttps = window.location.protocol === "https:";
  const protocolWarning = httpsEnabled && !isHttps
    ? `<div class="notice error sqlite-inline-notice">Use HTTPS is enabled on the phone. Plain HTTP is blocked; open the <code>https://</code> address shown on your phone.</div>`
    : "";
  const securityWarnings = renderSecurityWarnings();
  const statusBanner = auth.error
    ? `<div class="notice error sqlite-inline-notice">${esc(auth.error)}</div>`
    : "";
  const fingerprintCard = httpsEnabled && auth.tlsFingerprint
    ? `<div style="margin-top:12px;padding:10px 12px;border:1px solid var(--border);border-radius:8px;background:var(--surface-muted);">
        <div style="font-size:12px;font-weight:600;margin-bottom:4px;">Phone HTTPS SHA-256 fingerprint</div>
        <code style="display:block;word-break:break-all;font-size:12px;line-height:1.45;">${esc(auth.tlsFingerprint)}</code>
        <p class="status-copy" style="margin-top:6px;margin-bottom:0;">Match against <strong>Linkora → System → Server Management</strong> on the phone.</p>
      </div>`
    : "";
  const fingerprintCheckbox = httpsEnabled
    ? `<label style="display:flex;align-items:flex-start;gap:8px;margin-top:12px;font-size:13px;cursor:pointer;">
        <input type="checkbox" data-panel-tls-verified ${auth.tlsVerified ? "checked" : ""} ${!isHttps || auth.submitting ? "disabled" : ""}>
        <span>I verified that the HTTPS SHA-256 fingerprint matches my phone.</span>
      </label>`
    : "";
  const inputsDisabled = (httpsEnabled && !isHttps) || auth.submitting;
  const canSubmit = (!httpsEnabled || (isHttps && !!auth.tlsVerified)) && !auth.submitting;
  const cardHeading = httpsEnabled
    ? "Verify fingerprint &amp; pair"
    : "Pair browser (unencrypted HTTP)";
  return `<div class="section-head"><div><h2>Pair browser</h2><p>Generate a one-time code in Linkora → System → Server Management.</p></div>${badge(auth.pairingOpen ? "Code active" : "Pairing required", auth.pairingOpen)}</div>
    ${protocolWarning}
    ${securityWarnings}
    ${statusBanner}
    <section class="panel">
      <h3>${cardHeading}</h3>
      ${fingerprintCard}
      ${fingerprintCheckbox}
      <div class="sqlite-toolbar" style="margin-top:12px;">
        <label class="field">Pairing code<input type="text" placeholder="ABCD-EFGH" autocomplete="one-time-code" value="${esc(auth.codeDraft || "")}" data-panel-pair-code ${inputsDisabled ? "disabled" : ""}></label>
        <label class="field">Browser name (optional)<input type="text" placeholder="Laptop browser" value="${esc(auth.nameDraft || "")}" data-panel-pair-name ${inputsDisabled ? "disabled" : ""}></label>
      </div>
      <div class="action-row" style="margin-top:12px;">
        <button class="button" type="button" data-panel-pair-submit ${canSubmit ? "" : "disabled"}>${auth.submitting ? "Pairing..." : "Pair browser"}</button>
        <button class="button secondary" type="button" data-panel-auth-recheck ${auth.submitting ? "disabled" : ""}>Check status</button>
      </div>
    </section>`;
}

const renderers = { overview: renderOverview, projects: renderProjects, project: renderProject, runtimes: renderRuntimes, database: renderDatabase, processes: renderProcesses, storage: renderStorage, network: renderNetwork, logs: renderLogs };
function render() {
  if (state.panelAuth.pairingRequired && !state.panelAuth.authenticated) {
    document.querySelector("#page-title").textContent = "Pair browser";
    document.title = "Pair browser | Linkora";
    view.innerHTML = state.panelAuth.checked ? renderPairingGate() : '<div class="loading">Checking pairing status...</div>';
    document.body.classList.remove("menu-open");
    return;
  }
  const prevScroll = {};
  view.querySelectorAll("[data-console-box]").forEach(el => {
    const key = el.getAttribute("data-console-box");
    const nearBottom = (el.scrollHeight - el.scrollTop - el.clientHeight) < 24;
    prevScroll[key] = { top: el.scrollTop, nearBottom };
  });
  const secBar = view.querySelector("[data-security-bar]");
  if (secBar) state.securityDetailsOpen = secBar.open;
  view.querySelectorAll("details.runtime-row[data-runtime-key]").forEach(el => {
    state.runtimesUi.expanded[el.dataset.runtimeKey] = !!el.open;
  });

  const selected = renderers[state.view] ? state.view : "overview";
  state.view = selected;
  const project = selected === "project" ? (state.data.projects?.projects || []).find(item => item.kind === state.projectKind) : null;
  const titles = { overview: "System", projects: "Projects", project: project?.name || "Project", runtimes: "Runtimes", database: "Database", processes: "Processes", storage: "Storage", network: "Network", logs: "Logs" };
  document.querySelector("#page-title").textContent = titles[selected];
  document.title = selected === "project" ? `${titles[selected]} | Linkora` : `Linkora ${titles[selected]}`;
  document.querySelectorAll("#nav a").forEach(a => a.classList.toggle("active", a.dataset.view === selected || (selected === "project" && a.dataset.view === "projects")));
  view.innerHTML = renderSecurityBar() + renderStaleBanner() + renderers[selected]();
  if (!state.online || state.pendingAction) {
    const mutatingSelector = [
      "[data-action]",
      "[data-run-project]",
      "[data-activate-project]",
      "[data-open-project-dialog]",
      "[data-v2-action]",
      "[data-v2-run-artifact]",
      "[data-v2-upload-pkg]",
      "[data-pg-action]",
      "[data-pg-run]",
      "[data-valkey-action]",
      "[data-valkey-set]",
      "[data-valkey-delete]",
      "[data-valkey-run-cmd]",
      "[data-valkey-preset]",
      "[data-nginx-action]",
      "[data-nginx-save-settings]",
      "[data-nginx-save-config]",
      "[data-nginx-reset-config]",
      "[data-nginx-test]",
      "[data-nginx-toggle-config]",
      "[data-nginx-logs]",
      "[data-v3-action]",
      "[data-v3-save-settings]",
      "[data-v3-invoke-action]",
      "[data-v3-logs]",
      "[data-sqlite-run]",
      "[data-sqlite-create]",
      "[data-database-import]",
      "[data-sqlite-import]",
    ].join(", ");
    view.querySelectorAll(mutatingSelector).forEach(el => {
      if (!state.online) {
        el.disabled = true;
        el.setAttribute("aria-disabled", "true");
        el.title = "Reconnect to the phone to run actions";
      } else if (state.pendingAction && el.matches("[data-action], [data-run-project], [data-activate-project], [data-valkey-action], [data-nginx-action], [data-nginx-save-settings], [data-nginx-save-config], [data-nginx-reset-config], [data-v3-action], [data-v3-save-settings], [data-v3-invoke-action]")) {
        el.disabled = true;
        el.setAttribute("aria-disabled", "true");
      }
    });
  }
  view.querySelectorAll("[data-console-box]").forEach(el => {
    const key = el.getAttribute("data-console-box");
    const saved = prevScroll[key];
    if (saved) {
      el.scrollTop = (state.console.follow && saved.nearBottom) ? el.scrollHeight : saved.top;
    } else if (state.console.follow) {
      el.scrollTop = el.scrollHeight;
    }
  });
  document.body.classList.remove("menu-open");
}

async function valkeyPost(payload) {
  if (!state.online) throw new Error("Phone is disconnected. Click Reconnect first.");
  return request("/api/valkey/action", {
    method: "POST",
    headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });
}

async function waitForValkeyState(expectedRunning, timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    await new Promise(r => setTimeout(r, 400));
    try {
      const res = await valkeyPost({ action: "status" });
      if (!!res.running === expectedRunning) return res;
    } catch (_) {
      // retry until deadline
    }
  }
  return null;
}

async function runValkeyServerAction(action) {
  if (state.valkey.loading || state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.pendingAction = `valkey:${action}`;
  state.valkey.loading = true;
  state.valkey.error = null;
  state.valkey.message = null;
  render();
  try {
    await valkeyPost({ action });
    const expectedRunning = action === "stop" ? false : true;
    const settled = await waitForValkeyState(expectedRunning);
    await refresh(true);
    if (expectedRunning && settled?.running) {
      state.valkey.message = `Valkey is running on ${settled.endpoint || "127.0.0.1:6379"}.`;
      await loadValkeyKeys(false, true);
    } else if (!expectedRunning) {
      state.valkey.keys = null;
      state.valkey.selectedKey = null;
      state.valkey.keyCount = null;
      state.valkey.usedMemoryHuman = null;
      state.valkey.message = "Valkey stopped.";
    } else {
      state.valkey.error = "Valkey did not reach running state yet. Check logs.";
    }
  } catch (err) {
    state.valkey.error = err.message || `Valkey ${action} failed.`;
  } finally {
    state.pendingAction = null;
    state.valkey.loading = false;
    render();
  }
}

async function loadValkeyKeys(showBanner = false, skipBusyGuard = false) {
  if (!skipBusyGuard && state.valkey.loading) return;
  if (!state.online) return;
  state.valkey.loading = true;
  if (showBanner) { state.valkey.error = null; state.valkey.message = null; }
  render();
  try {
    const res = await valkeyPost({ action: "keys", pattern: "*", limit: 100 });
    state.valkey.keys = Array.isArray(res.keys) ? res.keys : [];
    state.valkey.keyCount = res.keyCount ?? state.valkey.keys.length;
    state.valkey.usedMemoryHuman = res.usedMemoryHuman || null;
    state.valkey.error = null;
  } catch (err) {
    state.valkey.error = err.message || "Could not scan Valkey keys.";
  } finally {
    state.valkey.loading = false;
    render();
  }
}

async function inspectValkeyKey(key) {
  if (!key || state.valkey.loading) return;
  state.valkey.loading = true;
  state.valkey.error = null;
  render();
  try {
    const res = await valkeyPost({ action: "get", key });
    state.valkey.selectedKey = {
      key: res.key,
      type: res.type,
      ttlSeconds: res.ttlSeconds,
      value: res.value,
    };
  } catch (err) {
    state.valkey.error = err.message || "Could not inspect key.";
  } finally {
    state.valkey.loading = false;
    render();
  }
}

async function saveValkeyKey() {
  if (state.valkey.loading) return;
  const key = (state.valkey.newKey || "").trim();
  if (!key) { state.valkey.error = "Enter a key name."; render(); return; }
  const ttlNum = parseInt(String(state.valkey.newTtl || "").trim(), 10);
  const payload = { action: "set", key, value: state.valkey.newValue || "" };
  if (Number.isFinite(ttlNum) && ttlNum > 0) payload.ttlSeconds = ttlNum;
  state.valkey.loading = true;
  state.valkey.error = null;
  state.valkey.message = null;
  render();
  try {
    const res = await valkeyPost(payload);
    state.valkey.newKey = "";
    state.valkey.newValue = "";
    state.valkey.newTtl = "";
    state.valkey.message = res.message || `Saved key "${key}".`;
    await loadValkeyKeys(false, true);
    const detail = await valkeyPost({ action: "get", key });
    state.valkey.selectedKey = { key: detail.key, type: detail.type, ttlSeconds: detail.ttlSeconds, value: detail.value };
  } catch (err) {
    state.valkey.error = err.message || "Could not save key.";
  } finally {
    state.valkey.loading = false;
    render();
  }
}

async function deleteValkeyKey(key) {
  if (!key || state.valkey.loading) return;
  state.valkey.loading = true;
  state.valkey.error = null;
  state.valkey.message = null;
  render();
  try {
    const res = await valkeyPost({ action: "delete", key });
    if (state.valkey.selectedKey?.key === key) state.valkey.selectedKey = null;
    state.valkey.message = res.message || `Deleted key "${key}".`;
    await loadValkeyKeys(false, true);
  } catch (err) {
    state.valkey.error = err.message || "Could not delete key.";
  } finally {
    state.valkey.loading = false;
    render();
  }
}

async function runValkeyCommand(overrideCmd = null) {
  if (state.valkey.loading) return;
  const cmd = (overrideCmd != null ? overrideCmd : (state.valkey.cmd || "")).trim();
  if (overrideCmd != null) state.valkey.cmd = overrideCmd;
  if (!cmd) { state.valkey.error = "Enter a Valkey command."; render(); return; }
  state.valkey.loading = true;
  state.valkey.error = null;
  state.valkey.message = null;
  render();
  try {
    const res = await valkeyPost({ action: "command", command: cmd });
    state.valkey.cmdOutput = res.output ?? "";
    state.valkey.cmdElapsedMs = res.elapsedMs ?? null;
    if (/^(SET|DEL|EXPIRE|INCR|DECR|HSET|LPUSH|RPUSH|SADD)\b/i.test(cmd)) {
      await loadValkeyKeys(false, true);
    }
  } catch (err) {
    state.valkey.error = err.message || "Command failed.";
  } finally {
    state.valkey.loading = false;
    render();
  }
}

async function loadValkeyLogs() {
  if (state.valkey.loading) return;
  state.valkey.loading = true;
  state.valkey.error = null;
  render();
  try {
    const res = await valkeyPost({ action: "logs" });
    state.valkey.logs = Array.isArray(res.lines) ? res.lines.join("\n") : "";
  } catch (err) {
    state.valkey.error = err.message || "Could not load Valkey logs.";
  } finally {
    state.valkey.loading = false;
    render();
  }
}

async function nginxPost(payload) {
  if (!state.online) throw new Error("Phone is disconnected. Click Reconnect first.");
  return request("/api/nginx/action", {
    method: "POST",
    headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
    body: JSON.stringify(payload),
    timeoutMs: 12000,
  });
}

function applyNginxStatus(res) {
  if (!res || typeof res !== "object") return;
  if (res.mode === "proxy" || res.mode === "static") state.nginx.mode = res.mode;
  if (res.listenPort != null) state.nginx.listenPort = String(res.listenPort);
  if (typeof res.lanAccess === "boolean") state.nginx.lanAccess = res.lanAccess;
  if (res.upstreamHost) state.nginx.upstreamHost = String(res.upstreamHost);
  if (res.upstreamPort != null) state.nginx.upstreamPort = String(res.upstreamPort);
  if (typeof res.useCustomConfig === "boolean") state.nginx.useCustomConfig = res.useCustomConfig;
  if (typeof res.config === "string") state.nginx.config = res.config;
  state.nginx.synced = true;
}

async function loadNginxStatus(silent = true) {
  if (state.nginx.loading || !state.online) return;
  try {
    const res = await nginxPost({ action: "status" });
    applyNginxStatus(res);
    if (!silent) render();
    else if (state.view === "runtimes") render();
  } catch (err) {
    if (!silent) {
      state.nginx.error = err.message || "Could not read Nginx status.";
      render();
    }
  }
}

async function waitForNginxState(expectedRunning, timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    await new Promise(r => setTimeout(r, 400));
    try {
      const res = await nginxPost({ action: "status" });
      applyNginxStatus(res);
      if (!!res.running === expectedRunning) return res;
    } catch (_) {
      // retry until deadline
    }
  }
  return null;
}

async function runNginxAction(action) {
  if (state.nginx.loading || state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.pendingAction = `nginx:${action}`;
  state.nginx.loading = true;
  state.nginx.error = null;
  state.nginx.message = null;
  render();
  try {
    await nginxPost({ action });
    const expectedRunning = action === "stop" ? false : true;
    const settled = await waitForNginxState(expectedRunning);
    await refresh(true);
    if (expectedRunning && settled?.running) {
      state.nginx.message = `Nginx is running on ${settled.endpoint || `127.0.0.1:${state.nginx.listenPort}`}.`;
    } else if (!expectedRunning) {
      state.nginx.message = "Nginx stopped.";
    } else {
      state.nginx.error = "Nginx did not reach running state yet. Check logs or run nginx -t.";
    }
  } catch (err) {
    state.nginx.error = err.message || `Nginx ${action} failed.`;
  } finally {
    state.pendingAction = null;
    state.nginx.loading = false;
    render();
  }
}

async function toggleNginxConfig() {
  if (state.nginx.loading) return;
  if (state.nginx.showConfig) {
    state.nginx.showConfig = false;
    render();
    return;
  }
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.nginx.loading = true;
  state.nginx.error = null;
  render();
  try {
    const res = await nginxPost({ action: "config" });
    applyNginxStatus(res);
    state.nginx.showConfig = true;
  } catch (err) {
    state.nginx.error = err.message || "Could not load nginx.conf.";
  } finally {
    state.nginx.loading = false;
    render();
  }
}

async function testNginxConfig() {
  if (state.nginx.loading) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.nginx.loading = true;
  state.nginx.error = null;
  state.nginx.message = null;
  render();
  try {
    const payload = { action: "test" };
    if (state.nginx.showConfig && state.nginx.config != null && state.nginx.config.trim()) {
      payload.config = state.nginx.config;
    }
    const res = await nginxPost(payload);
    state.nginx.testOk = !!(res.valid ?? res.ok);
    state.nginx.testOutput = res.output || (state.nginx.testOk ? "syntax is ok" : "Configuration test failed.");
  } catch (err) {
    state.nginx.testOk = false;
    state.nginx.testOutput = err.message || "nginx -t failed.";
  } finally {
    state.nginx.loading = false;
    render();
  }
}

async function saveNginxSettings() {
  if (state.nginx.loading || state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  const listenPort = parseInt(String(state.nginx.listenPort || "").trim(), 10);
  const upstreamPort = parseInt(String(state.nginx.upstreamPort || "").trim(), 10);
  if (!Number.isFinite(listenPort) || listenPort < 1024 || listenPort > 65535) {
    state.nginx.error = "Listen port must be between 1024 and 65535.";
    render();
    return;
  }
  if (state.nginx.mode === "proxy" && (!Number.isFinite(upstreamPort) || upstreamPort < 1 || upstreamPort > 65535)) {
    state.nginx.error = "Upstream port must be between 1 and 65535.";
    render();
    return;
  }
  state.pendingAction = "nginx:savesettings";
  state.nginx.loading = true;
  state.nginx.error = null;
  state.nginx.message = null;
  render();
  try {
    const res = await nginxPost({
      action: "savesettings",
      mode: state.nginx.mode,
      listenPort,
      lanAccess: !!state.nginx.lanAccess,
      upstreamHost: state.nginx.upstreamHost || "127.0.0.1",
      upstreamPort: Number.isFinite(upstreamPort) ? upstreamPort : 8787,
    });
    applyNginxStatus(res);
    state.nginx.testOk = true;
    state.nginx.testOutput = res.testOutput || null;
    state.nginx.message = res.message || "Saved Nginx settings.";
    await refresh(true);
  } catch (err) {
    state.nginx.error = err.message || "Could not save Nginx settings.";
  } finally {
    state.pendingAction = null;
    state.nginx.loading = false;
    render();
  }
}

async function saveNginxConfig() {
  if (state.nginx.loading || state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  const draft = state.nginx.config || "";
  if (!draft.trim()) {
    state.nginx.error = "nginx.conf cannot be empty.";
    render();
    return;
  }
  state.pendingAction = "nginx:saveconfig";
  state.nginx.loading = true;
  state.nginx.error = null;
  state.nginx.message = null;
  render();
  try {
    const res = await nginxPost({ action: "saveconfig", config: draft });
    applyNginxStatus(res);
    state.nginx.testOk = true;
    state.nginx.testOutput = res.testOutput || null;
    state.nginx.message = res.message || "Validated and saved custom nginx.conf.";
    await refresh(true);
  } catch (err) {
    state.nginx.testOk = false;
    state.nginx.error = err.message || "Custom nginx.conf validation failed.";
  } finally {
    state.pendingAction = null;
    state.nginx.loading = false;
    render();
  }
}

async function resetNginxConfig() {
  if (state.nginx.loading || state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.pendingAction = "nginx:resetconfig";
  state.nginx.loading = true;
  state.nginx.error = null;
  state.nginx.message = null;
  render();
  try {
    const res = await nginxPost({ action: "resetconfig" });
    applyNginxStatus(res);
    state.nginx.message = res.message || "Reset nginx.conf to Linkora default.";
    await refresh(true);
  } catch (err) {
    state.nginx.error = err.message || "Could not reset nginx.conf.";
  } finally {
    state.pendingAction = null;
    state.nginx.loading = false;
    render();
  }
}

async function loadNginxLogs() {
  if (state.nginx.loading) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.nginx.loading = true;
  state.nginx.error = null;
  render();
  try {
    const res = await nginxPost({ action: "logs" });
    state.nginx.logs = Array.isArray(res.lines) ? res.lines.join("\n") : "";
  } catch (err) {
    state.nginx.error = err.message || "Could not load Nginx logs.";
  } finally {
    state.nginx.loading = false;
    render();
  }
}

async function modularPost(payload, timeoutMs = 15000) {
  if (!state.online) throw new Error("Phone is disconnected. Click Reconnect first.");
  return request("/api/modular/action", {
    method: "POST",
    headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
    body: JSON.stringify(payload),
    timeoutMs,
  });
}

function applyModularInstance(inst) {
  if (!inst || !inst.id) return;
  state.modular.listById[inst.id] = inst;
  if (!state.modular.draftsById[inst.id]) {
    state.modular.draftsById[inst.id] = { ...(inst.settingsValues || {}) };
  }
}

async function loadModularCatalog(silent = true) {
  if (!state.online) return;
  try {
    const res = await modularPost({ action: "list" }, 12000);
    if (Array.isArray(res.runtimes)) {
      res.runtimes.forEach(applyModularInstance);
    }
    state.modular.synced = true;
    if (!silent || state.view === "runtimes") render();
  } catch (err) {
    if (!silent) {
      showNotice(err.message || "Could not load modular runtimes.", true);
    }
  }
}

async function waitForModularState(runtimeId, expectedRunning, timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    await sleep(450);
    try {
      const res = await modularPost({ action: "status", runtimeId }, 8000);
      applyModularInstance(res);
      if (!!res.running === expectedRunning && res.state !== "starting" && res.state !== "stopping") {
        return res;
      }
    } catch (_) {
      // retry until deadline
    }
  }
  return state.modular.listById[runtimeId] || null;
}

async function runModularAction(runtimeId, action) {
  if (!runtimeId || state.modular.busyId || state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.pendingAction = `v3:${action}:${runtimeId}`;
  state.modular.busyId = runtimeId;
  state.modular.errorById[runtimeId] = null;
  state.modular.messageById[runtimeId] = null;
  render();
  try {
    await modularPost({ action, runtimeId }, 15000);
    const expectedRunning = action !== "stop";
    const settled = await waitForModularState(runtimeId, expectedRunning);
    await refresh(true);
    await loadModularCatalog(true);
    if (expectedRunning && settled?.running) {
      const host = settled.bindHost || "127.0.0.1";
      const suffix = settled.port ? ` on ${host}:${settled.port}` : "";
      state.modular.messageById[runtimeId] = `${settled.name || runtimeId} is running${suffix}.`;
    } else if (!expectedRunning) {
      state.modular.messageById[runtimeId] = `${settled?.name || runtimeId} stopped.`;
    } else if (settled?.lastError) {
      state.modular.errorById[runtimeId] = settled.lastError;
    } else {
      state.modular.messageById[runtimeId] = settled?.message || `Completed ${action}.`;
    }
  } catch (err) {
    state.modular.errorById[runtimeId] = err.message || `Modular action ${action} failed.`;
  } finally {
    state.pendingAction = null;
    state.modular.busyId = null;
    render();
  }
}

async function saveModularSettings(runtimeId) {
  if (!runtimeId || state.modular.busyId || state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  const detail = state.modular.listById[runtimeId];
  const spec = Array.isArray(detail?.settingsSpec) ? detail.settingsSpec : [];
  const draft = state.modular.draftsById[runtimeId] || {};
  const saved = detail?.settingsValues || {};
  const settings = {};
  spec.forEach(s => {
    const val = draft[s.key] != null ? String(draft[s.key]) : (saved[s.key] != null ? String(saved[s.key]) : (s.default != null ? String(s.default) : ""));
    settings[s.key] = val;
  });
  state.pendingAction = `v3:savesettings:${runtimeId}`;
  state.modular.busyId = runtimeId;
  state.modular.errorById[runtimeId] = null;
  state.modular.messageById[runtimeId] = null;
  render();
  try {
    const res = await modularPost({ action: "savesettings", runtimeId, settings }, 12000);
    applyModularInstance(res);
    state.modular.draftsById[runtimeId] = { ...(res.settingsValues || settings) };
    state.modular.messageById[runtimeId] = res.message || "Settings saved.";
    await refresh(true);
  } catch (err) {
    state.modular.errorById[runtimeId] = err.message || "Could not save settings.";
  } finally {
    state.pendingAction = null;
    state.modular.busyId = null;
    render();
  }
}

async function invokeModularAction(runtimeId, invokeAction) {
  if (!runtimeId || !invokeAction || state.modular.busyId || state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.pendingAction = `v3:invoke:${runtimeId}:${invokeAction}`;
  state.modular.busyId = runtimeId;
  state.modular.errorById[runtimeId] = null;
  state.modular.messageById[runtimeId] = null;
  render();
  try {
    await modularPost({ action: "invoke", runtimeId, invokeAction }, 15000);
    await sleep(600);
    const updated = await modularPost({ action: "status", runtimeId }, 8000);
    applyModularInstance(updated);
    if (updated.lastError) {
      state.modular.errorById[runtimeId] = updated.lastError;
    } else {
      state.modular.messageById[runtimeId] = updated.lastActionMessage || `Ran ${invokeAction}.`;
    }
    const logsRes = await modularPost({ action: "logs", runtimeId }, 8000).catch(() => null);
    if (logsRes && Array.isArray(logsRes.lines)) {
      state.modular.logsById[runtimeId] = logsRes.lines.join("\n");
    }
    await refresh(true);
  } catch (err) {
    state.modular.errorById[runtimeId] = err.message || `Action ${invokeAction} failed.`;
  } finally {
    state.pendingAction = null;
    state.modular.busyId = null;
    render();
  }
}

async function loadModularLogs(runtimeId) {
  if (!runtimeId || state.modular.busyId) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.modular.busyId = runtimeId;
  state.modular.errorById[runtimeId] = null;
  render();
  try {
    const res = await modularPost({ action: "logs", runtimeId }, 10000);
    state.modular.logsById[runtimeId] = Array.isArray(res.lines) ? res.lines.join("\n") : "";
  } catch (err) {
    state.modular.errorById[runtimeId] = err.message || "Could not load logs.";
  } finally {
    state.modular.busyId = null;
    render();
  }
}

async function runAction(action, button) {
  if (state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.pendingAction = action;
  button.disabled = true;
  try {
    const result = await request(`/api/${action}`, { method: "POST", headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" }, body: "{}" });
    const kind = state.data.projects?.active;
    const expectedRunning = action === "server/stop" ? false : action.startsWith("server/") ? true : null;
    const expectedDatabase = action === "database/stop" ? false : action === "database/start" ? true : null;
    if (kind && expectedRunning != null) {
      const project = await waitForServerState(kind, expectedRunning);
      if (!project) {
        const detail = await latestRuntimeFailure(kind);
        throw new Error(detail || `The phone accepted the request but did not report the server as ${expectedRunning ? "running" : "stopped"}.`);
      }
      showNotice(`${project.name} is ${expectedRunning ? "running" : "stopped"}.`);
      render();
    } else if (expectedDatabase != null) {
      const database = await waitForDatabaseState(expectedDatabase);
      if (!database) {
        throw new Error(`The phone accepted the request but MariaDB did not report as ${expectedDatabase ? "running" : "stopped"}.`);
      }
      if (!expectedDatabase) {
        state.databaseTables = null;
        state.databaseTable = null;
      } else if (state.view === "database") {
        await loadDatabaseTables(true);
      }
      showNotice(`MariaDB is ${expectedDatabase ? "running" : "stopped"}.`);
      render();
    } else {
      showNotice(result.message || "The phone accepted the action.");
      setTimeout(() => refresh(false), 700);
    }
  } catch (error) { showNotice(error.message || "The phone refused the action.", true); }
  finally {
    state.pendingAction = null;
    button.disabled = false;
    render();
  }
}

async function copyText(text, button, successMessage = "Copied to clipboard.") {
  const original = button.textContent;
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(text);
    } else {
      const textarea = document.createElement("textarea");
      textarea.value = text;
      textarea.setAttribute("readonly", "");
      textarea.style.position = "fixed";
      textarea.style.opacity = "0";
      document.body.appendChild(textarea);
      textarea.select();
      if (!document.execCommand("copy")) throw new Error("Copy was blocked by the browser.");
      textarea.remove();
    }
    button.textContent = "Copied";
    showNotice(successMessage);
  } catch (error) {
    showNotice(error.message || "The browser could not copy to clipboard.", true);
  } finally {
    setTimeout(() => { if (button.isConnected) button.textContent = original; }, 1600);
  }
}

async function activateProject(kind, button) {
  if (state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.pendingAction = `activate:${kind}`;
  button.disabled = true;
  button.textContent = "Activating...";
  try {
    const result = await request("/api/projects/activate", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: JSON.stringify({ kind }),
    });
    showNotice(result.message || "The project is now active on the phone.");
    await refresh(false);
  } catch (error) {
    showNotice(error.message || "The phone could not activate this project.", true);
    button.disabled = false;
    button.textContent = "Make active";
  } finally {
    state.pendingAction = null;
    render();
  }
}

async function runProject(kind, button) {
  if (state.pendingAction) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  state.pendingAction = `run:${kind}`;
  const original = button.textContent;
  button.disabled = true;
  button.textContent = "Starting...";
  try {
    const project = await ensureProjectRunning(kind);
    showNotice(`${project.name} is running on the Android phone.`);
    location.hash = `project/${encodeURIComponent(kind)}`;
    await refresh(false);
  } catch (error) {
    showNotice(error.message || "The phone could not run this project.", true);
    button.disabled = false;
    button.textContent = original;
  } finally {
    state.pendingAction = null;
    render();
  }
}

async function loadPublishing(force = false) {
  if (state.publishingLoading || (!force && state.data.publishing)) return;
  state.publishingLoading = true;
  if (state.view === "project") render();
  try {
    state.data.publishing = await request("/api/account", { timeoutMs: 12000 });
    scheduleAuthPoll(state.data.publishing);
  } catch (error) {
    showNotice(error.message || "The phone could not read your Linkora account.", true);
  } finally {
    state.publishingLoading = false;
    if (state.view === "project") render();
  }
}

function scheduleAuthPoll(account) {
  clearTimeout(authPollTimer);
  authPollTimer = null;
  if (account?.state !== "awaiting_approval") return;
  const delay = Math.max(1500, Number(account.pollIntervalMs) || 3000);
  authPollTimer = setTimeout(() => pollPanelSignIn(null, true), delay);
}

async function startPanelSignIn(button) {
  const popup = window.open("about:blank", "linkora-account");
  button.disabled = true;
  button.textContent = "Creating secure sign-in...";
  try {
    const account = await request("/api/account/device/start", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: "{}",
      timeoutMs: 12000,
    });
    state.data.publishing = account;
    render();
    scheduleAuthPoll(account);
    if (popup) popup.location.href = account.verificationUrl;
    else showNotice("Your browser blocked the sign-in tab. Select Continue sign in.", true);
  } catch (error) {
    if (popup) popup.close();
    showNotice(error.message || "Linkora sign-in could not be started.", true);
    button.disabled = false;
    button.textContent = "Sign in to Linkora";
  }
}

async function pollPanelSignIn(button, automatic = false) {
  if (button) {
    button.disabled = true;
    button.textContent = "Checking...";
  }
  try {
    const account = await request("/api/account/device/poll", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: "{}",
      timeoutMs: 12000,
    });
    state.data.publishing = account;
    if (account.state === "signed_in") showNotice(`Signed in to Linkora as ${account.email}.`);
    render();
    scheduleAuthPoll(account);
  } catch (error) {
    clearTimeout(authPollTimer);
    authPollTimer = null;
    if (!automatic || !/pending|authorization/i.test(error.message || "")) {
      showNotice(error.message || "Linkora could not confirm sign-in.", true);
    }
    if (button) {
      button.disabled = false;
      button.textContent = "I've approved it";
    }
  }
}

async function signOutPanel(button) {
  button.disabled = true;
  try {
    state.data.publishing = await request("/api/account/sign-out", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: "{}",
      timeoutMs: 12000,
    });
    clearTimeout(authPollTimer);
    authPollTimer = null;
    showNotice("Signed out from Linkora on this phone.");
    await refresh(false);
    render();
  } catch (error) {
    showNotice(error.message || "The phone could not sign out.", true);
    button.disabled = false;
  }
}

async function ensureProjectRunning(kind) {
  let projects = await request("/api/projects");
  state.data.projects = projects;
  if (projects.active !== kind) {
    await request("/api/projects/activate", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: JSON.stringify({ kind }),
    });
    projects = await request("/api/projects");
    state.data.projects = projects;
  }
  let project = (projects.projects || []).find(item => item.kind === kind);
  if (!project) throw new Error("This project is no longer available on the phone.");
  if (!project.runtimeReady) throw new Error("Install this project's runtime pack before publishing it.");
  if (!project.running) {
    await request("/api/server/start", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: "{}",
    });
    project = await waitForServerState(kind, true, 16);
    if (!project) {
      const detail = await latestRuntimeFailure(kind);
      throw new Error(detail || "The Android phone could not start this project.");
    }
  }
  return project;
}

async function waitForTunnel(hostname, attempts = 24) {
  for (let attempt = 0; attempt < attempts; attempt += 1) {
    if (attempt > 0) await sleep(750);
    const network = await request("/api/network");
    state.data.network = network;
    if (network.tunnelState === "running" && (!hostname || network.tunnelHostname === hostname)) return network;
    if (network.tunnelState === "error") throw new Error(network.tunnelMessage || "The Linkora connector could not start.");
  }
  throw new Error("The connector is still starting. Refresh in a moment to check public access.");
}

async function publishExisting(id, button) {
  button.disabled = true;
  button.textContent = "Starting...";
  try {
    const project = await ensureProjectRunning(state.projectKind);
    showNotice(`${project.name} is running. Connecting its Linkora hostname...`);
    const result = await request("/api/publish/connect", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: JSON.stringify({ id }),
      timeoutMs: 20000,
    });
    await waitForTunnel(result.hostname);
    showNotice(`${project.name} is public at https://${result.hostname}.`);
    await loadPublishing(true);
    render();
  } catch (error) {
    showNotice(error.message || "The project could not be published.", true);
    button.disabled = false;
    button.textContent = "Connect";
  }
}

async function claimAndPublish(button) {
  const label = view.querySelector("[data-publish-label]")?.value.trim().toLowerCase();
  const poolId = view.querySelector("[data-publish-pool]")?.value;
  if (!label) {
    showNotice("Enter the hostname you want to reserve.", true);
    view.querySelector("[data-publish-label]")?.focus();
    return;
  }
  button.disabled = true;
  button.textContent = "Starting project...";
  try {
    const project = await ensureProjectRunning(state.projectKind);
    button.textContent = "Reserving hostname...";
    const result = await request("/api/publish/claim", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: JSON.stringify({ label, poolId }),
      timeoutMs: 20000,
    });
    button.textContent = "Connecting...";
    await waitForTunnel(result.hostname);
    showNotice(`${project.name} is public at https://${result.hostname}.`);
    await loadPublishing(true);
    render();
  } catch (error) {
    showNotice(error.message || "The hostname could not be reserved or connected.", true);
    button.disabled = false;
    button.textContent = "Reserve and publish";
  }
}

async function stopPublishing(button) {
  button.disabled = true;
  button.textContent = "Stopping...";
  try {
    const result = await request("/api/publish/stop", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: "{}",
    });
    showNotice(result.message || "Public Linkora access stopped.");
    await refresh(false);
    render();
  } catch (error) {
    showNotice(error.message || "Public access could not be stopped.", true);
    button.disabled = false;
    button.textContent = "Stop public access";
  }
}

function openRenameDialog(kind) {
  const project = (state.data.projects?.projects || []).find(item => item.kind === kind);
  if (!project) return;
  renameDialog.dataset.projectKind = kind;
  renameInput.value = project.name;
  renameStatus.className = "modal-status";
  renameStatus.textContent = "Use a clear name for this project.";
  renameSave.disabled = false;
  if (typeof renameDialog.showModal === "function") renameDialog.showModal();
  else renameDialog.setAttribute("open", "");
  renameInput.focus();
  renameInput.select();
}

function closeRenameDialog() {
  if (typeof renameDialog.close === "function") renameDialog.close();
  else renameDialog.removeAttribute("open");
}

async function saveProjectName() {
  const kind = renameDialog.dataset.projectKind;
  const name = renameInput.value.trim();
  if (!kind || !name) {
    renameStatus.className = "modal-status error";
    renameStatus.textContent = "Enter a project name.";
    return;
  }
  renameSave.disabled = true;
  renameSave.textContent = "Saving...";
  try {
    const result = await request("/api/projects/rename", {
      method: "POST",
      headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
      body: JSON.stringify({ kind, name }),
    });
    state.revision += 1;
    const project = (state.data.projects?.projects || []).find(item => item.kind === kind);
    if (project) project.name = result.name;
    if (state.data.overview?.activeProjectKind === kind) {
      state.data.overview.activeProjectName = result.name;
    }
    closeRenameDialog();
    showNotice(result.message || "Project name saved.");
    render();
    await refresh(false);
  } catch (error) {
    renameStatus.className = "modal-status error";
    renameStatus.textContent = error.message || "The project could not be renamed.";
  } finally {
    renameSave.disabled = false;
    renameSave.textContent = "Save name";
  }
}

function fileBase64(file) {
  return file.arrayBuffer().then(buffer => {
    const bytes = new Uint8Array(buffer);
    let binary = "";
    for (let offset = 0; offset < bytes.length; offset += 8192) {
      binary += String.fromCharCode(...bytes.subarray(offset, offset + 8192));
    }
    return btoa(binary);
  });
}

function projectPath(file) {
  const parts = (file.webkitRelativePath || file.name).split("/").filter(Boolean);
  return parts.length > 1 ? parts.slice(1).join("/") : parts[0];
}

function populateProjectKindOptions() {
  if (!uploadKind) return;
  const previous = uploadKind.value || "auto";
  const options = [
    { value: "auto", label: "Detect automatically" },
    { value: "static", label: "Static website" },
  ];
  if (isCoreRuntimeInstalled("node")) options.push({ value: "node", label: "Node.js" });
  if (isCoreRuntimeInstalled("php")) options.push({ value: "php", label: "PHP" });
  installedRunnableV2Runtimes().forEach(rt => {
    const ext = v2RuntimeExt(rt);
    const suffix = ext === ".py" ? " (.py)" : ext === ".jar" ? " (Java .jar)" : "";
    options.push({ value: `v2:${rt.packageName}`, label: `${rt.displayName}${suffix}` });
  });
  uploadKind.innerHTML = options.map(opt => `<option value="${esc(opt.value)}">${esc(opt.label)}</option>`).join("");
  if (options.some(opt => opt.value === previous)) uploadKind.value = previous;
  else uploadKind.value = "auto";
  updateUploadPickerForKind();
}

function updateUploadPickerForKind() {
  const kind = uploadKind?.value || "auto";
  const runnableV2 = installedRunnableV2Runtimes();
  if (kind.startsWith("v2:")) {
    const rt = findV2Runtime(kind.slice(3));
    const ext = v2RuntimeExt(rt);
    const maxBytes = v2RuntimeMaxBytes(rt);
    const maxMb = maxBytes != null ? Math.round(maxBytes / (1024 * 1024)) : null;
    if (uploadFolderPicker) uploadFolderPicker.hidden = true;
    if (uploadSinglePicker) uploadSinglePicker.hidden = false;
    if (uploadSingleInput) uploadSingleInput.accept = ext || "*";
    if (uploadSingleTitle) uploadSingleTitle.textContent = `Choose ${rt?.displayName || "runtime"} file (${ext || "*"})`;
    if (uploadSingleCopy) uploadSingleCopy.textContent = maxMb != null ? `Max ${maxMb} MB · Runs directly on phone` : "Runs directly on phone";
    if (uploadFootnote) uploadFootnote.textContent = maxMb != null ? `Stored on phone · Max ${maxMb} MB for ${rt?.displayName || "runtime"}` : "Stored on phone · Size verified on phone";
  } else if (kind === "static" || kind === "node" || kind === "php") {
    if (uploadFolderPicker) uploadFolderPicker.hidden = false;
    if (uploadSinglePicker) uploadSinglePicker.hidden = true;
    if (uploadFolderCopy) {
      uploadFolderCopy.textContent = kind === "node"
        ? "Folder with package.json or server.js"
        : kind === "php"
          ? "Folder with index.php or artisan"
          : "Folder with index.html";
    }
    if (uploadFootnote) uploadFootnote.textContent = "Stored on phone · Max 128 KB per source file";
  } else {
    const exts = runnableV2.map(v2RuntimeExt).filter(Boolean);
    if (uploadFolderPicker) uploadFolderPicker.hidden = false;
    if (uploadSinglePicker) uploadSinglePicker.hidden = exts.length === 0;
    if (uploadSingleInput) uploadSingleInput.accept = exts.join(",") || ".py,.jar";
    if (uploadSingleTitle) uploadSingleTitle.textContent = "Or choose script / JAR";
    if (uploadSingleCopy) uploadSingleCopy.textContent = exts.length
      ? `Single ${exts.join(" or ")} file`
      : "No script/JAR runtime installed";
    if (uploadFolderCopy) uploadFolderCopy.textContent = "HTML, Node.js, or PHP project folder";
    if (uploadFootnote) uploadFootnote.textContent = "Stored on phone · 128 KB/source file (8 MB .py · 32 MB .jar)";
  }
}

function projectKindLabel(kind) {
  if (!kind) return "project";
  if (kind.startsWith("v2:")) {
    const rt = findV2Runtime(kind.slice(3));
    return rt ? rt.displayName : "v2 runtime";
  }
  const labels = { static: "Static website", node: "Node.js", php: "PHP" };
  return labels[kind] || kind;
}

function detectProjectKind(files) {
  const paths = files.map(file => projectPath(file).toLowerCase());
  const py = installedPythonRuntime();
  const jdk = installedOpenJdkRuntime();
  if (paths.some(path => path === "package.json" || path.endsWith("/package.json"))) {
    return isCoreRuntimeInstalled("node") ? "node" : null;
  }
  if (paths.some(path => path.endsWith(".php"))) {
    return isCoreRuntimeInstalled("php") ? "php" : null;
  }
  if (paths.some(path => path.endsWith(".jar"))) {
    return jdk ? `v2:${jdk.packageName}` : null;
  }
  if (paths.some(path => path.endsWith(".py"))) {
    return py ? `v2:${py.packageName}` : null;
  }
  if (paths.some(path => path === "index.html" || path.endsWith("/index.html"))) return "static";
  return null;
}

function pickV2EntryFile(files, runtime) {
  const ext = v2RuntimeExt(runtime);
  const matching = files.filter(file => projectPath(file).toLowerCase().endsWith(ext));
  if (!matching.length) return null;
  if (ext === ".py") {
    const preferred = ["main.py", "app.py", "server.py", "index.py", "run.py"];
    for (const candidate of preferred) {
      const found = matching.find(f => projectPath(f).toLowerCase() === candidate);
      if (found) return found;
    }
    const rootFile = matching.find(f => !projectPath(f).includes("/"));
    if (rootFile) return rootFile;
  } else if (ext === ".jar") {
    const rootJar = matching.find(f => !projectPath(f).includes("/"));
    if (rootJar) return rootJar;
  }
  return matching[0];
}

function selectedUploadFiles() {
  const single = Array.from(uploadSingleInput?.files || []);
  if (single.length) return single;
  return Array.from(uploadInput?.files || []);
}

async function uploadProject(button) {
  if (state.uploadActive) return;
  if (!state.online) { showNotice("Phone is disconnected. Click Reconnect first.", true); return; }
  const selectedKind = uploadKind?.value;
  const output = uploadState;
  const files = selectedUploadFiles();
  if (!files.length) { showNotice("Choose a folder or file first.", true); return; }
  const kind = selectedKind === "auto" ? detectProjectKind(files) : selectedKind;
  if (!kind) {
    const paths = files.map(f => projectPath(f).toLowerCase());
    if (paths.some(p => p.endsWith(".py")) && !installedPythonRuntime()) {
      showNotice("Python runtime is not installed on this phone. Install Python from Linkora Marketplace first.", true);
      return;
    }
    if (paths.some(p => p.endsWith(".jar")) && !installedOpenJdkRuntime()) {
      showNotice("OpenJDK runtime is not installed on this phone. Install OpenJDK from Linkora Marketplace first.", true);
      return;
    }
    if (paths.some(p => p === "package.json" || p.endsWith("/package.json")) && !isCoreRuntimeInstalled("node")) {
      showNotice("Node.js runtime is not installed on this phone. Install Node.js on your phone first.", true);
      return;
    }
    if (paths.some(p => p.endsWith(".php")) && !isCoreRuntimeInstalled("php")) {
      showNotice("PHP runtime is not installed on this phone. Install PHP on your phone first.", true);
      return;
    }
    showNotice("Linkora could not detect this project type. Choose an installed project type from the dropdown.", true);
    return;
  }
  state.uploadActive = true;
  state.uploadCancelRequested = false;
  if (kind.startsWith("v2:")) {
    const pkg = kind.slice(3);
    const runtime = findV2Runtime(pkg);
    if (!runtime) {
      state.uploadActive = false;
      showNotice("The selected runtime is no longer installed on this phone.", true);
      return;
    }
    const entryFile = pickV2EntryFile(files, runtime);
    const ext = v2RuntimeExt(runtime);
    if (!entryFile) {
      state.uploadActive = false;
      output.textContent = `Invalid file type: select a ${ext} file for ${runtime.displayName}.`;
      showNotice(`No ${ext} file was found in your selection for ${runtime.displayName}.`, true);
      return;
    }
    const maxV2Bytes = v2RuntimeMaxBytes(runtime);
    if (maxV2Bytes != null && entryFile.size > maxV2Bytes) {
      state.uploadActive = false;
      const limitMb = Math.round(maxV2Bytes / (1024 * 1024));
      output.textContent = `${entryFile.name} exceeds the ${limitMb} MB limit for ${runtime.displayName} (${bytes(entryFile.size)}).`;
      showNotice(`${entryFile.name} exceeds the ${limitMb} MB limit for ${runtime.displayName}.`, true);
      return;
    }
    button.disabled = true;
    button.textContent = "Uploading…";
    uploadProgress.hidden = false;
    uploadProgress.max = entryFile.size || 1;
    uploadProgress.value = 0;
    try {
      output.textContent = `Uploading ${entryFile.name} to ${runtime.displayName}...`;
      const result = await uploadV2Artifact(pkg, entryFile, {
        autoStart: false,
        onProgress: (sent, total) => {
          if (state.uploadCancelRequested) throw new Error("Upload cancelled.");
          uploadProgress.value = sent;
          const pct = Math.min(100, Math.round((sent / total) * 100));
          output.textContent = `Uploading ${entryFile.name}: ${pct}%`;
        },
      });
      if (state.uploadCancelRequested) throw new Error("Upload cancelled.");
      uploadProgress.value = uploadProgress.max;
      output.textContent = `Uploaded ${entryFile.name} to ${runtime.displayName}.`;
      showNotice(result.message || `${entryFile.name} uploaded and ready to run.`);
      state.uploadDraft = false;
      await refresh(false);
      closeProjectDialog(false);
      showUploadComplete(kind, 1, result || {});
    } catch (error) {
      const cancelled = state.uploadCancelRequested || /cancel/i.test(error.message || "");
      output.textContent = cancelled ? "Upload cancelled. Choose files or click Retry upload." : (error.message || "Upload failed.");
      showNotice(cancelled ? "Upload cancelled." : (error.message || "The phone refused the upload."), !cancelled);
      button.textContent = "Retry upload";
    } finally {
      state.uploadActive = false;
      button.disabled = !selectedUploadFiles().length;
      if (uploadProgress.value >= uploadProgress.max) {
        uploadProgress.hidden = true;
        button.textContent = "Upload project";
      }
    }
    return;
  }
  const oversized = files.find(file => file.size > 128 * 1024);
  if (oversized) {
    state.uploadActive = false;
    output.textContent = `${oversized.name} (${bytes(oversized.size)}) exceeds the 128 KB per-file limit.`;
    showNotice(`${oversized.name} is larger than the 128 KB per-file limit.`, true);
    return;
  }
  button.disabled = true;
  button.textContent = "Uploading…";
  uploadProgress.hidden = false;
  uploadProgress.max = files.length;
  uploadProgress.value = 0;
  try {
    let completedUpload = null;
    for (let index = 0; index < files.length; index += 1) {
      if (state.uploadCancelRequested) throw new Error("Upload cancelled.");
      const file = files[index];
      const path = projectPath(file);
      output.textContent = `Uploading ${index + 1} of ${files.length}: ${path}`;
      completedUpload = await request("/api/projects/file", {
        method: "POST",
        headers: { "X-Linkora-Panel": "1", "Content-Type": "application/json" },
        body: JSON.stringify({
          kind,
          path,
          encoding: "base64",
          reset: index === 0,
          complete: index === files.length - 1,
          content: await fileBase64(file),
        }),
      });
      uploadProgress.value = index + 1;
    }
    output.textContent = `Uploaded ${files.length} file${files.length === 1 ? "" : "s"} to the Android phone.`;
    showNotice(completedUpload?.message || "Project upload complete and ready to start.");
    state.uploadDraft = false;
    await refresh(false);
    closeProjectDialog(false);
    showUploadComplete(kind, files.length, completedUpload || {});
  } catch (error) {
    const cancelled = state.uploadCancelRequested || /cancel/i.test(error.message || "");
    output.textContent = cancelled ? "Upload cancelled. You can retry or pick another folder." : (error.message || "Upload failed.");
    showNotice(cancelled ? "Upload cancelled." : (error.message || "The phone refused the upload."), !cancelled);
    button.textContent = "Retry upload";
  } finally {
    state.uploadActive = false;
    button.disabled = !selectedUploadFiles().length;
    if (uploadProgress.value >= uploadProgress.max) {
      uploadProgress.hidden = true;
      button.textContent = "Upload project";
    }
  }
}

function resetProjectDialog() {
  state.uploadCancelRequested = true;
  state.uploadActive = false;
  uploadInput.value = "";
  if (uploadSingleInput) uploadSingleInput.value = "";
  populateProjectKindOptions();
  uploadKind.value = "auto";
  updateUploadPickerForKind();
  uploadState.textContent = "No folder or file selected.";
  uploadProgress.hidden = true;
  uploadProgress.value = 0;
  uploadProjectButton.textContent = "Upload project";
  uploadProjectButton.disabled = true;
  state.uploadDraft = false;
}

function openProjectDialog() {
  resetProjectDialog();
  if (typeof projectDialog.showModal === "function") projectDialog.showModal();
  else projectDialog.setAttribute("open", "");
}

function closeProjectDialog(reset = true) {
  if (typeof projectDialog.close === "function") projectDialog.close();
  else projectDialog.removeAttribute("open");
  if (reset) resetProjectDialog();
}

document.querySelector("#nav").addEventListener("click", event => {
  const link = event.target.closest("a[data-view]");
  if (!link) return;
  if (link.dataset.view !== "projects") state.uploadDraft = false;
  state.view = link.dataset.view;
  render();
});
view.addEventListener("click", event => {
  const openProject = event.target.closest("[data-open-project-dialog]");
  if (openProject) { openProjectDialog(); return; }
  const run = event.target.closest("[data-run-project]");
  if (run) { runProject(run.dataset.runProject, run); return; }
  const rename = event.target.closest("[data-project-rename]");
  if (rename) { openRenameDialog(rename.dataset.projectRename); return; }
  const publishLoad = event.target.closest("[data-publish-load]");
  if (publishLoad) { loadPublishing(true); return; }
  const accountStart = event.target.closest("[data-account-start]");
  if (accountStart) { startPanelSignIn(accountStart); return; }
  const accountPoll = event.target.closest("[data-account-poll]");
  if (accountPoll) { pollPanelSignIn(accountPoll); return; }
  const accountSignOut = event.target.closest("[data-account-signout]");
  if (accountSignOut) { signOutPanel(accountSignOut); return; }
  const publishConnect = event.target.closest("[data-publish-connect]");
  if (publishConnect) { publishExisting(publishConnect.dataset.publishConnect, publishConnect); return; }
  const publishClaim = event.target.closest("[data-publish-claim]");
  if (publishClaim) { claimAndPublish(publishClaim); return; }
  const publishStop = event.target.closest("[data-publish-stop]");
  if (publishStop) { stopPublishing(publishStop); return; }
  const activate = event.target.closest("[data-activate-project]");
  if (activate) { activateProject(activate.dataset.activateProject, activate); return; }
  const copyDatabase = event.target.closest("[data-copy-php-database]");
  if (copyDatabase) { copyText(phpMariaDbSnippet, copyDatabase); return; }
  const databaseRefresh = event.target.closest("[data-database-refresh]");
  if (databaseRefresh) { loadDatabaseTables(true); return; }
  const databaseTable = event.target.closest("[data-database-table]");
  if (databaseTable) { openDatabaseTable(databaseTable.dataset.databaseTable, databaseTable); return; }
  const openSqlite = event.target.closest("[data-open-project-sqlite]");
  if (openSqlite) { openProjectSqlite(openSqlite.dataset.openProjectSqlite); return; }
  const engineButton = event.target.closest("[data-database-engine]");
  if (engineButton) {
    const requested = engineButton.dataset.databaseEngine;
    state.databaseEngine = requested === "sqlite"
      ? "sqlite"
      : (requested === "postgresql" ? "postgresql" : (requested === "valkey" ? "valkey" : "mariadb"));
    render();
    if (state.databaseEngine === "sqlite") loadSqliteDatabases(true);
    else if (state.databaseEngine === "postgresql") loadPostgresTables(true);
    else if (state.databaseEngine === "valkey") {
      if (databaseProviderAvailability().valkey.runtime?.running) loadValkeyKeys(true);
    }
    else loadDatabaseTables();
    return;
  }
  const openPostgresDb = event.target.closest("[data-open-postgres-db]");
  if (openPostgresDb) {
    state.databaseEngine = "postgresql";
    location.hash = "#database";
    return;
  }
  const openValkeyDb = event.target.closest("[data-open-valkey-db]");
  if (openValkeyDb) {
    state.databaseEngine = "valkey";
    location.hash = "#database";
    if (databaseProviderAvailability().valkey.runtime?.running) loadValkeyKeys(false);
    return;
  }
  const valkeyAction = event.target.closest("[data-valkey-action]");
  if (valkeyAction) { runValkeyServerAction(valkeyAction.dataset.valkeyAction); return; }
  const valkeyRefresh = event.target.closest("[data-valkey-refresh]");
  if (valkeyRefresh) { loadValkeyKeys(true); return; }
  const valkeySelectKey = event.target.closest("[data-valkey-select-key]");
  if (valkeySelectKey) { inspectValkeyKey(valkeySelectKey.dataset.valkeySelectKey); return; }
  const valkeySet = event.target.closest("[data-valkey-set]");
  if (valkeySet) { saveValkeyKey(); return; }
  const valkeyDelete = event.target.closest("[data-valkey-delete]");
  if (valkeyDelete) { deleteValkeyKey(valkeyDelete.dataset.valkeyDelete); return; }
  const valkeyPreset = event.target.closest("[data-valkey-preset]");
  if (valkeyPreset) { runValkeyCommand(valkeyPreset.dataset.valkeyPreset); return; }
  const valkeyRunCmd = event.target.closest("[data-valkey-run-cmd]");
  if (valkeyRunCmd) { runValkeyCommand(); return; }
  const valkeyLogs = event.target.closest("[data-valkey-logs]");
  if (valkeyLogs) { loadValkeyLogs(); return; }
  const nginxAction = event.target.closest("[data-nginx-action]");
  if (nginxAction) { runNginxAction(nginxAction.dataset.nginxAction); return; }
  const nginxSaveSettings = event.target.closest("[data-nginx-save-settings]");
  if (nginxSaveSettings) { saveNginxSettings(); return; }
  const nginxTest = event.target.closest("[data-nginx-test]");
  if (nginxTest) { testNginxConfig(); return; }
  const nginxToggleConfig = event.target.closest("[data-nginx-toggle-config]");
  if (nginxToggleConfig) { toggleNginxConfig(); return; }
  const nginxSaveConfig = event.target.closest("[data-nginx-save-config]");
  if (nginxSaveConfig) { saveNginxConfig(); return; }
  const nginxResetConfig = event.target.closest("[data-nginx-reset-config]");
  if (nginxResetConfig) { resetNginxConfig(); return; }
  const nginxLogs = event.target.closest("[data-nginx-logs]");
  if (nginxLogs) { loadNginxLogs(); return; }
  const v3Action = event.target.closest("[data-v3-action]");
  if (v3Action) { runModularAction(v3Action.dataset.v3Id, v3Action.dataset.v3Action); return; }
  const v3SaveSettings = event.target.closest("[data-v3-save-settings]");
  if (v3SaveSettings) { saveModularSettings(v3SaveSettings.dataset.v3SaveSettings); return; }
  const v3Invoke = event.target.closest("[data-v3-invoke-action]");
  if (v3Invoke) { invokeModularAction(v3Invoke.dataset.v3InvokeId, v3Invoke.dataset.v3InvokeAction); return; }
  const v3Logs = event.target.closest("[data-v3-logs]");
  if (v3Logs) { loadModularLogs(v3Logs.dataset.v3Logs); return; }
  const v2RunArtifact = event.target.closest("[data-v2-run-artifact]");
  if (v2RunArtifact) {
    runV2StoredArtifact(v2RunArtifact.dataset.v2Pkg, v2RunArtifact.dataset.v2RunArtifact);
    return;
  }
  const v2Refresh = event.target.closest("[data-v2-refresh-pkg]");
  if (v2Refresh) {
    refresh(false).then(() => loadV2ProjectDetails(v2Refresh.dataset.v2RefreshPkg, true));
    return;
  }
  const v2Button = event.target.closest("[data-v2-action]");
  if (v2Button) {
    runV2RuntimeAction(v2Button.dataset.v2Pkg, v2Button.dataset.v2Action);
    return;
  }
  const pgAction = event.target.closest("[data-pg-action]");
  if (pgAction) { runPostgresServerAction(pgAction.dataset.pgAction); return; }
  const pgRefresh = event.target.closest("[data-pg-refresh]");
  if (pgRefresh) { loadPostgresTables(true); return; }
  const pgTable = event.target.closest("[data-pg-table-name]");
  if (pgTable) { openPostgresTable(pgTable.dataset.pgTableSchema || "public", pgTable.dataset.pgTableName); return; }
  const pgPreset = event.target.closest("[data-pg-preset]");
  if (pgPreset) { runPostgresSql(pgPreset.dataset.pgPreset); return; }
  const pgRun = event.target.closest("[data-pg-run]");
  if (pgRun) { runPostgresSql(); return; }
  const pgLogs = event.target.closest("[data-pg-logs]");
  if (pgLogs) { loadPostgresLogs(); return; }
  const sqliteRefresh = event.target.closest("[data-sqlite-refresh]");
  if (sqliteRefresh) { loadSqliteDatabases(true); return; }
  const sqliteCancel = event.target.closest("[data-sqlite-cancel]");
  if (sqliteCancel) { cancelSqliteOperation(); return; }
  const sqliteCreate = event.target.closest("[data-sqlite-create]");
  if (sqliteCreate) { createSqliteDatabase(); return; }
  const sqliteDb = event.target.closest("[data-sqlite-db]");
  if (sqliteDb) { selectSqliteDatabase(sqliteDb.dataset.sqliteDb); return; }
  const sqliteTable = event.target.closest("[data-sqlite-table]");
  if (sqliteTable) { openSqliteTable(sqliteTable.dataset.sqliteTable); return; }
  const sqliteToggleWrite = event.target.closest("[data-sqlite-toggle-write]");
  if (sqliteToggleWrite) { toggleSqliteWriteMode(); return; }
  const sqliteRun = event.target.closest("[data-sqlite-run]");
  if (sqliteRun) { runSqliteQuery(); return; }
  const panelPairSubmit = event.target.closest("[data-panel-pair-submit]");
  if (panelPairSubmit) { pairPanelBrowser(); return; }
  const panelAuthRecheck = event.target.closest("[data-panel-auth-recheck]");
  if (panelAuthRecheck) { checkPanelAuth().then(ok => { if (ok) refresh(true); else render(); }); return; }
  const panelLogout = event.target.closest("[data-panel-logout]");
  if (panelLogout) { logoutPanelBrowser(); return; }
  const sqliteRestore = event.target.closest("[data-sqlite-restore-backup]");
  if (sqliteRestore) { restoreSqliteBackup(sqliteRestore.dataset.sqliteRestoreBackup); return; }
  const button = event.target.closest("[data-action]");
  if (button) runAction(button.dataset.action, button);
});
view.addEventListener("change", event => {
  if (event.target.matches("[data-database-import]")) {
    importDatabase(event.target);
    return;
  }
  if (event.target.matches("[data-sqlite-import]")) {
    importSqlite(event.target);
    return;
  }
  if (event.target.matches("[data-sqlite-project]")) {
    loadSqliteDatabases(true, event.target.value);
    return;
  }
  if (event.target.matches("[data-v2-upload-pkg]")) {
    uploadV2FromProjectPage(event.target.dataset.v2UploadPkg, event.target);
    return;
  }
  return;
});
uploadInput.addEventListener("change", event => {
  state.uploadDraft = true;
  if (uploadSingleInput) uploadSingleInput.value = "";
  const files = Array.from(event.target.files || []);
  const output = uploadState;
  if (!files.length) {
    output.textContent = "No folder or file selected.";
    uploadProjectButton.disabled = true;
    return;
  }
  const root = (files[0].webkitRelativePath || "Selected folder").split("/")[0];
  const detected = detectProjectKind(files);
  output.textContent = detected
    ? `${root}: ${files.length} file${files.length === 1 ? "" : "s"}. Detected ${projectKindLabel(detected)} project.`
    : `${root}: ${files.length} file${files.length === 1 ? "" : "s"}. Choose the project type.`;
  uploadProjectButton.disabled = false;
});
if (uploadSingleInput) {
  uploadSingleInput.addEventListener("change", event => {
    state.uploadDraft = true;
    uploadInput.value = "";
    const files = Array.from(event.target.files || []);
    const output = uploadState;
    if (!files.length) {
      output.textContent = "No folder or file selected.";
      uploadProjectButton.disabled = true;
      return;
    }
    const file = files[0];
    const detected = detectProjectKind(files);
    if (detected && uploadKind.value === "auto") {
      output.textContent = `${file.name} (${bytes(file.size)}). Detected ${projectKindLabel(detected)}.`;
    } else if (uploadKind.value !== "auto") {
      output.textContent = `${file.name} (${bytes(file.size)}) for ${projectKindLabel(uploadKind.value)}.`;
    } else {
      output.textContent = `${file.name} (${bytes(file.size)}). Choose the project type.`;
    }
    uploadProjectButton.disabled = false;
  });
}
uploadKind.addEventListener("change", () => {
  state.uploadDraft = true;
  updateUploadPickerForKind();
});
uploadProjectButton.addEventListener("click", () => uploadProject(uploadProjectButton));
projectDialog.querySelectorAll("[data-project-dialog-close]").forEach(button => button.addEventListener("click", () => closeProjectDialog()));
view.addEventListener("input", event => {
  if (event.target.matches("[data-projects-search]")) {
    const pos = event.target.selectionStart;
    state.projectsUi.search = event.target.value;
    render();
    const input = view.querySelector("[data-projects-search]");
    if (input) { input.focus(); try { input.setSelectionRange(pos, pos); } catch (_) {} }
    return;
  }
  if (event.target.matches("[data-runtimes-search]")) {
    const pos = event.target.selectionStart;
    state.runtimesUi.search = event.target.value;
    render();
    const input = view.querySelector("[data-runtimes-search]");
    if (input) { input.focus(); try { input.setSelectionRange(pos, pos); } catch (_) {} }
    return;
  }
  if (event.target.matches("[data-logs-search]")) {
    const pos = event.target.selectionStart;
    state.logsUi.search = event.target.value;
    render();
    const input = view.querySelector("[data-logs-search]");
    if (input) { input.focus(); try { input.setSelectionRange(pos, pos); } catch (_) {} }
    return;
  }
  if (event.target.matches("[data-panel-pair-code]")) {
    state.panelAuth.codeDraft = event.target.value;
    return;
  }
  if (event.target.matches("[data-panel-pair-name]")) {
    state.panelAuth.nameDraft = event.target.value;
    return;
  }
  if (event.target.matches("[data-sqlite-new-name]")) {
    state.sqlite.newDbName = event.target.value;
    return;
  }
  if (event.target.matches("[data-sqlite-sql]")) {
    state.sqlite.sql = event.target.value;
    return;
  }
  if (event.target.matches("[data-pg-sql]")) {
    state.postgres.sql = event.target.value;
    return;
  }
  if (event.target.matches("[data-valkey-search]")) {
    state.valkey.search = event.target.value;
    const query = event.target.value.trim().toLowerCase();
    view.querySelectorAll("[data-valkey-select-key]").forEach(button => {
      button.hidden = !!query && !button.dataset.valkeySelectKey.toLowerCase().includes(query);
    });
    return;
  }
  if (event.target.matches("[data-valkey-key]")) {
    state.valkey.newKey = event.target.value;
    return;
  }
  if (event.target.matches("[data-valkey-value]")) {
    state.valkey.newValue = event.target.value;
    return;
  }
  if (event.target.matches("[data-valkey-ttl]")) {
    state.valkey.newTtl = event.target.value;
    return;
  }
  if (event.target.matches("[data-valkey-cmd]")) {
    state.valkey.cmd = event.target.value;
    return;
  }
  if (event.target.matches("[data-nginx-listen-port]")) {
    state.nginx.listenPort = event.target.value;
    return;
  }
  if (event.target.matches("[data-nginx-upstream-port]")) {
    state.nginx.upstreamPort = event.target.value;
    return;
  }
  if (event.target.matches("[data-nginx-config]")) {
    state.nginx.config = event.target.value;
    return;
  }
  if (event.target.matches("[data-v3-setting-key]") && event.target.dataset.v3SettingType !== "bool") {
    const id = event.target.dataset.v3SettingId;
    const key = event.target.dataset.v3SettingKey;
    if (id && key) {
      if (!state.modular.draftsById[id]) state.modular.draftsById[id] = {};
      state.modular.draftsById[id][key] = event.target.value;
    }
    return;
  }
  if (event.target.matches("[data-v2-args-pkg]")) {
    state.v2.argsByPkg[event.target.dataset.v2ArgsPkg] = event.target.value;
    return;
  }
  if (event.target.matches("[data-sqlite-search]")) {
    const query = event.target.value.trim().toLowerCase();
    view.querySelectorAll("[data-sqlite-table]").forEach(button => {
      button.hidden = !!query && !button.dataset.sqliteTable.toLowerCase().includes(query);
    });
    return;
  }
  if (!event.target.matches("[data-database-search]")) return;
  const query = event.target.value.trim().toLowerCase();
  view.querySelectorAll("[data-database-table]").forEach(button => {
    button.hidden = !!query && !button.dataset.databaseTable.toLowerCase().includes(query);
  });
});
view.addEventListener("change", event => {
  if (event.target.matches("[data-panel-tls-verified]")) {
    state.panelAuth.tlsVerified = !!event.target.checked;
    if (state.panelAuth.tlsVerified) state.panelAuth.error = null;
    render();
    return;
  }
  if (event.target.matches("[data-nginx-mode]")) {
    state.nginx.mode = event.target.value === "static" ? "static" : "proxy";
    render();
    return;
  }
  if (event.target.matches("[data-nginx-lan]")) {
    state.nginx.lanAccess = !!event.target.checked;
    return;
  }
  if (event.target.matches("[data-v3-setting-key]")) {
    const id = event.target.dataset.v3SettingId;
    const key = event.target.dataset.v3SettingKey;
    if (id && key) {
      if (!state.modular.draftsById[id]) state.modular.draftsById[id] = {};
      state.modular.draftsById[id][key] = event.target.dataset.v3SettingType === "bool"
        ? (event.target.checked ? "true" : "false")
        : event.target.value;
    }
    return;
  }
  if (event.target.matches("[data-logs-source]")) {
    state.logsUi.source = event.target.value || "all";
    render();
  }
});
document.querySelector("#refresh").addEventListener("click", async () => {
  await refresh(false);
  if (!state.panelAuth.authenticated) return;
  if (state.view === "runtimes") {
    const ng = (state.data.runtimes?.runtimes || []).find(r => r.id === "nginx" && r.installState === "installed");
    if (ng) await loadNginxStatus(true);
    const hasV3 = (state.data.runtimes?.runtimes || []).some(r => r.protocol === 3 && r.installState !== "not_installed");
    if (hasV3) await loadModularCatalog(true);
  }
  if (state.view === "project") {
    if (state.projectKind && state.projectKind.startsWith("v2:")) {
      await loadV2ProjectDetails(state.projectKind.slice(3), true);
    } else {
      await loadPublishing(true);
    }
  }
  if (state.view === "database") {
    if (state.databaseEngine === "sqlite") await loadSqliteDatabases(true);
    else if (state.databaseEngine === "postgresql") await loadPostgresTables(true);
    else await loadDatabaseTables(true);
  }
});
document.querySelector("#menu").addEventListener("click", () => document.body.classList.toggle("menu-open"));
if (themeSwitcher) {
  themeSwitcher.addEventListener("click", event => {
    const btn = event.target.closest("[data-theme-mode]");
    if (!btn) return;
    applyTheme(btn.dataset.themeMode, true);
  });
}
const followSystemTheme = () => {
  if (readThemeMode() === "system") applyTheme("system", false);
};
if (typeof systemTheme.addEventListener === "function") systemTheme.addEventListener("change", followSystemTheme);
else if (typeof systemTheme.addListener === "function") systemTheme.addListener(followSystemTheme);

view.addEventListener("click", event => {
  const projFilter = event.target.closest("[data-projects-filter]");
  if (projFilter) {
    state.projectsUi.filter = projFilter.dataset.projectsFilter || "all";
    render();
    return;
  }
  const projToggle = event.target.closest("[data-projects-toggle-view]");
  if (projToggle) {
    state.projectsUi.compact = !state.projectsUi.compact;
    render();
    return;
  }
  const procSort = event.target.closest("[data-process-sort]");
  if (procSort) {
    const key = procSort.dataset.processSort;
    if (state.processesUi.sortKey === key) {
      state.processesUi.sortDir = state.processesUi.sortDir === "asc" ? "desc" : "asc";
    } else {
      state.processesUi.sortKey = key;
      state.processesUi.sortDir = key === "pid" ? "asc" : "desc";
    }
    render();
    return;
  }
  const copyTextBtn = event.target.closest("[data-copy-text]");
  if (copyTextBtn) {
    const text = copyTextBtn.getAttribute("data-copy-text") || "";
    copyText(text, copyTextBtn);
    return;
  }
  const logsPauseBtn = event.target.closest("[data-logs-pause]");
  if (logsPauseBtn) {
    if (state.logsUi.pausedLines != null) {
      state.logsUi.pausedLines = null;
    } else {
      state.logsUi.pausedLines = [...(state.data.logs?.lines || [])];
    }
    render();
    return;
  }
  const reconnectBtn = event.target.closest("[data-panel-reconnect]");
  if (reconnectBtn) {
    refresh(false);
    return;
  }
  const copyBtn = event.target.closest("[data-console-copy]");
  if (copyBtn) {
    const key = copyBtn.getAttribute("data-console-copy");
    const box = view.querySelector(`[data-console-box="${CSS.escape(key)}"]`);
    const text = box ? box.innerText : "";
    if (!text || text === "No output yet." || text === "No logs yet.") {
      showNotice("No output to copy.");
      return;
    }
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(
        () => showNotice("Output copied."),
        () => showNotice("Could not access clipboard.", true),
      );
    } else {
      showNotice("Clipboard unavailable.", true);
    }
    return;
  }
  const clearBtn = event.target.closest("[data-console-clear]");
  if (clearBtn) {
    const key = clearBtn.getAttribute("data-console-clear");
    state.console.clearedKeys[key] = true;
    render();
    return;
  }
});

view.addEventListener("change", event => {
  const followBox = event.target.closest("[data-console-follow]");
  if (followBox) {
    state.console.follow = !!followBox.checked;
    if (state.console.follow) {
      view.querySelectorAll("[data-console-box]").forEach(el => {
        el.scrollTop = el.scrollHeight;
      });
    }
  }
});

document.querySelector("#refresh").addEventListener("click", () => {
  state.console.clearedKeys = {};
  state.logsUi.pausedLines = null;
  render();
});
document.addEventListener("click", event => {
  if (!document.body.classList.contains("menu-open")) return;
  if (event.target.closest(".sidebar") || event.target.closest("#menu")) return;
  document.body.classList.remove("menu-open");
});
uploadDialogStart.addEventListener("click", startUploadedProject);
uploadDialog.querySelector("[data-modal-close]").addEventListener("click", closeUploadDialog);
uploadDialog.querySelector("[data-modal-project]").addEventListener("click", openUploadedProject);
renameSave.addEventListener("click", saveProjectName);
renameDialog.querySelectorAll("[data-rename-close]").forEach(button => button.addEventListener("click", closeRenameDialog));
renameInput.addEventListener("keydown", event => {
  if (event.key === "Enter") {
    event.preventDefault();
    saveProjectName();
  }
});
function applyRoute() {
  const route = location.hash.slice(1) || "overview";
  if (route.startsWith("project/")) {
    state.view = "project";
    state.projectKind = decodeURIComponent(route.slice("project/".length));
  } else {
    state.view = renderers[route] && route !== "project" ? route : "overview";
    state.projectKind = null;
  }
  if (state.view !== "projects") state.uploadDraft = false;
  render();
  if (!state.panelAuth.authenticated) return;
  if (state.view === "project") {
    if (state.projectKind && state.projectKind.startsWith("v2:")) {
      loadV2ProjectDetails(state.projectKind.slice(3), false);
    } else {
      loadPublishing();
    }
  }
  if (state.view === "runtimes") {
    if (!state.nginx.synced) {
      const ng = (state.data.runtimes?.runtimes || []).find(r => r.id === "nginx" && r.installState === "installed");
      if (ng) loadNginxStatus(true);
    }
    if (!state.modular.synced) {
      const hasV3 = (state.data.runtimes?.runtimes || []).some(r => r.protocol === 3 && r.installState !== "not_installed");
      if (hasV3) loadModularCatalog(true);
    }
  }
  if (state.view === "database") {
    if (state.databaseEngine === "sqlite") loadSqliteDatabases(true);
    else if (state.databaseEngine === "postgresql") loadPostgresTables(true);
    else loadDatabaseTables();
  }
}
window.addEventListener("hashchange", applyRoute);
applyRoute();
refresh(true);
setInterval(() => { if (!document.hidden && !state.loading && state.panelAuth.authenticated) refresh(false); }, 15000);
