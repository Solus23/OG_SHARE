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
let paint = new Map();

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

function notice(text) {
  $('notice').hidden = !text;
  $('notice').textContent = text ?? '';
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

function save(file) {
  const url = URL.createObjectURL(file.result);
  const link = el('a', { href: url, download: file.name });
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60_000);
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
  const minutes = Math.max(1, Math.round((invite.inviteExpiresAtMs - Date.now()) / 60_000));
  return el('div', { class: 'recommended-panel invite' }, svg, el('div', {},
    el('span', { class: 'muted' }, 'Scan the QR code, open the link, or enter this code on the other device'),
    el('strong', { class: 'big-code', id: 'invite-code' }, code),
    el('div', { class: 'actions' },
      button('Copy link', async (event) => {
        const control = event.currentTarget;
        await navigator.clipboard.writeText(url);
        control.textContent = 'Link copied';
      }, 'btn-primary', { id: 'copy-link', 'data-link': url }),
      navigator.share ? button('Share link', () => navigator.share({ title: 'OG Share invitation', url })) : null),
    el('p', { class: 'muted' }, `Expires in ${minutes} min. Anyone with the link can connect, so send it only to the person you mean.`)));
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
  if (t.direction === 'receive' && t.status === 'completed') {
    const saved = t.files.filter((file) => file.result);
    if (saved.length === 1) actions.push(button('Save', () => save(saved[0]), 'btn-primary'));
    else if (saved.length) {
      return el('li', {}, el('div', { class: 'grow' }, el('strong', {}, title), status),
        el('ul', { class: 'rows grow' }, saved.map((file) => el('li', {}, el('span', { class: 'grow' }, file.name), button('Save', () => save(file))))));
    }
  }
  return el('li', {}, el('div', { class: 'grow' }, el('strong', {}, title), status, bar), actions);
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
  const catalog = await peer.transfers.browse();
  peer.catalog = catalog;
  render();
}

function toolsView(peer) {
  const { transfers } = peer;
  const shared = transfers.shared && transfers.shared.expiresAtMs > Date.now() ? transfers.shared : null;
  return el('div', { class: 'peer-tools' },
    shared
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
    const files = event.type === 'drop' ? [...event.dataTransfer.files] : await pickFiles();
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

let scheduled = false;
function render() {
  if (scheduled) return;
  scheduled = true;
  // A microtask batch, not an animation frame: background tabs must keep updating too.
  queueMicrotask(() => {
    scheduled = false;
    $('home').hidden = session !== null;
    $('session').hidden = session === null;
    if (!session) return;
    paint = new Map();
    const peers = [...session.peers.values()];
    $('session').replaceChildren(
      el('div', { class: 'session-head' },
        el('h1', {}, session.kind === 'room' ? `Room with ${peers.length + 1} device${peers.length ? 's' : ''}` : peers.length ? 'Connected session' : 'Invite a device'),
        el('div', { class: 'actions' },
          globalThis.Notification?.permission === 'default' ? button('Notify me', async () => { await Notification.requestPermission(); render(); }) : null,
          button(session.role === 'HOST' ? 'End session' : 'Leave', () => session.leave()))),
      ...[inviteView(), session.pending.length ? el('ul', { class: 'rows', 'aria-label': 'Join requests' }, session.pending.map(requestView)) : null].filter(Boolean),
      ...peers.map(peerView),
    );
  });
}

setInterval(() => { for (const [t, update] of paint) if (!t.finished) update(); }, 500);

let wakeLock = null;
async function keepAwake() {
  const busy = session && [...session.peers.values()].some((p) => p.transfers.active.some((t) => t.status === 'active'));
  if (busy && !wakeLock && navigator.wakeLock && !document.hidden) {
    wakeLock = await navigator.wakeLock.request('screen').catch(() => null);
    wakeLock?.addEventListener('release', () => { wakeLock = null; });
  } else if (!busy) wakeLock?.release();
}

function enter(next) {
  session = next;
  history.replaceState(null, '', location.pathname); // The invitation secret must not linger in the address bar.
  next.on('change', render);
  next.on('peer', render);
  next.on('transferChange', () => { render(); keepAwake(); });
  next.on('transfer', ({ peer, transfer }) => {
    render();
    if (transfer.direction === 'receive') notify(`${peer.name} wants to send ${transfer.files.length === 1 ? transfer.files[0].name : `${transfer.files.length} files`}`);
  });
  next.on('joinRequest', (peer) => notify(`${peer.displayName} wants to join`));
  next.on('closed', (reason) => {
    session = null;
    render();
    notice(CLOSED[reason] ?? 'The session ended.');
    refreshContacts();
  });
  render();
}

async function join(invite) {
  enter(await client.join(invite, { onPending: () => notice('Waiting for the other device to let you in.') }));
  notice(null);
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
  refreshContacts();
  if (arrivingInvite && !session) {
    const invite = arrivingInvite;
    arrivingInvite = null;
    guard(() => join(invite))();
  }
}

async function start() {
  const { apiBase } = await fetch('./config.json', { cache: 'no-store' }).then((r) => r.json());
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
    notice(null);
    $('notice').hidden = false;
    $('notice').append(`${invite.hostName} invites you to connect. `, button('Join', () => join({ sessionId: invite.sessionId }), 'btn-primary'));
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
    if (session && [...session.peers.values()].some((p) => p.transfers.active.length)) event.preventDefault();
  });
  addEventListener('hashchange', () => { if (!session && parseInvite(location.hash)) guard(() => join(parseInvite(location.hash)))(); });

  clearStaleFiles().catch(() => {});
  render();
  arrivingInvite = parseInvite(location.hash);
  if (arrivingInvite && /android/i.test(navigator.userAgent)) {
    $('open-app-link').href = `ogshare://online${location.hash}`;
    $('open-app').hidden = false;
  }
  await client.connect().catch(() => notice('Cannot reach the OG Share server. Retrying.'));
}

guard(start)();
