import { Emitter } from './signal.js';
import { fromBase64, randomId, sha256, toBase64, utf8 } from './crypto.js';

export const BLOCK = 1024 * 1024;
const SLICE = 60 * 1024;
const HEADER = 17;
const WINDOW_BLOCKS = 16;
const FILES_PER_MESSAGE = 100;
const MAX_FILES = 2000;
const MAX_FILE_BYTES = 2 ** 32 * BLOCK;
const MAX_NAME_BYTES = 200;
const REOFFER_MS = 10_000;
const FINAL = new Set(['completed', 'failed', 'cancelled', 'rejected']);

const blocksIn = (size) => Math.ceil(size / BLOCK);

/** Integrity root of a file: SHA-256 over the concatenated SHA-256 of every 1 MiB block. */
export async function rootHash(hashes) {
  const all = new Uint8Array(hashes.length * 32);
  hashes.forEach((hash, i) => all.set(hash, i * 32));
  return sha256(all);
}

/** Strips paths, control and bidi characters so a peer cannot choose where or how a file appears. */
export function safeName(name) {
  const clean = String(name).split(/[\\/]/).pop().replace(/[\p{Cc}\p{Cf}<>:"|?*]/gu, '_').replace(/^[. ]+|[. ]+$/g, '');
  const dot = clean.lastIndexOf('.');
  const extension = dot > 0 && clean.length - dot <= 16 ? clean.slice(dot) : '';
  // File systems limit names in bytes, so shorten the part before the extension.
  const stem = [...clean.slice(0, clean.length - extension.length)];
  let room = MAX_NAME_BYTES - utf8(extension).length;
  const kept = stem.findIndex((character) => (room -= utf8(character).length) < 0);
  return (kept < 0 ? clean : stem.slice(0, kept).join('') + extension) || 'file';
}

/** Measured throughput over the last few seconds of acknowledged bytes. */
class Meter {
  constructor() {
    this.samples = [];
  }

  add(bytes, now = performance.now()) {
    this.samples.push([now, bytes]);
    this.trim(now);
  }

  trim(now) {
    while (this.samples.length && now - this.samples[0][0] > 4000) this.samples.shift();
  }

  get bytesPerSecond() {
    const now = performance.now();
    this.trim(now);
    if (this.samples.length < 2) return 0;
    const bytes = this.samples.slice(1).reduce((sum, [, b]) => sum + b, 0);
    return bytes / Math.max(0.25, (now - this.samples[0][0]) / 1000);
  }
}

class Transfer extends Emitter {
  constructor({ id, ref, direction, files, bytes }) {
    super();
    Object.assign(this, { id, ref, direction, files, bytes });
    this.status = 'offered';
    this.done = 0;
    this.error = null;
    this.pausedBy = new Set();
    this.meter = new Meter();
    this.startedAt = null;
    this.activeMs = 0;
  }

  get finished() {
    return FINAL.has(this.status);
  }

  get bytesPerSecond() {
    return this.status === 'active' ? this.meter.bytesPerSecond : 0;
  }

  get etaSeconds() {
    const speed = this.bytesPerSecond;
    return speed > 0 ? (this.bytes - this.done) / speed : null;
  }

  get averageBytesPerSecond() {
    const ms = this.activeMs + (this.startedAt ? performance.now() - this.startedAt : 0);
    return ms > 0 ? this.done / (ms / 1000) : 0;
  }

  setStatus(status, error = null) {
    if (this.finished) return;
    if (this.startedAt && status !== 'active') {
      this.activeMs += performance.now() - this.startedAt;
      this.startedAt = null;
      this.meter = new Meter();
    } else if (!this.startedAt && status === 'active') this.startedAt = performance.now();
    this.status = status;
    this.error = error;
    this.emit('change', this);
  }

  progress(bytes) {
    this.done += bytes;
    this.meter.add(bytes);
    this.emit('progress', this);
  }
}

/**
 * All transfers with one peer. Survives link loss: when the link returns, the sender offers again and the
 * receiver answers with the blocks it already has.
 *
 * Emits: 'transfer' (new incoming or outgoing), 'change', 'progress'.
 */
export class TransferManager extends Emitter {
  /**
   * @param {object} deps
   * @param {import('./link.js').PeerLink} deps.link
   * @param {(transfer: Transfer) => Promise<(file: object) => Promise<{write, close, abort}>>} deps.prepare
   *   reserves space for an accepted transfer and returns the factory that opens each output file
   * @param {() => boolean} deps.maySend       whether this device's room role allows sending
   * @param {() => boolean} deps.peerMaySend   whether the peer's room role allows sending
   * @param {() => boolean} deps.trusted       whether the peer identity is verified
   */
  constructor({ link, prepare, maySend, peerMaySend, trusted }) {
    super();
    Object.assign(this, { link, prepare, maySend, peerMaySend, trusted });
    this.transfers = new Map();
    this.nextRef = 1;
    this.shared = null;
    this.requests = new Map();
    this.queue = Promise.resolve();
    this.unacked = new Set();
    this.running = new Set();
    this.sleepers = [];
    this.activeLanes = 1;
    this.turn = 0;
    this.reofferMs = REOFFER_MS;
    link.on('control', (message) => this.enqueue(() => this.control(message)));
    link.on('data', (plain) => this.data(plain));
    link.on('state', (state) => this.linkChanged(state));
  }

  enqueue(task) {
    this.queue = this.queue.then(task).catch((error) => this.link.lost(error));
  }

  track(transfer) {
    this.transfers.set(transfer.id, transfer);
    transfer.on('change', () => { this.emit('change', transfer); this.wake(); });
    transfer.on('progress', () => this.emit('progress', transfer));
    this.emit('transfer', transfer);
  }

  get active() {
    return [...this.transfers.values()].filter((t) => !t.finished);
  }

  linkChanged(state) {
    clearTimeout(this.reofferTimer);
    if (state === 'connected') {
      this.unacked.clear();
      this.activeLanes = 1;
      // The peer may have missed how a transfer ended. It ignores this for transfers it knows are over.
      for (const t of this.transfers.values()) if (t.direction === 'send' && ['cancelled', 'failed'].includes(t.status)) this.sendCancel(t);
      for (const t of this.active) {
        if (t.direction === 'send') {
          if (t.status === 'interrupted') t.setStatus('offered');
          this.sendOffer(t);
        } else t.ref = null; // Valid again once the peer re-offers it on this link.
      }
      this.reofferTimer = setTimeout(() => {
        for (const t of this.active) if (t.direction === 'receive' && t.ref === null) this.finish(t, 'failed', 'The other device no longer has these files open');
      }, this.reofferMs);
      return;
    }
    this.unacked.clear();
    for (const t of this.active) {
      if (state === 'closed') this.finish(t, 'failed', 'The session ended before the transfer finished');
      else if (['active', 'offered', 'interrupted'].includes(t.status)) t.setStatus('interrupted', this.link.error?.message ?? null);
      for (const file of t.files) {
        file.partial?.clear();
        if (t.direction === 'send') file.sent = null;
      }
    }
    for (const { reject } of this.requests.values()) reject(new Error('The connection dropped'));
    this.requests.clear();
  }

  // Sending

  /** @param {Blob[]} blobs File objects, or anything with name, size, type and slice(). */
  send(blobs, { replyTo } = {}) {
    if (!this.trusted()) throw new Error('Compare the security code with the other device first');
    if (!this.maySend()) throw new Error('Your role in this room does not allow sending');
    if (blobs.length === 0 || blobs.length > MAX_FILES) throw new Error(`Choose between 1 and ${MAX_FILES} files`);
    const files = blobs.map((blob) => ({ blob, name: blob.name ?? 'file', size: blob.size, type: blob.type ?? '', hashes: [], sent: null, acked: new Set() }));
    const transfer = new Transfer({ id: randomId(12), ref: this.nextRef++, direction: 'send', files, bytes: files.reduce((n, f) => n + f.size, 0) });
    transfer.replyTo = replyTo;
    this.track(transfer);
    if (this.link.state === 'connected') this.sendOffer(transfer);
    return transfer;
  }

  sendOffer(t) {
    this.link.sendControl({ t: 'offer', id: t.id, ref: t.ref, count: t.files.length, bytes: t.bytes, replyTo: t.replyTo, paused: t.pausedBy.has('me') });
    for (let i = 0; i < t.files.length; i += FILES_PER_MESSAGE) {
      const files = t.files.slice(i, i + FILES_PER_MESSAGE).map(({ name, size, type }) => ({ name: name.slice(0, 255), size, type: type.slice(0, 100) }));
      this.link.sendControl({ t: 'files', id: t.id, files });
    }
  }

  /** The receiver is ready. `have` lists [file, firstBlock, endBlock) ranges already on its disk. */
  accepted(t, have) {
    let done = 0;
    for (const file of t.files) {
      file.sent = { next: file.verified ? blocksIn(file.size) : 0, have: new Set(), ended: false };
      file.acked = new Set();
    }
    for (const [f, from, to] of have) {
      const file = t.files[f];
      if (!file) continue;
      for (let b = from; b < Math.min(to, blocksIn(file.size)); b++) {
        file.sent.have.add(b);
        file.acked.add(b);
        done += Math.min(BLOCK, file.size - b * BLOCK);
      }
    }
    t.done = done;
    this.refresh(t);
    this.pump();
  }

  refresh(t) {
    if (t.finished) return;
    t.route = this.link.path ?? t.route;
    if (t.pausedBy.size) t.setStatus('paused');
    else t.setStatus(this.link.state === 'connected' ? 'active' : 'interrupted');
  }

  wake() {
    for (const resume of this.sleepers.splice(0)) resume();
    this.pump();
  }

  /** Next block to transmit, taken round-robin so simultaneous transfers share the link fairly. */
  nextBlock() {
    const sending = this.active.filter((t) => t.direction === 'send' && t.status === 'active');
    for (let i = 0; i < sending.length; i++) {
      const t = sending[(this.turn + i) % sending.length];
      for (let f = 0; f < t.files.length; f++) {
        const file = t.files[f];
        if (!file.sent || file.sent.next >= blocksIn(file.size)) continue;
        this.turn = (this.turn + i + 1) % sending.length;
        return { t, f, file, block: file.sent.next++ };
      }
      t.files.forEach((_, f) => this.maybeEnd(t, f));
    }
    return null;
  }

  /** Starts sender loops up to the adaptive lane count. */
  pump() {
    const { lanes } = this.link;
    if (this.link.state !== 'connected' || lanes.length < 2) return;
    for (const lane of lanes.slice(1, 1 + this.activeLanes)) {
      if (this.running.has(lane)) continue;
      this.running.add(lane);
      this.pumpLane(lane).catch((error) => { if (this.link.lanes.includes(lane)) this.link.lost(error); }).finally(() => this.running.delete(lane));
    }
    this.adapt();
  }

  async pumpLane(lane) {
    const live = () => this.link.state === 'connected' && this.link.lanes.includes(lane);
    while (live()) {
      if (this.link.lanes.indexOf(lane) > this.activeLanes) return;
      const work = this.unacked.size < WINDOW_BLOCKS ? this.nextBlock() : null;
      if (!work) {
        if (!this.active.some((t) => t.direction === 'send' && t.status === 'active')) return;
        await new Promise((resolve) => { this.sleepers.push(resolve); });
        continue;
      }
      const { t, f, file, block } = work;
      const { sent } = file;
      if (sent.have.has(block) && file.hashes[block]) continue;
      let bytes;
      try {
        bytes = new Uint8Array(await file.blob.slice(block * BLOCK, Math.min(file.size, (block + 1) * BLOCK)).arrayBuffer());
        if (bytes.length !== Math.min(BLOCK, file.size - block * BLOCK)) throw new Error('short read');
      } catch {
        this.cancel(t, 'failed', `${file.name} can no longer be read`);
        continue;
      }
      const hash = await sha256(bytes);
      if (!live() || file.sent !== sent) continue;
      file.hashes[block] = hash;
      if (sent.have.has(block)) { // Already on the peer's disk; the hash is still needed for the root.
        this.maybeEnd(t, f);
        continue;
      }
      this.unacked.add(`${t.ref}:${f}:${block}`);
      for (let at = 0; at < bytes.length; at += SLICE) {
        const slice = bytes.subarray(at, at + SLICE);
        const extra = at === 0 ? 32 : 0;
        const plain = new Uint8Array(HEADER + extra + slice.length);
        const view = new DataView(plain.buffer);
        plain[0] = 1;
        view.setUint32(1, t.ref);
        view.setUint32(5, f);
        view.setUint32(9, block);
        view.setUint32(13, at);
        if (extra) plain.set(hash, HEADER);
        plain.set(slice, HEADER + extra);
        await lane.send(plain);
      }
    }
  }

  /** Adds relay lanes while that measurably raises throughput and backs off when it does not. */
  adapt() {
    if (this.adaptTimer || this.link.lanes.length <= 2) return;
    let previous = 0;
    let hold = 0;
    this.adaptTimer = setInterval(() => {
      const sending = this.active.filter((t) => t.direction === 'send' && t.status === 'active');
      if (sending.length === 0 || this.link.state !== 'connected') {
        clearInterval(this.adaptTimer);
        this.adaptTimer = null;
        return;
      }
      const speed = sending.reduce((sum, t) => sum + t.bytesPerSecond, 0);
      if (hold > 0) hold--;
      else if (speed > previous * 1.1 && this.activeLanes < this.link.lanes.length - 1) this.activeLanes++;
      else if (speed < previous * 0.8 && this.activeLanes > 1) {
        this.activeLanes--;
        hold = 5;
      }
      previous = speed;
      this.wake();
    }, 1500);
  }

  async maybeEnd(t, f) {
    const file = t.files[f];
    const count = blocksIn(file.size);
    if (!file.sent || file.sent.ended || file.verified || file.sent.next < count || file.acked.size < count) return;
    for (let b = 0; b < count; b++) if (!file.hashes[b]) return;
    file.sent.ended = true;
    file.root = toBase64(await rootHash(file.hashes.slice(0, count)));
    this.link.sendControl({ t: 'end', id: t.id, f, root: file.root });
  }

  // Receiving

  async accept(t) {
    if (t.direction !== 'receive' || t.status !== 'offered') return;
    if (!this.trusted()) throw new Error('Compare the security code with the other device first');
    t.setStatus('preparing');
    try {
      const open = await this.prepare(t);
      for (const file of t.files) file.open = () => (file.sink ??= open(file));
    } catch (error) {
      t.setStatus('offered'); // The user may free some space or choose another place.
      throw error;
    }
    if (t.finished) return;
    t.approved = true;
    this.sendAccept(t);
  }

  sendAccept(t) {
    const have = [];
    t.files.forEach((file, f) => {
      const blocks = [...file.have].sort((a, b) => a - b);
      for (let i = 0; i < blocks.length && have.length < 1500; ) {
        let end = i + 1;
        while (end < blocks.length && blocks[end] === blocks[end - 1] + 1) end++;
        have.push([f, blocks[i], blocks[end - 1] + 1]);
        i = end;
      }
    });
    this.refresh(t);
    this.link.sendControl({ t: 'accept', id: t.id, have });
  }

  reject(t) {
    if (t.direction !== 'receive' || t.finished) return;
    this.link.sendControl({ t: 'reject', id: t.id });
    this.finish(t, 'rejected');
  }

  data(plain) {
    const view = new DataView(plain.buffer, plain.byteOffset, plain.byteLength);
    const ref = view.getUint32(1);
    const t = this.active.find((x) => x.direction === 'receive' && x.ref === ref);
    if (!t?.approved) return; // Cancelled while data was in flight.
    const f = view.getUint32(5);
    const block = view.getUint32(9);
    const at = view.getUint32(13);
    const file = t.files[f];
    if (!file || block >= blocksIn(file.size)) return this.link.lost(new Error('Peer sent data outside the offered files'));
    const size = Math.min(BLOCK, file.size - block * BLOCK);
    if (at === 0) file.partial.set(block, { bytes: new Uint8Array(size), filled: 0, hash: plain.slice(HEADER, HEADER + 32) });
    const part = file.partial.get(block);
    const body = plain.subarray(HEADER + (at === 0 ? 32 : 0));
    if (!part || part.filled !== at || at + body.length > size || this.buffered(t) > 2 * WINDOW_BLOCKS) {
      return this.link.lost(new Error('Peer sent an invalid block'));
    }
    part.bytes.set(body, at);
    part.filled += body.length;
    if (part.filled < size) return;
    file.partial.delete(block);
    t.storing = (t.storing ?? 0) + 1;
    file.writing = (file.writing ?? Promise.resolve())
      .then(() => this.store(t, f, block, part))
      .catch((error) => this.cancel(t, 'failed', error.message))
      .finally(() => { t.storing--; });
  }

  /** Blocks held in memory. An honest sender never exceeds its window; anything more is an attack. */
  buffered(t) {
    return t.files.reduce((n, file) => n + file.partial.size, t.storing ?? 0);
  }

  async store(t, f, block, part) {
    const file = t.files[f];
    if (t.finished) return;
    const hash = await sha256(part.bytes);
    if (!equal(hash, part.hash)) throw new Error(`${file.name} failed its integrity check`);
    if (!file.have.has(block)) {
      await (await file.open()).write(block * BLOCK, part.bytes);
      file.have.add(block);
      file.hashes[block] = hash;
      t.progress(part.bytes.length);
    }
    this.link.sendControl({ t: 'ack', id: t.id, f, b: block });
  }

  async fileEnded(t, f, root) {
    const file = t.files[f];
    await file.writing;
    if (t.finished || file.verified) return this.link.sendControl({ t: 'ok', id: t.id, f });
    if (file.have.size === blocksIn(file.size) && equal(await rootHash(file.hashes), fromBase64(root))) {
      try {
        file.result = await (await file.open()).close();
      } catch (error) {
        return this.cancel(t, 'failed', error.message);
      }
      file.verified = true;
      this.link.sendControl({ t: 'ok', id: t.id, f });
      if (t.files.every((x) => x.verified)) this.finish(t, 'completed');
      return;
    }
    // Typically the source changed between two connections. Fetch this file again, once.
    if (file.redone) return this.cancel(t, 'failed', `${file.name} failed its integrity check`);
    file.redone = true;
    t.done -= [...file.have].reduce((n, b) => n + Math.min(BLOCK, file.size - b * BLOCK), 0);
    file.have.clear();
    file.hashes = [];
    this.link.sendControl({ t: 'redo', id: t.id, f });
  }

  // Both directions

  pause(t) {
    if (t.finished) return;
    t.pausedBy.add('me');
    this.link.sendControl({ t: 'pause', id: t.id });
    if (t.status === 'active') this.refresh(t);
  }

  resume(t) {
    if (!t.pausedBy.delete('me')) return;
    this.link.sendControl({ t: 'resume', id: t.id });
    if (t.status === 'paused') this.refresh(t);
  }

  cancel(t, status = 'cancelled', error = null) {
    if (t.finished) return;
    this.finish(t, status, error);
    this.sendCancel(t);
  }

  sendCancel(t) {
    this.link.sendControl({ t: 'cancel', id: t.id, failed: t.status === 'failed', reason: t.error });
  }

  finish(t, status, error = null) {
    if (t.finished) return;
    t.setStatus(status, error);
    if (t.direction === 'receive') {
      for (const file of t.files) {
        file.partial.clear();
        if (!file.verified) Promise.resolve(file.writing).then(() => file.sink).then((sink) => sink?.abort()).catch(() => {});
      }
    }
    for (const key of this.unacked) if (t.direction === 'send' && key.startsWith(`${t.ref}:`)) this.unacked.delete(key);
    this.wake();
  }

  async control(message) {
    if (message.t === 'offer') return this.offered(message);
    if (['browse', 'fetch', 'catalog', 'denied'].includes(message.t)) return this.remoteAccess(message);
    const t = this.transfers.get(message.id);
    if (!t) return;
    const file = t.files[message.f];
    switch (message.t) {
      case 'files': {
        if (t.direction !== 'receive' || t.known || !Array.isArray(message.files)) return;
        for (const { name, size, type } of message.files) {
          if (!Number.isSafeInteger(size) || size < 0 || size > MAX_FILE_BYTES || t.files.length >= t.count) throw new Error('Peer sent an invalid file list');
          t.files.push({ name: safeName(name), size, type: String(type).slice(0, 100), have: new Set(), hashes: [], partial: new Map() });
        }
        if (t.files.length < t.count) return;
        if (t.files.reduce((n, f) => n + f.size, 0) !== t.bytes) throw new Error('Peer sent an invalid file list');
        t.known = true;
        this.track(t);
        if (t.auto) await this.accept(t).catch(() => {});
        return;
      }
      case 'accept':
        if (t.direction === 'send' && !t.finished && Array.isArray(message.have)) this.accepted(t, message.have);
        return;
      case 'reject':
        if (t.direction === 'send') this.finish(t, 'rejected');
        return;
      case 'ack': {
        if (t.direction !== 'send' || t.finished || !file?.sent || message.b >= file.sent.next) return;
        // A block can be confirmed twice after a reconnect. Each confirmation frees its place in the window.
        this.unacked.delete(`${t.ref}:${message.f}:${message.b}`);
        if (file.acked.has(message.b)) return this.wake();
        file.acked.add(message.b);
        t.progress(Math.min(BLOCK, file.size - message.b * BLOCK));
        await this.maybeEnd(t, message.f);
        return this.wake();
      }
      case 'end':
        if (t.direction === 'receive' && file && t.approved) await this.fileEnded(t, message.f, message.root);
        return;
      case 'ok':
        if (t.direction !== 'send' || !file?.root) return;
        file.verified = true;
        if (t.files.every((x) => x.verified)) this.finish(t, 'completed');
        return;
      case 'redo':
        if (t.direction !== 'send' || t.finished || !file) return;
        t.done -= [...file.acked].reduce((n, b) => n + Math.min(BLOCK, file.size - b * BLOCK), 0);
        file.sent = { next: 0, have: new Set(), ended: false };
        file.acked = new Set();
        file.hashes = [];
        return this.wake();
      case 'pause':
        t.pausedBy.add('peer');
        if (t.status === 'active') this.refresh(t);
        return;
      case 'resume':
        t.pausedBy.delete('peer');
        if (t.status === 'paused') this.refresh(t);
        return;
      case 'cancel':
        return this.finish(t, message.failed ? 'failed' : 'cancelled', message.reason ? String(message.reason).slice(0, 200) : null);
    }
  }

  offered(message) {
    const known = this.transfers.get(message.id);
    if (known) { // The link came back.
      if (known.direction !== 'receive') return;
      if (known.status === 'completed') return this.sendAccept(known); // The final confirmation was lost.
      if (known.finished) return this.sendCancel(known);
      known.ref = message.ref;
      if (!known.known) known.files = []; // The connection dropped inside the list, which now starts over.
      if (message.paused) known.pausedBy.add('peer');
      else known.pausedBy.delete('peer');
      this.link.sendControl({ t: known.pausedBy.has('me') ? 'pause' : 'resume', id: known.id }); // Either may have been missed.
      if (known.approved) return this.sendAccept(known);
      if (known.status !== 'preparing') known.setStatus('offered');
      return;
    }
    if (!Number.isInteger(message.count) || message.count < 1 || message.count > MAX_FILES || !/^[\w-]{8,64}$/.test(message.id)) throw new Error('Peer sent an invalid offer');
    if (!this.peerMaySend() || this.active.length >= 32) return this.link.sendControl({ t: 'reject', id: message.id });
    const t = new Transfer({ id: message.id, ref: message.ref, direction: 'receive', files: [], bytes: message.bytes });
    t.count = message.count;
    const request = message.replyTo && this.requests.get(message.replyTo);
    if (request) {
      t.auto = true;
      this.requests.delete(message.replyTo);
      request.resolve(t);
    }
    this.transfers.set(t.id, t);
  }

  // Remote file access: off unless this user grants it, limited to chosen files, read-only and time-boxed.

  share(blobs, ttlSeconds) {
    if (!this.trusted()) throw new Error('Compare the security code with the other device first');
    const seconds = Math.min(1800, Math.max(60, ttlSeconds));
    this.shared = { expiresAtMs: Date.now() + seconds * 1000, files: new Map(blobs.map((blob) => [randomId(9), blob])) };
    return this.shared;
  }

  unshare() {
    this.shared = null;
  }

  request(message) {
    if (this.link.state !== 'connected') return Promise.reject(new Error('Not connected'));
    const rid = randomId(9);
    return new Promise((resolve, reject) => {
      this.requests.set(rid, { resolve, reject });
      setTimeout(() => { if (this.requests.delete(rid)) reject(new Error('The other device did not answer')); }, 15_000);
      this.link.sendControl({ ...message, rid });
    });
  }

  /** Lists the files the peer currently shares with this device. */
  browse() {
    return this.request({ t: 'browse' });
  }

  /** Downloads shared files; resolves with the resulting incoming transfer. */
  fetch(fileIds) {
    return this.request({ t: 'fetch', files: fileIds });
  }

  remoteAccess(message) {
    if (message.t === 'catalog' || message.t === 'denied') {
      const request = this.requests.get(message.rid);
      if (!request) return;
      this.requests.delete(message.rid);
      if (message.t === 'denied') request.reject(new Error('The other device is not sharing files right now'));
      else request.resolve({ expiresAtMs: Number(message.expiresAtMs), files: message.files.map((x) => ({ id: String(x.id), name: safeName(x.name), size: Number(x.size) })) });
      return;
    }
    const grant = this.shared && this.shared.expiresAtMs > Date.now() ? this.shared : null;
    const blobs = grant && message.t === 'fetch' && Array.isArray(message.files) ? message.files.map((id) => grant.files.get(id)) : [];
    if (!grant || !this.trusted() || !this.maySend() || (message.t === 'fetch' && (blobs.length === 0 || blobs.includes(undefined)))) {
      this.shared = grant;
      return this.link.sendControl({ t: 'denied', rid: message.rid });
    }
    if (message.t === 'fetch') return void this.send(blobs, { replyTo: message.rid });
    const files = [...grant.files].slice(0, 200).map(([id, blob]) => ({ id, name: blob.name.slice(0, 200), size: blob.size }));
    this.link.sendControl({ t: 'catalog', rid: message.rid, expiresAtMs: grant.expiresAtMs, files });
  }
}

function equal(a, b) {
  return a.length === b.length && a.every((byte, i) => byte === b[i]);
}
