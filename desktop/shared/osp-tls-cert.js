'use strict';

const crypto = require('node:crypto');

const ECDSA_SHA256_OID = Buffer.from([0x2a, 0x86, 0x48, 0xce, 0x3d, 0x04, 0x03, 0x02]);
const COMMON_NAME_OID = Buffer.from([0x55, 0x04, 0x03]);

function derLength(len) {
  if (len < 0x80) return Buffer.from([len]);
  const bytes = [];
  let rem = len;
  while (rem > 0) {
    bytes.unshift(rem & 0xff);
    rem >>>= 8;
  }
  return Buffer.from([0x80 | bytes.length, ...bytes]);
}

function derTlv(tag, content) {
  return Buffer.concat([Buffer.from([tag]), derLength(content.length), content]);
}

const derSequence = (...parts) => derTlv(0x30, Buffer.concat(parts));
const derSet = (...parts) => derTlv(0x31, Buffer.concat(parts));
const derTagged = (tag, content) => derTlv(tag, content);
const derOid = (oid) => derTlv(0x06, oid);
const derUtf8 = (str) => derTlv(0x0c, Buffer.from(str, 'utf8'));
const derUtcTime = (date) => {
  const pad = (n) => String(n).padStart(2, '0');
  const yy = String(date.getUTCFullYear()).slice(-2);
  const s = `${yy}${pad(date.getUTCMonth() + 1)}${pad(date.getUTCDate())}${pad(date.getUTCHours())}${pad(date.getUTCMinutes())}${pad(date.getUTCSeconds())}Z`;
  return derTlv(0x17, Buffer.from(s, 'ascii'));
};
const derPositiveInt = (buf) => {
  let start = 0;
  while (start < buf.length - 1 && buf[start] === 0) start++;
  let trimmed = buf.subarray(start);
  if (trimmed[0] & 0x80) trimmed = Buffer.concat([Buffer.from([0x00]), trimmed]);
  return derTlv(0x02, trimmed);
};
const derBitString = (bytes) => derTlv(0x03, Buffer.concat([Buffer.from([0x00]), bytes]));

function toPem(label, der) {
  const b64 = der.toString('base64').match(/.{1,64}/g).join('\n');
  return `-----BEGIN ${label}-----\n${b64}\n-----END ${label}-----\n`;
}

/**
 * Generates an ephemeral in-memory EC P-256 self-signed X.509 v3 certificate
 * for direct peer-to-peer TLS 1.3 LAN sessions. Zero hardcoded keys.
 */
function generateEphemeralTlsIdentity(commonName = 'OG Share LAN') {
  const safeCn = String(commonName).replace(/[^a-zA-Z0-9 ._-]/g, '').trim().slice(0, 48) || 'OG Share LAN';
  const { publicKey, privateKey } = crypto.generateKeyPairSync('ec', {
    namedCurve: 'prime256v1'
  });
  const spkiDer = publicKey.export({ type: 'spki', format: 'der' });
  const keyPem = privateKey.export({ type: 'pkcs8', format: 'pem' });

  const serialBuf = crypto.randomBytes(8);
  serialBuf[0] &= 0x7f;
  if (serialBuf.every((b) => b === 0)) serialBuf[7] = 1;

  const now = Date.now();
  const notBefore = new Date(now - 60_000);
  const notAfter = new Date(now + 365 * 24 * 60 * 60 * 1000);

  const sigAlgId = derSequence(derOid(ECDSA_SHA256_OID));
  const rdnName = derSequence(derSet(derSequence(derOid(COMMON_NAME_OID), derUtf8(safeCn))));
  const validity = derSequence(derUtcTime(notBefore), derUtcTime(notAfter));
  const versionField = derTagged(0xa0, derPositiveInt(Buffer.from([2])));

  const tbs = derSequence(versionField, derPositiveInt(serialBuf), sigAlgId, rdnName, validity, rdnName, spkiDer);
  const signer = crypto.createSign('SHA256');
  signer.update(tbs);
  signer.end();
  const signature = signer.sign(privateKey);

  const certDer = derSequence(tbs, sigAlgId, derBitString(signature));
  return {
    keyPem,
    certPem: toPem('CERTIFICATE', certDer),
    certDer
  };
}

module.exports = { generateEphemeralTlsIdentity };
