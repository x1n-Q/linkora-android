// HTTP client for the phone's local transport listener.
//
// One request per connection, as the listener expects. The device secret never
// appears in the URL: paired reads carry a signed envelope in a header, and the
// pairing body is posted, not appended to a query string.

import http from 'node:http';
import {
  MAX_RESPONSE_BYTES,
  ProtocolError,
  REQUEST_HEADER,
  base64url,
  decodeEnvelope,
  encodeEnvelope,
  openResponse,
  requestProof,
  randomToken,
  fromBase64url,
} from './protocol.js';

export class PhoneEndpoint {
  constructor(host, port) {
    if (!host) throw new Error('A phone address is required.');
    this.host = host;
    this.port = Number(port);
    if (!Number.isInteger(this.port) || this.port <= 0 || this.port > 65535) {
      throw new Error('The phone port must be between 1 and 65535.');
    }
  }

  get label() {
    return `${this.host}:${this.port}`;
  }

  /**
   * Sends one request and returns { status, envelope }.
   * Network failures reject with `transport_unreachable`.
   */
  send({ method, path, body, headers = {}, timeoutMs = 6000 }) {
    return new Promise((resolve, reject) => {
      const payload = body ? Buffer.from(body, 'utf8') : null;
      const requestHeaders = { ...headers };
      if (payload) {
        requestHeaders['Content-Type'] = 'text/plain; charset=utf-8';
        requestHeaders['Content-Length'] = String(payload.length);
      }
      const request = http.request(
        {
          host: this.host,
          port: this.port,
          method,
          path,
          headers: requestHeaders,
          agent: false,
        },
        (response) => {
          const chunks = [];
          let size = 0;
          response.on('data', (chunk) => {
            size += chunk.length;
            if (size > MAX_RESPONSE_BYTES) {
              request.destroy();
              reject(new ProtocolError('Response exceeded the transport size limit.', 'transport_oversized'));
              return;
            }
            chunks.push(chunk);
          });
          response.on('end', () => {
            resolve({
              status: response.statusCode ?? 0,
              envelope: decodeEnvelope(Buffer.concat(chunks).toString('utf8')),
            });
          });
        },
      );
      request.setTimeout(timeoutMs, () => {
        request.destroy(new Error('timeout'));
      });
      request.on('error', (error) => {
        reject(new ProtocolError(`Phone unreachable: ${error.message}`, 'transport_unreachable'));
      });
      if (payload) request.write(payload);
      request.end();
    });
  }

  /**
   * One signed request. Returns { status, payload }; a sealed non-2xx reply is
   * turned into a ProtocolError that carries the phone's own reason.
   * Only fixed contract paths exist on the phone, so the path is the whole
   * request: there is no place to put a command, path or process name.
   */
  async signed({ method, path, urlPath = path, query = '', clientId, sessionId, secret, now = Date.now() }) {
    const nonce = randomToken(12);
    const proof = requestProof(secret, clientId, sessionId, method, path, now, nonce);
    const params = query ? new URLSearchParams(query) : null;
    const envelope = encodeEnvelope({
      kind: 'request',
      clientId,
      sessionId,
      method,
      path,
      limit: params?.get('limit') || undefined,
      source: params?.get('source') || undefined,
      ts: String(now),
      nonce,
      proof,
    });
    const { status, envelope: reply } = await this.send({
      method,
      path: urlPath,
      // The envelope is multi-line; a header value cannot be, so the phone and
      // this client both carry its base64url form.
      headers: { [REQUEST_HEADER]: base64url(Buffer.from(envelope, 'utf8')) },
    });
    const envelopeStatus = Number(reply.status);
    if (reply.kind !== 'response' || !reply.cipher || !Number.isInteger(envelopeStatus)) {
      throw new ProtocolError(
        reply.error || `Unexpected reply (${status}).`,
        reply.error || `transport_status_${status}`,
      );
    }
    // The reply must echo this request's nonce for this client, or a replayed
    // or crossed response would be accepted as fresh.
    if (reply.clientId !== clientId || reply.nonce !== nonce) {
      throw new ProtocolError('The phone reply does not match this request.', 'transport_response_mismatch');
    }
    if (envelopeStatus !== status) {
      throw new ProtocolError('The phone reply status does not match.', 'transport_status_mismatch');
    }
    const plaintext = openResponse(
      secret,
      clientId,
      nonce,
      envelopeStatus,
      reply.cipher,
      reply.serverProof,
    );
    let payload;
    try {
      payload = JSON.parse(plaintext);
    } catch {
      payload = undefined;
    }
    if (envelopeStatus >= 200 && envelopeStatus < 300) {
      if (payload === undefined) {
        throw new ProtocolError('The phone reply was not JSON.', 'transport_malformed');
      }
      return { status: envelopeStatus, payload };
    }
    const reason = payload?.message || payload?.error;
    throw new ProtocolError(
      reason || `The phone reported ${envelopeStatus}.`,
      payload?.error || `transport_status_${envelopeStatus}`,
    );
  }

  /** Signed read-only GET; returns the decoded JSON payload. */
  async read(path, { clientId, sessionId, secret, query = '', now = Date.now() } = {}) {
    const { payload } = await this.signed({
      method: 'GET',
      path,
      urlPath: query ? `${path}?${query}` : path,
      query,
      clientId,
      sessionId,
      secret,
      now,
    });
    return payload;
  }

  /**
   * Signed POST for one allow-listed management command. The body is empty by
   * design: the action is the path, nothing else travels from the PC.
   */
  async command(path, { clientId, sessionId, secret, now = Date.now() } = {}) {
    const { payload } = await this.signed({
      method: 'POST',
      path,
      clientId,
      sessionId,
      secret,
      now,
    });
    return payload;
  }
}

export { fromBase64url };
