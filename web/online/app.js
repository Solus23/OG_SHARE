import { buildInvite, OnlineClient, parseInvite } from './client.js';
import { clearStaleFiles, openStore, prepare } from './storage.js';
import qrcode from '../vendor/qrcode.js';

const $ = (id) => document.getElementById(id);
const CLOSED = {
  LEFT: 'You left the session.',
  HOST_LEFT: 'The host ended the session.',
  PEER_LEFT: 'The other device left.',
  REMOVED: 'The host removed this device.',
  EXPIRED: 'The session expired.',
};
let client;
let store;
let session = null;
let arrivingInvite = null;
let remembered = null; // The session this tab was in before a reload.
let joining = null;
let paint = new Map();
let paintInvite = null;
const received = new Set(); // Outlives the session, so files can be saved after the other device has left.
const UNREACHABLE = 'Cannot reach the OG Share server. Retrying.';
const BAD_LINK = 'This invitation link is incomplete. Ask for it again, or enter the code instead.';
const MAX_DROPPED = 2000;

function el(tag, props = {}, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (key.startsWith('on')) node.addEventListener(key.slice(2), value);
    else if (key === 'class') node.className = value;
    else if (value !== undefined && value !== false) node.setAttribute(key, value === true ? '' : value);
  }
  node.append(...children.flat().filter((child) => child !== null && child !== undefined && child !== false));
  return node;
}

const button = (label, onclick, style = 'btn-secondary', props = {}) => el('button', { type: 'button', class: `btn btn-small ${style}`, onclick: guard(onclick), ...props }, label);

function notice(text, ...extra) {
  $('notice').hidden = !text;
  $('notice').replaceChildren(...(text ? [text, ' ', ...extra] : []));
}

/** Runs a UI action and shows its failure instead of losing it. */
function guard(action) {
  return async (event) => {
    event?.preventDefault?.();
    const control = event?.currentTarget?.tagName === 'BUTTON' ? event.currentTarget : null;
    notice(null);
    if (control) control.disabled = true;
    try {
      await action(event);
    } catch (error) {
      if (error.name !== 'AbortError') notice(error.message);
    } finally {
      if (control) control.disabled = false;
    }
  };
}

function size(bytes) {
  const units = ['B', 'KB', 'MB', 'GB', 'TB'];
  let i = 0;
  while (bytes >= 1000 && i < units.length - 1) { bytes /= 1000; i++; }
  return `${i === 0 ? bytes : bytes.toFixed(1)} ${units[i]}`;
}

function duration(seconds) {
  if (seconds < 60) return `${Math.ceil(seconds)} s`;
  if (seconds < 3600) return `${Math.ceil(seconds / 60)} min`;
  return `${Math.floor(seconds / 3600)} h ${Math.ceil((seconds % 3600) / 60)} min`;
}

function defaultName() {
  const system = [['iPhone', 'iPhone'], ['iPad', 'iPad'], ['Android', 'Android'], ['Mac', 'Mac'], ['Windows', 'Windows'], ['Linux', 'Linux']];
  return `${system.find(([key]) => navigator.userAgent.includes(key))?.[1] ?? 'Web'} browser`;
}

function notify(text) {
  if (document.hidden && globalThis.Notification?.permission === 'granted') new Notification('OG Share', { body: text });
}

/** Per tab, and gone when it closes: the invitation secret must not stay on a shared computer. */
const memory = {
  read() {
    try {
      return JSON.parse(sessionStorage.getItem('session'));
    } catch {
      return null;
    }
  },
  write(value) {
    try {
      if (value) sessionStorage.setItem('session', JSON.stringify(value));
      else sessionStorage.removeItem('session');
    } catch {
      // Only reloading the page is affected.
    }
  },
};

function save(file) {
  file.saved = true;
  const url = URL.createObjectURL(file.result);
  const link = el('a', { href: url, download: file.name });
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60_000);
}

async function saveAll(files) {
  for (const file of files) {
    save(file);
    await new Promise((resolve) => setTimeout(resolve, 200)); // Browsers drop downloads that start at the same moment.
  }
}

// Session view

function link(peer) {
  const { state, path, error } = peer.link;
  if (state === 'connected') return path === 'direct' ? ['Connected directly', 'success'] : ['Connected through encrypted relay', 'success'];
  if (state === 'waiting') return ['Offline', 'neutral'];
  if (state === 'failed') return [`Cannot connect: ${error?.message ?? 'unknown reason'}`, 'warning'];
  return ['Connecting', 'info'];
}

function inviteView() {
  paintInvite = null;
  const { invite } = session;
  const open = session.isManager && invite?.numericCode && !(session.kind === 'pair' && session.peers.size > 0) && invite.inviteExpiresAtMs > Date.now();
  if (!open) return null;
  const url = buildInvite(new URL('./connect', location.href).href, { sessionId: session.id, token: invite.token, secret: invite.secret });
  const qr = qrcode(0, 'M');
  qr.addData(url);
  qr.make();
  const count = qr.getModuleCount();
  let path = '';
  for (let y = 0; y < count; y++) for (let x = 0; x < count; x++) if (qr.isDark(y, x)) path += `M${x} ${y}h1v1h-1z`;
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', `0 0 ${count} ${count}`);
  svg.setAttribute('class', 'qr');
  svg.setAttribute('role', 'img');
  svg.setAttribute('aria-label', 'QR code with the invitation link');
  const shape = document.createElementNS('http://www.w3.org/2000/svg', 'path');
  shape.setAttribute('d', path);
  svg.append(shape);
  const code = `${invite.numericCode.slice(0, 4)} ${invite.numericCode.slice(4)}`;
  const expiry = el('p', { class: 'muted' });
  paintInvite = () => {
    const left = invite.inviteExpiresAtMs - Date.now();
    if (left <= 0) return render();
    expiry.textContent = `Expires in ${Math.max(1, Math.round(left / 60_000))} min. Anyone with the link can connect, so send it only to the person you mean.`;
  };
  paintInvite();
  return el('div', { class: 'recommended-panel invite' }, svg, el('div', {},
    el('span', { class: 'muted' }, 'Scan the QR code, open the link, or enter this code on the other device'),
    el('strong', { class: 'big-code', id: 'invite-code' }, code),
    el('div', { class: 'actions' },
      button('Copy link', async (event) => {
        const control = event.currentTarget;
        try {
          await navigator.clipboard.writeText(url);
        } catch {
          prompt('Copy this link:', url); // The browser refused access to the clipboard.
          return;
        }
        control.textContent = 'Link copied';
      }, 'btn-primary', { id: 'copy-link', 'data-link': url }),
      navigator.share ? button('Share link', () => navigator.share({ title: 'OG Share invitation', url })) : null),
    expiry));
}

function requestView(peer) {
  return el('li', {},
    el('div', { class: 'grow' }, el('strong', {}, peer.displayName), el('p', { class: 'muted' }, 'wants to join')),
    button('Let in', () => session.approve(peer.deviceId, true), 'btn-primary'),
    session.kind === 'room' ? button('View only', () => session.approve(peer.deviceId, true, 'VIEWER')) : null,
    button('Decline', () => session.approve(peer.deviceId, false)));
}

function verifyView(peer) {
  if (!peer.link.sas) return null;
  return el('div', { class: 'verify' },
    el('span', { class: 'muted' }, 'Check that the other device shows the same security code'),
    el('strong', { class: 'big-code' }, `${peer.link.sas.slice(0, 3)} ${peer.link.sas.slice(3)}`),
    el('div', { class: 'actions' },
      button('Codes match', () => session.confirm(peer), 'btn-primary'),
      button('They are different', async () => {
        await session.leave();
        notice('Session closed. Different codes can mean someone is interfering with the connection. Create a new invitation and send it as a link.');
      })));
}

function transferStatus(t) {
  const who = t.direction === 'send';
  switch (t.status) {
    case 'offered': return who ? 'Waiting for the other device to accept' : `${size(t.bytes)}. Accept to start.`;
    case 'preparing': return 'Preparing';
    case 'active': {
      const speed = t.bytesPerSecond;
      const eta = t.etaSeconds;
      return `${size(t.done)} of ${size(t.bytes)}${speed > 0 ? `, ${size(speed)}/s` : ''}${eta !== null ? `, ${duration(eta)} left` : ''}`;
    }
    case 'paused': return `Paused ${t.pausedBy.has('me') ? 'by you' : 'by the other device'} at ${size(t.done)} of ${size(t.bytes)}`;
    case 'interrupted': return `Connection lost at ${size(t.done)} of ${size(t.bytes)}. Continues when the device is back.`;
    case 'completed': return `${who ? 'Sent' : 'Received'} and verified, ${size(t.bytes)}${t.averageBytesPerSecond > 0 ? ` at ${size(t.averageBytesPerSecond)}/s` : ''}`;
    case 'rejected': return who ? 'Declined by the other device' : 'Declined';
    case 'cancelled': return 'Cancelled';
    default: return `Failed: ${t.error ?? 'unknown reason'}`;
  }
}

function transferView(peer, t) {
  const { transfers } = peer;
  const title = t.files.length === 1 ? t.files[0].name : `${t.files.length} files`;
  const status = el('p', { class: 'muted' });
  const bar = el('progress', { max: Math.max(1, t.bytes), 'aria-label': `Progress of ${title}` });
  const update = () => {
    status.textContent = transferStatus(t);
    bar.value = t.done;
    bar.hidden = !['active', 'paused', 'interrupted'].includes(t.status);
  };
  update();
  paint.set(t, update);
  const actions = [];
  if (t.direction === 'receive' && t.status === 'offered') {
    actions.push(button('Accept', () => transfers.accept(t), 'btn-primary', { disabled: !peer.verified }));
    if (globalThis.showDirectoryPicker) {
      actions.push(button('Save to folder', async () => {
        t.directory = await showDirectoryPicker({ mode: 'readwrite' });
        await transfers.accept(t);
      }, 'btn-secondary', { disabled: !peer.verified }));
    }
    actions.push(button('Decline', () => transfers.reject(t)));
  } else if (!t.finished) {
    if (t.pausedBy.has('me')) actions.push(button('Resume', () => transfers.resume(t)));
    else if (t.status === 'active') actions.push(button('Pause', () => transfers.pause(t)));
    actions.push(button('Cancel', () => transfers.cancel(t)));
  }
  const files = t.direction === 'receive' && t.status === 'completed' ? t.files.filter((file) => file.result) : [];
  if (files.length) return receivedView(t, title, status);
  return el('li', { 'data-transfer': t.id }, el('div', { class: 'grow' }, el('strong', {}, title), status, bar), actions);
}

function receivedView(t, title, status, ...extra) {
  const files = t.files.filter((file) => file.result);
  const one = files.length === 1;
  return el('li', { 'data-transfer': t.id }, el('div', { class: 'grow' }, el('strong', {}, title), status),
    one ? button('Save', () => save(files[0]), 'btn-primary') : button('Save all', () => saveAll(files), 'btn-primary'), extra,
    one ? null : el('ul', { class: 'rows files' }, files.map((file) => el('li', {}, el('span', { class: 'grow' }, file.name), button('Save', () => save(file))))));
}

/** Files from devices that are no longer on screen. */
function keptView() {
  const shown = session ? [...session.peers.values()].map((peer) => peer.transfers.transfers) : [];
  const kept = [...received].filter((t) => !shown.some((transfers) => transfers.has(t.id)));
  $('received').hidden = kept.length === 0;
  $('received').replaceChildren(...(kept.length === 0 ? [] : [
    el('h2', {}, 'Received files'),
    el('p', { class: 'muted' }, 'Save them before you close this page.'),
    el('ul', { class: 'rows' }, kept.reverse().map((t) => receivedView(t, t.files.length === 1 ? t.files[0].name : `${t.files.length} files`,
      el('p', { class: 'muted' }, size(t.bytes)),
      button('Remove', () => {
        received.delete(t);
        for (const file of t.files) file.sink?.then((sink) => sink.abort()).catch(() => {});
        render();
      })))),
  ]));
}

/** Files of a drop, including those inside folders. Must start before the drop event ends. */
async function droppedFiles(transfer) {
  const entries = [...transfer.items].map((item) => item.webkitGetAsEntry?.()).filter(Boolean);
  if (!entries.some((entry) => entry.isDirectory)) return [...transfer.files];
  const files = [];
  const walk = async (entry) => {
    if (files.length > MAX_DROPPED) return; // Sending reports the limit.
    if (entry.isFile) return void files.push(await new Promise((resolve, reject) => entry.file(resolve, reject)));
    const reader = entry.createReader();
    for (;;) { // Browsers list a folder in portions.
      const batch = await new Promise((resolve, reject) => reader.readEntries(resolve, reject));
      if (batch.length === 0) return;
      for (const inner of batch) await walk(inner);
    }
  };
  for (const entry of entries) await walk(entry);
  if (files.length === 0) throw new Error('That folder has no files');
  return files;
}

function pickFiles() {
  return new Promise((resolve) => {
    const input = el('input', { type: 'file', multiple: true });
    input.addEventListener('change', () => resolve([...input.files]));
    input.addEventListener('cancel', () => resolve([]));
    input.click();
  });
}

async function browse(peer) {
  peer.catalog = null;
  try {
    peer.catalog = await peer.transfers.browse();
  } finally {
    render();
  }
}

function toolsView(peer) {
  const { transfers } = peer;
  const shared = transfers.shared && transfers.shared.expiresAtMs > Date.now() ? transfers.shared : null;
  return el('div', { class: 'peer-tools' },
    session.role === 'VIEWER' ? null : shared
      ? button(`Stop sharing ${shared.files.size} file${shared.files.size === 1 ? '' : 's'}`, () => { transfers.unshare(); render(); })
      : button('Let this device browse files', async () => {
        const files = await pickFiles();
        if (files.length) transfers.share(files, 1800);
        render();
      }, 'btn-secondary', { title: 'Shares only the files you pick, for 30 minutes' }),
    button('See shared files', () => browse(peer)),
    client.trusted.has(peer.id) ? null : button('Save device', async () => {
      await client.addContact(peer);
      render();
      notice(`${peer.name} is saved. It appears under Saved devices once that device saves this one too.`);
    }),
    session.kind === 'room' && session.isManager && peer.role !== 'HOST' ? [
      button(peer.role === 'VIEWER' ? 'Allow sending' : 'Make view only', () => session.setRole(peer.id, peer.role === 'VIEWER' ? 'SENDER' : 'VIEWER')),
      button('Remove', () => session.removePeer(peer.id)),
    ] : null);
}

function catalogView(peer) {
  if (!peer.catalog) return null;
  return el('ul', { class: 'rows', 'aria-label': 'Shared files' }, peer.catalog.files.map((file) => el('li', {},
    el('div', { class: 'grow' }, el('strong', {}, file.name), el('p', { class: 'muted' }, size(file.size))),
    button('Download', () => peer.transfers.fetch([file.id])))));
}

function peerView(peer) {
  const [text, tone] = link(peer);
  const connected = peer.link.state === 'connected';
  const send = guard(async (event) => {
    const files = event.type === 'drop' ? await droppedFiles(event.dataTransfer) : await pickFiles();
    if (files.length) peer.transfers.send(files);
  });
  const drop = el('div', {
    class: 'drop',
    ondragover: (event) => { event.preventDefault(); drop.classList.add('over'); },
    ondragleave: () => drop.classList.remove('over'),
    ondrop: (event) => { drop.classList.remove('over'); send(event); },
  }, el('button', { type: 'button', class: 'btn btn-primary send-files', onclick: send }, 'Choose files to send'), el('p', { class: 'muted' }, 'or drop them here'));
  const transfers = [...peer.transfers.transfers.values()].filter((t) => t.direction === 'send' || t.known).reverse();
  return el('article', { class: 'recommended-panel peer', 'data-peer': peer.id },
    el('div', { class: 'peer-head' }, el('h2', {}, peer.name), el('span', { class: `badge badge-${tone}` }, text)),
    connected && !peer.verified ? verifyView(peer) : null,
    peer.verified && session.role !== 'VIEWER' ? drop : null,
    connected && peer.verified ? toolsView(peer) : null,
    catalogView(peer),
    transfers.length ? el('ul', { class: 'rows' }, transfers.map((t) => transferView(peer, t))) : null);
}

/** Rebuilding the view must not throw keyboard and screen reader users back to the top of the page. */
function keepFocus(rebuild) {
  const { activeElement } = document;
  const place = (node) => [node.closest('[data-peer]')?.dataset.peer, node.closest('[data-transfer]')?.dataset.transfer].join();
  const before = $('session').contains(activeElement) && activeElement.tagName === 'BUTTON' ? { place: place(activeElement), label: activeElement.textContent } : null;
  rebuild();
  if (!before) return;
  const near = [...$('session').querySelectorAll('button')].filter((node) => place(node) === before.place);
  // "Pause" turns into "Resume", so fall back to the first button of the same row.
  (near.find((node) => node.textContent === before.label) ?? (before.place === ',' ? null : near[0]))?.focus();
}

let scheduled = false;
function render() {
  if (scheduled) return;
  scheduled = true;
  // A microtask batch, not an animation frame: background tabs must keep updating too.
  queueMicrotask(() => {
    scheduled = false;
    $('home').hidden = session !== null || remembered !== null;
    $('session').hidden = session === null;
    keptView();
    if (!session) return;
    memory.write(session.saved());
    paint = new Map();
    const peers = [...session.peers.values()];
    keepFocus(() => $('session').replaceChildren(
      el('div', { class: 'session-head' },
        el('h1', {}, session.kind === 'room' ? `Room with ${peers.length + 1} device${peers.length ? 's' : ''}` : peers.length ? 'Connected session' : 'Invite a device'),
        el('div', { class: 'actions' },
          globalThis.Notification?.permission === 'default' ? button('Notify me', async () => { await Notification.requestPermission(); render(); }) : null,
          button(session.role === 'HOST' ? 'End session' : 'Leave', () => session.leave()))),
      ...[inviteView(), session.pending.length ? el('ul', { class: 'rows', 'aria-label': 'Join requests' }, session.pending.map(requestView)) : null].filter(Boolean),
      ...peers.map(peerView),
    ));
  });
}

setInterval(() => {
  if (!session) return;
  for (const [t, update] of paint) if (!t.finished) update();
  paintInvite?.();
}, 500);

let wakeLock = null;
async function keepAwake() {
  const busy = session && [...session.peers.values()].some((p) => p.transfers.active.some((t) => t.status === 'active'));
  if (busy && !wakeLock && navigator.wakeLock && !document.hidden) {
    wakeLock = await navigator.wakeLock.request('screen').catch(() => null);
    wakeLock?.addEventListener('release', () => { wakeLock = null; });
  } else if (!busy) wakeLock?.release();
}

function enter(next) {
  joining?.abort();
  session = next;
  history.replaceState(null, '', location.pathname); // The invitation secret must not linger in the address bar.
  next.on('change', render);
  next.on('peer', render);
  next.on('transferChange', ({ transfer }) => {
    if (transfer.direction === 'receive' && transfer.status === 'completed' && transfer.files.some((file) => file.result)) received.add(transfer);
    render();
    keepAwake();
  });
  next.on('transfer', ({ peer, transfer }) => {
    render();
    if (transfer.direction === 'receive') notify(`${peer.name} wants to send ${transfer.files.length === 1 ? transfer.files[0].name : `${transfer.files.length} files`}`);
  });
  next.on('joinRequest', (peer) => notify(`${peer.displayName} wants to join`));
  next.on('closed', (reason) => {
    session = null;
    memory.write(null);
    render();
    notice(CLOSED[reason] ?? 'The session ended.');
    refreshContacts();
  });
  render();
}

async function join(invite) {
  joining?.abort();
  const stop = new AbortController();
  joining = stop;
  try {
    const next = await client.join(invite, {
      signal: stop.signal,
      onPending: () => notice('Waiting for the other device to let you in.', button('Cancel', () => stop.abort())),
    });
    joining = null;
    notice(null);
    enter(next);
  } finally {
    if (joining === stop) joining = null;
  }
}

/** After a reload. Files that were still being sent from this page are gone, but the devices reconnect. */
async function comeBack(saved) {
  try {
    const next = await client.restore(saved);
    remembered = null;
    enter(next);
  } catch (error) {
    if (error.code === 'OFFLINE') return; // Tried again once the server is back.
    remembered = null;
    memory.write(null);
    render();
    notice('The session ended while this page was closed.');
  }
}

async function refreshContacts() {
  if (client.signal.state !== 'online') return;
  const contacts = await client.contacts().catch(() => []);
  $('contacts').hidden = contacts.length === 0;
  $('contact-list').replaceChildren(...contacts.map((contact) => el('li', {},
    el('div', { class: 'grow' }, el('strong', {}, contact.displayName), el('p', { class: 'muted' }, contact.online ? 'Online' : 'Offline')),
    button('Invite', async () => {
      const created = await client.createSession({ kind: 'pair' });
      enter(created);
      await created.inviteDevice(contact.id);
    }, 'btn-primary'),
    button('Forget', async () => { await client.removeContact(contact.id); await refreshContacts(); }))));
}

async function showHistory() {
  if (!client.options.history || client.signal.state !== 'online') return $('history').replaceChildren();
  const items = await client.history().catch(() => []);
  $('history').replaceChildren(
    el('ul', { class: 'rows' }, items.map((item) => el('li', {}, el('span', { class: 'grow' },
      `${new Date(item.createdAtMs).toLocaleString()}: ${item.direction === 'send' ? 'sent' : 'received'} ${size(item.transferredBytes)}, ${item.status}`)))),
    items.length ? button('Clear history', async () => { await client.clearHistory(); await showHistory(); }) : '');
}

function serverState(state) {
  const text = { online: ['Online', 'success'], connecting: ['Connecting', 'info'], replaced: ['Open in another tab', 'warning'], closed: ['Offline', 'neutral'] }[state];
  $('server-state').textContent = text[0];
  $('server-state').className = `badge badge-${text[1]}`;
  if (state === 'replaced') notice('OG Share is open in another tab. Reload this page to use it here.');
  for (const id of ['create-pair', 'create-room']) $(id).disabled = state !== 'online';
  if (state !== 'online') return;
  if ($('notice').textContent.trim() === UNREACHABLE) notice(null);
  refreshContacts();
  if (session) return;
  if (arrivingInvite) {
    const invite = arrivingInvite;
    arrivingInvite = null;
    guard(() => join(invite))();
  } else if (remembered) comeBack(remembered);
}

/** Opens the invitation in the address bar, if there is one. */
function readAddress() {
  if (location.hash.length < 2) return;
  const invite = parseInvite(location.hash);
  if (invite && !session) {
    remembered = null;
    if (client.signal.state === 'online') return void guard(() => join(invite))();
    arrivingInvite = invite;
    return;
  }
  history.replaceState(null, '', location.pathname);
  notice(invite ? 'Leave this session before you open another invitation.' : BAD_LINK);
}

async function start() {
  if (!globalThis.crypto?.subtle || !globalThis.indexedDB) throw new Error('This browser cannot encrypt files on this page. Open it over https in an up-to-date browser.');
  const { apiBase } = await fetch('./config.json', { cache: 'no-store' }).then((r) => r.json()).catch(() => { throw new Error('The page could not be loaded completely. Check your connection and reload.'); });
  if (apiBase === null) {
    $('server-state').textContent = 'Not available';
    return notice('Online sharing is not available on this site yet. The OG Share app works without it on the same Wi-Fi or by QR code.');
  }
  store = await openStore();
  const settings = { name: defaultName(), relay: true, history: false, ...(await store.get('settings')) };
  $('device-name').value = settings.name;
  $('allow-relay').checked = settings.relay;
  $('keep-history').checked = settings.history;

  client = await OnlineClient.create({
    baseUrl: apiBase || location.origin,
    device: { displayName: settings.name, platform: 'web' },
    platform: { WebSocket, RTCPeerConnection: globalThis.RTCPeerConnection, store, prepare },
    options: { relay: settings.relay, history: settings.history },
  });
  client.on('state', serverState);
  client.on('presence', refreshContacts);
  client.on('invite', (invite) => {
    if (session) return;
    notify(`${invite.hostName} invites you to connect`);
    notice(`${invite.hostName} invites you to connect.`, button('Join', () => join({ sessionId: invite.sessionId }), 'btn-primary'));
  });

  $('create-pair').addEventListener('click', guard(async () => enter(await client.createSession({ kind: 'pair' }))));
  $('create-room').addEventListener('click', guard(async () => enter(await client.createSession({ kind: 'room', ttlSeconds: 3600 }))));
  $('join-form').addEventListener('submit', guard(() => join({ code: $('join-code').value.trim() })));
  $('save-settings').addEventListener('click', guard(async () => {
    await store.set('settings', { name: $('device-name').value.trim() || defaultName(), relay: $('allow-relay').checked, history: $('keep-history').checked });
    location.reload();
  }));
  document.querySelector('.settings').addEventListener('toggle', showHistory);
  addEventListener('beforeunload', (event) => {
    const unsaved = [...received].some((t) => t.files.some((file) => file.result && !file.saved));
    if (unsaved || (session && [...session.peers.values()].some((p) => p.transfers.active.length))) event.preventDefault();
  });
  addEventListener('hashchange', readAddress);
  document.addEventListener('visibilitychange', keepAwake); // The browser drops the lock when the page is hidden.
  // A file dropped beside the target would otherwise replace this page and end the session.
  for (const type of ['dragover', 'drop']) addEventListener(type, (event) => event.preventDefault());

  clearStaleFiles().catch(() => {});
  remembered = memory.read();
  readAddress();
  render();
  if (arrivingInvite && /android/i.test(navigator.userAgent)) {
    $('open-app-link').href = `ogshare://online${location.hash}`;
    $('open-app').hidden = false;
  }
  await client.connect().catch(() => notice(UNREACHABLE));
}

guard(start)();
