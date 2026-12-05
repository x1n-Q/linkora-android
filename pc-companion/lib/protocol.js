// Wire protocol of the local-only Linkora PC Control transport (pct/1).
//
// This module is the PC side of the contract implemented by
// pc-control-contract/src/main/java/top/linkora/pccontrol/contract/transport.
// Any change to tags, field order or KDF inputs must be made on both sides and
// is pinned by the golden vectors in test/golden-vectors.json.

import crypto from 'node:crypto';

export const ENVELOPE_HEADER = 'pct/1';
export const REQUEST_HEADER = 'x-linkora-request';
export const DEFAULT_PORT = 47824;
export const DISCOVERY_PORT = 47823;
export const DISCOVERY_REQUEST = 'LINKORA-PC-DISCOVER/1';
export const DISCOVERY_RESPONSE = 'LINKORA-PC-HERE/1';

export const PAIR_REQUEST_KIND = 'pair';
export const PAIR_ACK_KIND = 'pairAck';
export const PAIR_PATH = '/v1/pair';

export const PAIR_PROTOCOL_TAG = 'pct/pair/1';
export const PAIR_ACK_TAG = 'pct/pairAck/1';
export const PAIR_KEY_TAG = 'linkora-pc-pairing-v1';
export const SESSION_DERIVATION_TAG = 'linkora-pc-session-v1';

export const PROOF_TAG = 'pct/req/1';
export const RESPONSE_KEY_TAG = 'pct/resp-key/1';
export const RESPONSE_IV_TAG = 'pct/resp-iv/1';
export const RESPONSE_PROOF_TAG = 'pct/resp/1';

export const SESSION_ID_CHARS = 22;
export const CLOCK_SKEW_MS = 60_000;
export const MAX_RESPONSE_BYTES = 49_152;

export const PATHS = {
  status: '/v1/status',
  overview: '/v1/overview',
  projects: '/v1/projects',
  runtime: '/v1/runtime',
  processes: '/v1/processes',
  storage: '/v1/storage',
  network: '/v1/network',
  logs: '/v1/logs',
  events: '/v1/events',
  database: '/v1/database',
  devices: '/v1/devices',
  settings: '/v1/settings',
  serverStart: '/v1/server/start',
  serverStop: '/v1/server/stop',
  serverRestart: '/v1/server/restart',
  databaseStart: '/v1/database/start',
  databaseStop: '/v1/database/stop',
};

/** Capability the phone advertises when it accepts management commands. */
export const MANAGE_CAPABILITY = 'servers.manage';

/** The only actions this companion can ask the phone for. */
export const ACTIONS = {
  'server.start': PATHS.serverStart,
  'server.stop': PATHS.serverStop,
  'server.restart': PATHS.serverRestart,
  'database.start': PATHS.databaseStart,
  'database.stop': PATHS.databaseStop,
};

export class ProtocolError extends Error {
  constructor(message, code = 'transport_malformed') {
    super(message);
    this.name = 'ProtocolError';
    this.code = code;
  }
}

export function base64url(buffer) {
  return Buffer.from(buffer).toString('base64url');
}

export function fromBase64url(value) {
  try {
    return Buffer.from(value, 'base64url');
  } catch {
    throw new ProtocolError('Value is not valid base64url.');
  }
}

export function hmac(key, message) {
  return crypto.createHmac('sha256', key).update(message).digest();
}

export function sha256Hex(value) {
  return crypto.createHash('sha256').update(value).digest('hex');
}

/** pct/1 envelope: header line then one `key=value` per line. */
export function encodeEnvelope(fields) {
  const lines = [ENVELOPE_HEADER];
  for (const [key, value] of Object.entries(fields)) {
    if (value === undefined || value === null) continue;
    if (String(value).includes('\n')) throw new ProtocolError('Envelope field contains a newline.');
    lines.push(`${key}=${value}`);
  }
  return lines.join('\n');
}

export function decodeEnvelope(payload) {
  const text = String(payload).trimEnd();
  const lines = text.split('\n');
  if (lines[0] !== ENVELOPE_HEADER) throw new ProtocolError('Unsupported envelope format.');
  const fields = {};
  for (const line of lines.slice(1)) {
    const separator = line.indexOf('=');
    if (separator <= 0) throw new ProtocolError('Envelope contains a malformed field.');
    const key = line.slice(0, separator);
    if (key in fields) throw new ProtocolError('Envelope contains a duplicate field.');
    fields[key] = line.slice(separator + 1);
  }
  return fields;
}

export function requireField(fields, key) {
  const value = fields[key];
  if (value === undefined) throw new ProtocolError(`Missing field "${key}".`);
  return value;
}

/** Pairing transcript: the code is stretched into a key, never sent. */
export function pairingKey(code) {
  const normalised = normalizeCode(code);
  return hmac(Buffer.from(PAIR_KEY_TAG, 'utf8'), Buffer.from(normalised, 'utf8'));
}

export function normalizeCode(input) {
  return String(input).toUpperCase().replace(/[^A-Z0-9]/g, '');
}

/** HKDF-SHA256 (RFC 5869), fixed 32-byte output. */
export function hkdfSha256(ikm, salt, info, length = 32) {
  const effectiveSalt = salt.length === 0 ? Buffer.alloc(32) : salt;
  const prk = hmac(effectiveSalt, ikm);
  const blocks = [];
  let previous = Buffer.alloc(0);
  let counter = 1;
  let produced = 0;
  while (produced < length) {
    previous = hmac(prk, Buffer.concat([previous, info, Buffer.from([counter])]));
    blocks.push(previous);
    produced += previous.length;
    counter += 1;
  }
  return Buffer.concat(blocks).subarray(0, length);
}

export function deviceSecret(sharedSecret, clientId, serverId) {
  return hkdfSha256(
    Buffer.from(sharedSecret),
    Buffer.from(`${SESSION_DERIVATION_TAG}\n${clientId}\n${serverId}`, 'utf8'),
    Buffer.from('device-secret', 'utf8'),
    32,
  );
}

export function pairRequestProof(key, clientId, clientName, clientPublic, timestampMs, nonce) {
  const canonical = [
    PAIR_PROTOCOL_TAG,
    clientId,
    clientName,
    clientPublic,
    String(timestampMs),
    nonce,
  ].join('\n');
  return base64url(hmac(key, Buffer.from(canonical, 'utf8')));
}

export function pairAckProof(key, clientId, clientPublic, serverPublic, nonce) {
  const canonical = [PAIR_ACK_TAG, clientId, clientPublic, serverPublic, nonce].join('\n');
  return base64url(hmac(key, Buffer.from(canonical, 'utf8')));
}

export function requestCanonical(clientId, sessionId, method, path, timestampMs, nonce) {
  return [
    PROOF_TAG,
    clientId,
    sessionId,
    method,
    path,
    String(timestampMs),
    nonce,
  ].join('\n');
}

export function requestProof(secret, clientId, sessionId, method, path, timestampMs, nonce) {
  return base64url(hmac(secret, Buffer.from(requestCanonical(clientId, sessionId, method, path, timestampMs, nonce), 'utf8')));
}

export function responseKey(secret, clientId, nonce) {
  return hmac(secret, Buffer.from(`${RESPONSE_KEY_TAG}\n${clientId}\n${nonce}`, 'utf8'));
}

export function responseIv(secret, clientId, nonce) {
  return hmac(secret, Buffer.from(`${RESPONSE_IV_TAG}\n${clientId}\n${nonce}`, 'utf8')).subarray(0, 12);
}

export function responseProof(secret, clientId, nonce, status, body) {
  const canonical = [
    RESPONSE_PROOF_TAG,
    clientId,
    nonce,
    String(status),
    sha256Hex(body),
  ].join('\n');
  return base64url(hmac(secret, Buffer.from(canonical, 'utf8')));
}

export function sealResponse(secret, clientId, nonce, status, plaintext) {
  const key = responseKey(secret, clientId, nonce);
  const iv = responseIv(secret, clientId, nonce);
  const cipher = crypto.createCipheriv('aes-256-gcm', key, iv);
  const sealed = Buffer.concat([cipher.update(Buffer.from(plaintext, 'utf8')), cipher.final()]);
  const tag = cipher.getAuthTag();
  const cipherText = base64url(Buffer.concat([sealed, tag]));
  return {
    cipher: cipherText,
    serverProof: responseProof(secret, clientId, nonce, status, cipherText),
  };
}

export function openResponse(secret, clientId, nonce, status, cipherText, serverProof) {
  const expected = responseProof(secret, clientId, nonce, status, cipherText);
  if (!timingSafeEqual(expected, serverProof)) {
    throw new ProtocolError('Response proof did not verify.', 'transport_response_forgery');
  }
  const raw = fromBase64url(cipherText);
  const body = raw.subarray(0, raw.length - 16);
  const tag = raw.subarray(raw.length - 16);
  const decipher = crypto.createDecipheriv('aes-256-gcm', responseKey(secret, clientId, nonce), responseIv(secret, clientId, nonce));
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(body), decipher.final()]).toString('utf8');
}

export function timingSafeEqual(left, right) {
  const a = Buffer.from(String(left), 'utf8');
  const b = Buffer.from(String(right), 'utf8');
  if (a.length !== b.length) return false;
  return crypto.timingSafeEqual(a, b);
}

export function randomToken(bytes) {
  return base64url(crypto.randomBytes(bytes));
}

/** Client id and nonce shape accepted by the phone. */
export function isValidClientId(value) {
  return typeof value === 'string' && value.length >= 8 && value.length <= 64 && /^[A-Za-z0-9_-]+$/.test(value);
}

export function isValidNonce(value) {
  return typeof value === 'string' && value.length >= 8 && value.length <= 64;
}

export function isValidClientName(value) {
  if (typeof value !== 'string') return false;
  const trimmed = value.trim();
  return trimmed.length >= 1 && trimmed.length <= 64 && !/[\r\n\t]/.test(trimmed);
}
