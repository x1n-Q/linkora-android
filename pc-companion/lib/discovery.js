// LAN discovery of the phone's optional UDP responder.
//
// The phone answers a broadcast probe with a single line:
//   LINKORA-PC-HERE/1 <tcpPort> <protocolVersion> <label>
// The reply carries no secret; it only says where the phone listens. Pairing
// still needs the code shown on the phone screen, and every later request is
// sealed to the phone's pairing key.
//
// Discovery is best-effort: a blocked port, a missing interface or a silent
// network yields an empty list and the page falls back to manual entry.

import dgram from 'node:dgram';
import os from 'node:os';

import { DISCOVERY_PORT, DISCOVERY_REQUEST, DISCOVERY_RESPONSE } from './protocol.js';

const MAX_LABEL = 48;

/**
 * Parses one reply. Returns null for anything that is not a well-formed
 * discovery answer, so a stray datagram can never become a phone address.
 */
export function parseReply(text, host) {
  if (typeof text !== 'string' || typeof host !== 'string' || host.length === 0) return null;
  const parts = text.trim().split(/\s+/);
  if (parts[0] !== DISCOVERY_RESPONSE) return null;
  const port = Number(parts[1]);
  const protocolVersion = Number(parts[2]);
  if (!Number.isInteger(port) || port < 1 || port > 65535) return null;
  if (!Number.isInteger(protocolVersion) || protocolVersion < 1) return null;
  const label = parts.slice(3).join(' ').slice(0, MAX_LABEL);
  return { host, port, protocolVersion, label: label || 'Linkora phone' };
}

/** RFC 1918 broadcast address of one IPv4 interface, or null. */
export function broadcastFor(address, netmask) {
  if (!address || !netmask) return null;
  const toInt = (value) => value.split('.').reduce((total, part) => (total << 8) + Number(part), 0) >>> 0;
  const octets = address.split('.');
  const mask = netmask.split('.');
  if (octets.length !== 4 || mask.length !== 4) return null;
  if (octets.some((part) => !/^\d{1,3}$/.test(part)) || mask.some((part) => !/^\d{1,3}$/.test(part))) {
    return null;
  }
  const broadcast = (toInt(address) | (~toInt(netmask) >>> 0)) >>> 0;
  return [24, 16, 8, 0].map((shift) => (broadcast >>> shift) & 255).join('.');
}

/** Probe targets: the limited broadcast plus each LAN interface's broadcast. */
export function discoveryTargets(interfaces = os.networkInterfaces()) {
  const targets = new Set(['255.255.255.255']);
  for (const entries of Object.values(interfaces)) {
    for (const entry of entries || []) {
      if (!entry || entry.family !== 'IPv4' || entry.internal) continue;
      const broadcast = broadcastFor(entry.address, entry.netmask);
      if (broadcast) targets.add(broadcast);
    }
  }
  return [...targets];
}

/**
 * Broadcasts one probe and collects answers for `timeoutMs`.
 * Resolves with `{ phones, error }`; never rejects.
 */
export function discoverPhones({
  timeoutMs = 1200,
  port = DISCOVERY_PORT,
  targets = discoveryTargets(),
  socketFactory = () => dgram.createSocket({ type: 'udp4', reuseAddr: true }),
} = {}) {
  return new Promise((resolve) => {
    const phones = new Map();
    let settled = false;
    const socket = socketFactory();
    const finish = (error) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      try {
        socket.close();
      } catch {
        // already closed
      }
      resolve({
        phones: [...phones.values()].sort((a, b) => a.host.localeCompare(b.host)),
        error: error || null,
      });
    };
    const timer = setTimeout(() => finish(null), timeoutMs);

    socket.on('error', (error) => finish(error.code || 'discovery_failed'));
    socket.on('message', (message, rinfo) => {
      const reply = parseReply(message.toString('utf8'), rinfo && rinfo.address);
      if (!reply) return;
      phones.set(`${reply.host}:${reply.port}`, reply);
    });
    socket.bind(0, () => {
      try {
        socket.setBroadcast(true);
      } catch (error) {
        finish(error.code || 'discovery_failed');
        return;
      }
      const probe = Buffer.from(DISCOVERY_REQUEST, 'utf8');
      for (const target of targets) {
        try {
          socket.send(probe, port, target);
        } catch {
          // one unreachable interface must not stop the others
        }
      }
    });
  });
}
