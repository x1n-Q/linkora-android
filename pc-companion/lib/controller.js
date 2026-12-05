// Controller for Linkora Panel: holds the paired identity in memory,
// reads the phone's read-only endpoints, and maps phone transport errors to UI state.
//
// Nothing secret is written to disk. The pairing survives only while this
// process runs; stopping the panel forgets the device secret on purpose.

import { ACTIONS, PATHS, ProtocolError } from './protocol.js';
import { PhoneEndpoint } from './transport.js';
import { pair as pairWithPhone } from './pairing.js';
import { detectSimulation } from './panel-renderer.js';
import { State, classifyError } from './ui.js';

const OPTIONAL_UNSUPPORTED_CODES = new Set(['transport_not_found', 'transport_status_404']);
const VALID_LOG_SOURCE = /^[a-z0-9_-]{1,24}$/;

export function createController({ name = 'pc-panel', now = () => Date.now() } = {}) {
  let identity = null;
  let endpoint = null;
  let state = State.UNPAIRED;
  let message = 'Pair with the Android phone host to open Linkora Panel.';
  let report = null;
  let lastAction = null;
  let phoneHost = '';
  let phonePort = 47824;
  let logSource = 'all';
  let logLimit = 80;

  function snapshot() {
    const provenance = detectSimulation({ report });
    return {
      state,
      message,
      name,
      hostRole: 'android-phone',
      phoneHost,
      phonePort,
      phone: endpoint ? endpoint.label : '',
      // Never the device secret: only the identifiers the operator needs.
      paired: Boolean(identity),
      clientId: identity ? identity.clientId : null,
      sessionId: identity ? identity.sessionId : null,
      simulated: provenance.simulated,
      provenance: provenance.provenance,
      logSource,
      logLimit,
      report,
      lastAction,
    };
  }

  function forget(reason, nextState) {
    identity = null;
    report = null;
    state = nextState;
    message = reason;
  }

  /**
   * Maps a transport failure onto the page state. Terminal phone decisions
   * (disabled, revoked, expired) drop the in-memory pairing immediately.
   * Capability denials remain connected because the PC can still inspect
   * read-only phone views.
   */
  function applyFailure(error) {
    const code = error instanceof ProtocolError ? error.code : 'transport_unreachable';
    if (code === 'transport_capability_denied') {
      state = State.CONNECTED;
      message = 'Connected (read-only): this PC is not authorized for server management.';
      return code;
    }
    const nextState = classifyError(code);
    if (code === 'transport_disabled') {
      forget('PC Control was turned off on the phone. Pair again once it is enabled.', State.REVOKED);
    } else if (nextState === State.REVOKED) {
      forget('This PC was revoked on the phone. Pair again to reconnect.', State.REVOKED);
    } else if (nextState === State.EXPIRED) {
      forget('The phone session expired. Pair again from the phone screen.', State.EXPIRED);
    } else {
      state = State.DISCONNECTED;
      message = `Phone unreachable or refused the request (${code}).`;
    }
    return code;
  }

  async function readOptional(path, query = '') {
    try {
      return await endpoint.read(path, { ...identity, query, now: now() });
    } catch (error) {
      if (error instanceof ProtocolError && OPTIONAL_UNSUPPORTED_CODES.has(error.code)) {
        return null;
      }
      throw error;
    }
  }

  return {
    snapshot,

    disconnect() {
      identity = null;
      endpoint = null;
      report = null;
      lastAction = null;
      state = State.UNPAIRED;
      message = 'Disconnected from phone. Pair again when ready.';
      return snapshot();
    },

    async pair({ phone, port, code, name: pcName }) {
      phoneHost = String(phone || '').trim();
      phonePort = Number(port) || 47824;
      if (!/^\d{1,3}(\.\d{1,3}){3}$/.test(phoneHost)) {
        throw Object.assign(new Error('Enter the phone LAN address shown on the phone screen.'), {
          code: 'phone_address_invalid',
        });
      }
      const candidate = new PhoneEndpoint(phoneHost, phonePort);
      state = State.PAIRING;
      message = `Pairing with ${candidate.label}…`;
      let paired;
      try {
        paired = await pairWithPhone({
          endpoint: candidate,
          code,
          name: pcName || name,
          now: now(),
        });
      } catch (error) {
        // A refused or unreachable pairing must not leave the page "pairing".
        identity = null;
        endpoint = null;
        state = State.DISCONNECTED;
        message = `Pairing failed: ${error.message}`;
        throw error;
      }
      identity = paired;
      endpoint = candidate;
      state = State.CONNECTED;
      message = `Paired with ${candidate.label}.`;
      await this.refresh();
      return snapshot();
    },

    async refresh(options = {}) {
      if (typeof options.source === 'string') {
        const clean = options.source.trim().toLowerCase();
        logSource = clean === 'all' || VALID_LOG_SOURCE.test(clean) ? clean : 'all';
      }
      if (options.limit !== undefined) {
        const parsed = Number(options.limit);
        if (Number.isInteger(parsed) && parsed >= 1 && parsed <= 80) {
          logLimit = parsed;
        }
      }
      if (!identity || !endpoint) {
        if (state === State.REVOKED || state === State.EXPIRED) {
          // Keep the terminal notice until the user pairs again.
          return snapshot();
        }
        state = State.UNPAIRED;
        message = 'Pair with the Android phone host to open Linkora Panel.';
        return snapshot();
      }
      try {
        const logsQuery = new URLSearchParams({
          limit: String(logLimit),
          ...(logSource && logSource !== 'all' ? { source: logSource } : {}),
        }).toString();
        const [
          projects,
          runtime,
          logs,
          database,
          status,
          overview,
          processes,
          storage,
          network,
          events,
          devices,
          settings,
        ] = await Promise.all([
          endpoint.read(PATHS.projects, { ...identity, now: now() }),
          endpoint.read(PATHS.runtime, { ...identity, now: now() }),
          endpoint.read(PATHS.logs, { ...identity, query: logsQuery, now: now() }),
          endpoint.read(PATHS.database, { ...identity, now: now() }),
          endpoint.read(PATHS.status, { ...identity, now: now() }),
          readOptional(PATHS.overview),
          readOptional(PATHS.processes),
          readOptional(PATHS.storage),
          readOptional(PATHS.network),
          readOptional(PATHS.events, 'limit=50'),
          readOptional(PATHS.devices),
          readOptional(PATHS.settings),
        ]);
        report = {
          at: new Date(now()).toLocaleTimeString(),
          status,
          overview,
          project: projects,
          runtime,
          processes,
          storage,
          network,
          logs,
          events,
          database,
          devices,
          settings,
        };
        const provenance = detectSimulation({ report });
        state = State.CONNECTED;
        message = provenance.simulated
          ? `Connected to ${endpoint.label} (simulated test fixture — not a real phone).`
          : `Connected to ${endpoint.label}.`;
      } catch (error) {
        applyFailure(error);
      }
      return snapshot();
    },

    /**
     * Runs one allow-listed management command. The PC can only name an action
     * from the fixed list; the phone enforces capabilities and owns execution.
     */
    async command(action) {
      if (!identity || !endpoint) {
        throw Object.assign(new Error('Pair with the phone before managing it.'), {
          code: 'not_paired',
        });
      }
      const path = ACTIONS[action];
      if (!path) {
        throw Object.assign(new Error('That management action is not allowed.'), {
          code: 'action_not_allowed',
        });
      }
      let terminal = false;
      let capabilityRefused = false;
      try {
        const payload = await endpoint.command(path, { ...identity, now: now() });
        lastAction = {
          action,
          accepted: payload.accepted !== false,
          runtime: String(payload.runtime || ''),
          message: String(payload.message || ''),
          at: new Date(now()).toLocaleTimeString(),
        };
      } catch (error) {
        const code = applyFailure(error);
        capabilityRefused = code === 'transport_capability_denied';
        terminal = code === 'transport_disabled' || !identity;
        lastAction = {
          action,
          accepted: false,
          runtime: '',
          message: error.message,
          at: new Date(now()).toLocaleTimeString(),
        };
      }
      if (!terminal) {
        await this.refresh();
        if (capabilityRefused && state === State.CONNECTED) {
          const provenance = detectSimulation({ report });
          message = provenance.simulated
            ? 'Connected to simulated test fixture (read-only): this PC is not authorized for server management.'
            : 'Connected (read-only): this PC is not authorized for server management.';
        }
      }
      return snapshot();
    },
  };
}
