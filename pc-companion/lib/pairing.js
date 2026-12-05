// One-shot pairing with the phone.
//
// The pairing code is typed by the user and never sent: both sides derive the
// same HMAC key from it. The long-term device secret is the HKDF of an ECDH
// result, so a LAN observer who records the exchange learns nothing without
// the code.

import crypto from 'node:crypto';
import {
  PAIR_ACK_KIND,
  PAIR_PATH,
  ProtocolError,
  base64url,
  deviceSecret,
  encodeEnvelope,
  fromBase64url,
  isValidClientName,
  isValidClientId,
  isValidNonce,
  pairAckProof,
  pairRequestProof,
  pairingKey,
  randomToken,
  requireField,
  timingSafeEqual,
} from './protocol.js';
import { PhoneEndpoint } from './transport.js';

export function newIdentity(name) {
  const { privateKey, publicKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
  return {
    clientId: randomToken(12),
    name,
    privateKey,
    clientPublic: base64url(publicKey.export({ type: 'spki', format: 'der' })),
  };
}

/**
 * Pairs this PC with the phone displaying `code`.
 * Resolves { clientId, name, secret, sessionId, serverId }.
 */
export async function pair({ endpoint, code, name, now = Date.now() }) {
  const phone = endpoint instanceof PhoneEndpoint ? endpoint : new PhoneEndpoint(endpoint.host, endpoint.port);
  const trimmed = String(code || '').trim();
  if (trimmed.length === 0) throw new ProtocolError('A pairing code is required.', 'pairing_code_required');
  if (!isValidClientName(name)) throw new ProtocolError('The PC name is not valid.', 'pairing_name_invalid');

  const identity = newIdentity(name.trim());
  if (!isValidClientId(identity.clientId)) throw new ProtocolError('Generated client id is not valid.');

  const nonce = randomToken(12);
  if (!isValidNonce(nonce)) throw new ProtocolError('Generated nonce is not valid.');

  const key = pairingKey(trimmed);
  const proof = pairRequestProof(key, identity.clientId, identity.name, identity.clientPublic, now, nonce);
  const body = encodeEnvelope({
    kind: 'pair',
    clientId: identity.clientId,
    clientName: identity.name,
    clientPublic: identity.clientPublic,
    ts: String(now),
    nonce,
    proof,
  });

  const { status, envelope } = await phone.send({ method: 'POST', path: PAIR_PATH, body });
  if (status !== 200) {
    throw new ProtocolError(
      envelope.error || `Pairing was refused (${status}).`,
      envelope.error || 'pairing_denied',
    );
  }
  if (envelope.kind !== PAIR_ACK_KIND) {
    throw new ProtocolError('The phone did not acknowledge pairing.', 'pairing_ack_missing');
  }
  const serverPublic = requireField(envelope, 'serverPublic');
  const serverId = requireField(envelope, 'serverId');
  const sessionId = requireField(envelope, 'sessionId');
  const ackProof = requireField(envelope, 'proof');
  const expected = pairAckProof(key, identity.clientId, identity.clientPublic, serverPublic, nonce);
  if (!timingSafeEqual(expected, ackProof)) {
    throw new ProtocolError('The phone did not prove knowledge of the pairing code.', 'pairing_ack_invalid');
  }
  if (sessionId.length !== 22) {
    throw new ProtocolError('The phone returned an unexpected session id.', 'pairing_session_invalid');
  }

  const peerKey = crypto.createPublicKey({
    key: fromBase64url(serverPublic),
    format: 'der',
    type: 'spki',
  });
  const shared = crypto.diffieHellman({ privateKey: identity.privateKey, publicKey: peerKey });
  const secret = deviceSecret(shared, identity.clientId, serverId);

  return {
    clientId: identity.clientId,
    name: identity.name,
    secret,
    sessionId,
    serverId,
    pairedAt: now,
  };
}
