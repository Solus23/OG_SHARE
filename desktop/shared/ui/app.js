'use strict';

(function () {
  let csrfToken = '';
  let dragStart = null;

  const byId = (id) => document.getElementById(id);
  const el = (tag, className, text) => {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined) node.textContent = String(text);
    return node;
  };

  function formatBytes(bytes) {
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1048576) return `${(bytes / 1024).toFixed(1)} KB`;
    if (bytes < 1073741824) return `${(bytes / 1048576).toFixed(1)} MB`;
    return `${(bytes / 1073741824).toFixed(2)} GB`;
  }

  async function postJson(url, body) {
    const res = await fetch(url, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-OgShare-Token': csrfToken
      },
      body: JSON.stringify(body)
    });
    return res.json();
  }

  function renderOffers(offers) {
    const box = byId('offersList');
    box.replaceChildren();
    if (!offers.length) {
      box.textContent = 'No pending offers.';
      return;
    }
    for (const offer of offers) {
      const row = el('div', 'item');
      const info = el('div');
      info.append(
        el('strong', '', `${offer.fileName} (${formatBytes(offer.totalSizeBytes)})`),
        el('div', 'muted', `From ${offer.peerDisplayName} · SAS: ${offer.sasCode} · Key: ${offer.peerFingerprintPrefix}`)
      );
      const actions = el('div', 'actions');
      const accept = el('button', 'btn primary', 'Accept');
      accept.addEventListener('click', () => postJson('/api/offers/decision', { offerId: offer.offerId, accept: true }).then(refresh));
      const decline = el('button', 'btn danger', 'Decline');
      decline.addEventListener('click', () => postJson('/api/offers/decision', { offerId: offer.offerId, accept: false }).then(refresh));
      actions.append(accept, decline);
      row.append(info, actions);
      box.append(row);
    }
  }

  function renderReceived(files) {
    const box = byId('receivedList');
    box.replaceChildren();
    if (!files.length) {
      box.textContent = 'No files received yet.';
      return;
    }
    for (const f of files) {
      const row = el('div', 'item');
      const info = el('div');
      info.append(
        el('strong', '', `${f.fileName} (${formatBytes(f.totalSizeBytes)})`),
        el('div', 'muted', `From ${f.peerDisplayName} · SHA-256: ${String(f.sha256Hex).slice(0, 16)}… · SAS: ${f.sasCode}`)
      );
      row.append(info, el('span', 'badge', 'VERIFIED'));
      box.append(row);
    }
  }

  async function refresh() {
    const res = await fetch('/api/state', { cache: 'no-store' });
    const state = await res.json();
    csrfToken = state.token || csrfToken;
    byId('deviceTitle').textContent = state.deviceName;
    byId('platformBadge').textContent = `${state.platformName.toUpperCase()} · READY`;
    byId('lanAddrs').textContent = state.lanAddresses.length ? state.lanAddresses.join(', ') : 'Loopback only';
    byId('lanPort').textContent = String(state.lanPort);
    byId('fingerprint').textContent = state.fingerprint;
    byId('outputDir').textContent = state.outputDir;
    if (state.lastEdgeDetection) {
      byId('edgeResult').textContent = state.lastEdgeDetection.summary;
    }
    renderOffers(state.pendingOffers || []);
    renderReceived(state.receivedFiles || []);
  }

  function normPos(evt, rect) {
    return {
      x: Math.max(0, Math.min(1, (evt.clientX - rect.left) / rect.width)),
      y: Math.max(0, Math.min(1, (evt.clientY - rect.top) / rect.height))
    };
  }

  function setupEdgePad() {
    const pad = byId('edgePad');
    const dot = byId('edgeDot');
    pad.addEventListener('pointerdown', (e) => {
      pad.setPointerCapture(e.pointerId);
      const pos = normPos(e, pad.getBoundingClientRect());
      dragStart = pos;
      dot.style.left = `${pos.x * 100}%`;
      dot.style.top = `${pos.y * 100}%`;
    });
    pad.addEventListener('pointermove', (e) => {
      if (!dragStart) return;
      const pos = normPos(e, pad.getBoundingClientRect());
      dot.style.left = `${pos.x * 100}%`;
      dot.style.top = `${pos.y * 100}%`;
    });
    pad.addEventListener('pointerup', async (e) => {
      if (!dragStart) return;
      const end = normPos(e, pad.getBoundingClientRect());
      const start = dragStart;
      dragStart = null;
      const result = await postJson('/api/edgedrop/detect', {
        startX: start.x,
        startY: start.y,
        endX: end.x,
        endY: end.y
      });
      byId('edgeResult').textContent = result.summary || 'Detection complete.';
      dot.style.left = '50%';
      dot.style.top = '50%';
    });
  }

  function setupSendForm() {
    byId('sendForm').addEventListener('submit', async (e) => {
      e.preventDefault();
      const status = byId('sendStatus');
      status.textContent = 'Connecting over TLS 1.3…';
      try {
        const res = await postJson('/api/send', {
          host: byId('peerHost').value,
          port: Number(byId('peerPort').value),
          filePath: byId('localFilePath').value
        });
        status.textContent = res.ok
          ? `Sent & verified ${res.result.fileName} (SAS: ${res.result.sasCode})`
          : `Failed: ${res.error}`;
      } catch (err) {
        status.textContent = `Error: ${err.message}`;
      }
    });
  }

  setupEdgePad();
  setupSendForm();
  refresh();
  setInterval(refresh, 2500);
})();
