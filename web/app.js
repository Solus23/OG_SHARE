(() => {
  'use strict';

  const ALLOWED_HOSTS = new Set([
    'github.com',
    'api.github.com',
    'objects.githubusercontent.com'
  ]);
  const SHA256_RE = /^[0-9a-fA-F]{64}$/;

  const EDITIONS = [
    {
      id: 'ANDROID_PREMIUM',
      name: 'OG Share Premium',
      platform: 'Android',
      format: 'APK / AAB',
      minOs: 'Android 12 (API 31+)',
      arch: 'arm64-v8a',
      summary: 'Liquid glass UI, layered reflections, AGSL shaders on capable GPUs.',
      channelNote: 'Separate package ID (com.ogshare.app.premium).'
    },
    {
      id: 'ANDROID_PERFORMANCE',
      name: 'OG Share Performance',
      platform: 'Android',
      format: 'APK / AAB',
      minOs: 'Android 8.0 (API 26+)',
      arch: 'arm64-v8a, armeabi-v7a',
      summary: 'Neomorphic baseline with restrained glass islands (Galaxy A14 5G reference).',
      channelNote: 'Primary baseline Android build.'
    },
    {
      id: 'ANDROID_COMPATIBILITY',
      name: 'OG Share Compatibility',
      platform: 'Android',
      format: 'APK',
      minOs: 'Android 7.0 (API 24+)',
      arch: 'arm64-v8a, armeabi-v7a',
      summary: 'Lightweight high-contrast surfaces for older or memory-constrained devices.',
      channelNote: 'Full OSP v1.0 protocol compatibility.'
    },
    {
      id: 'IOS_IPADOS',
      name: 'OG Share for iOS & iPadOS',
      platform: 'Apple',
      format: 'Unsigned IPA (Sideload)',
      minOs: 'iOS / iPadOS 17+',
      arch: 'arm64',
      summary: 'Universal SwiftUI app with strict TLS 1.3 Network.framework, Bonjour, and EdgeDrop Auto-Detect.',
      channelNote: 'Unofficial direct install via AltStore, SideStore, or Sideloadly (7-day refresh on free Apple IDs).'
    },
    {
      id: 'WINDOWS',
      name: 'OG Share for Windows',
      platform: 'Windows',
      format: 'EXE Setup / Portable',
      minOs: 'Windows 10 / 11',
      arch: 'x64',
      summary: 'Desktop companion with OSP v1.0.0 TLS 1.3 LAN engine and EdgeDrop Auto-Detect.',
      channelNote: 'Unsigned direct installer — click More info → Run anyway in SmartScreen.'
    },
    {
      id: 'MACOS',
      name: 'OG Share for macOS',
      platform: 'macOS',
      format: 'DMG / ZIP',
      minOs: 'macOS 12+',
      arch: 'arm64, x64',
      summary: 'Universal desktop companion with OSP v1.0.0 TLS 1.3 LAN engine and EdgeDrop Auto-Detect.',
      channelNote: 'Unsigned direct build — right-click → Open on first launch to bypass Gatekeeper.'
    },
    {
      id: 'LINUX',
      name: 'OG Share for Linux',
      platform: 'Linux',
      format: 'AppImage / DEB',
      minOs: 'Modern 64-bit Linux',
      arch: 'x64',
      summary: 'Wayland & X11 desktop companion with OSP v1.0.0 TLS 1.3 LAN engine and EdgeDrop Auto-Detect.',
      channelNote: 'Direct install — chmod +x the AppImage or install the .deb package.'
    },
    {
      id: 'WEB_RECEIVER',
      name: 'OG Share Web Receiver',
      platform: 'Web',
      format: 'Browser App',
      minOs: 'Modern evergreen browsers',
      arch: 'Browser',
      summary: 'Send and receive files in the browser, with nothing to install.',
      channelNote: 'Keep the tab open during a transfer. Uses the online server.'
    }
  ];

  const PLATFORMS = ['All', 'Android', 'Apple', 'Windows', 'macOS', 'Linux', 'Web'];

  let activeFilter = 'All';
  let releaseManifest = { version: '1.0.0', channel: 'development', artifacts: [] };
  let recommendation = detectEnvironment();
  let onlineConfigured = false;
  let onlineBadge = { label: 'CHECKING SERVER', cls: 'badge badge-neutral' };

  function detectEnvironment() {
    const ua = (navigator.userAgent || '').toLowerCase();
    const hints = navigator.userAgentData;
    const platformHint = hints && typeof hints.platform === 'string'
      ? hints.platform.toLowerCase()
      : '';
    const isAndroid = ua.includes('android') || platformHint === 'android';
    const isAppleMobile = ua.includes('iphone') || ua.includes('ipad') || ua.includes('ipod') || platformHint === 'ios';
    const isWindows = ua.includes('windows') || ua.includes('win64') || ua.includes('win32') || platformHint === 'windows';
    const isMac = ua.includes('macintosh') || ua.includes('mac os x') || platformHint === 'macos';
    const isLinux = ua.includes('linux') || ua.includes('x11') || platformHint === 'linux';

    if (isAndroid) {
      const lowMem = typeof navigator.deviceMemory === 'number' && navigator.deviceMemory <= 2;
      if (lowMem) {
        return {
          editionId: 'ANDROID_COMPATIBILITY',
          platformLabel: 'Android (Low-Memory)',
          reason: 'Compatibility edition recommended for memory-constrained Android devices.'
        };
      }
      return {
        editionId: 'ANDROID_PERFORMANCE',
        platformLabel: 'Android',
        reason: 'Android Performance recommended as the balanced neomorphic baseline.'
      };
    }
    if (isAppleMobile) {
      return {
        editionId: 'IOS_IPADOS',
        platformLabel: 'iOS / iPadOS',
        reason: 'Unsigned IPA for sideloading via AltStore, SideStore, or Sideloadly.'
      };
    }
    if (isWindows) {
      return {
        editionId: 'WINDOWS',
        platformLabel: 'Windows',
        reason: 'Direct Windows EXE installer / portable build recommended.'
      };
    }
    if (isMac) {
      return {
        editionId: 'MACOS',
        platformLabel: 'macOS',
        reason: 'Direct macOS Universal DMG / ZIP build recommended.'
      };
    }
    if (isLinux) {
      return {
        editionId: 'LINUX',
        platformLabel: 'Linux',
        reason: 'Direct Linux AppImage / DEB package recommended.'
      };
    }
    return {
      editionId: 'WEB_RECEIVER',
      platformLabel: 'Browser / Unknown OS',
      reason: 'Browser Web Receiver recommended when platform cannot be detected.'
    };
  }

  function validateReleaseUrl(rawUrl) {
    if (typeof rawUrl !== 'string' || !rawUrl.trim()) return null;
    try {
      const parsed = new URL(rawUrl.trim());
      if (parsed.protocol !== 'https:') return null;
      if (parsed.username || parsed.password) return null;
      if (!ALLOWED_HOSTS.has(parsed.hostname.toLowerCase())) return null;
      return parsed.toString();
    } catch {
      return null;
    }
  }

  function findArtifact(editionId) {
    const list = Array.isArray(releaseManifest.artifacts) ? releaseManifest.artifacts : [];
    return list.find((item) => item && item.id === editionId) || null;
  }

  function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (typeof text === 'string') node.textContent = text;
    return node;
  }

  function showToast(msg) {
    const toast = document.getElementById('toast');
    if (!toast) return;
    toast.textContent = msg;
    window.clearTimeout(showToast._timer);
    showToast._timer = window.setTimeout(() => {
      toast.textContent = '';
    }, 3200);
  }

  function copyChecksum(hash) {
    if (navigator.clipboard && typeof navigator.clipboard.writeText === 'function') {
      navigator.clipboard.writeText(hash).then(
        () => showToast('SHA-256 checksum copied.'),
        () => showToast('Clipboard permission blocked.')
      );
    } else {
      showToast('Clipboard API unavailable in this browser.');
    }
  }

  function formatBytes(bytes) {
    if (typeof bytes !== 'number' || !Number.isFinite(bytes) || bytes <= 0) return null;
    const mb = bytes / (1024 * 1024);
    return mb >= 1 ? `${mb.toFixed(1)} MB` : `${Math.round(bytes / 1024)} KB`;
  }

  function buildStatusBadge(artifact) {
    const safeUrl = artifact ? validateReleaseUrl(artifact.url) : null;
    if (safeUrl && artifact.status === 'debug-build') {
      return { label: 'DEBUG CI BUILD', cls: 'badge badge-warning' };
    }
    if (safeUrl && artifact.status === 'unsigned-preview') {
      return { label: 'DIRECT INSTALL (UNSIGNED)', cls: 'badge badge-warning' };
    }
    if (safeUrl && artifact.status === 'unsigned-ipa') {
      return { label: 'SIDELOAD IPA', cls: 'badge badge-warning' };
    }
    if (safeUrl) {
      return { label: 'VERIFIED RELEASE', cls: 'badge badge-success' };
    }
    return { label: 'COMING SOON', cls: 'badge badge-neutral' };
  }

  function renderEditionActions(container, artifact) {
    const safeUrl = artifact ? validateReleaseUrl(artifact.url) : null;
    const validSha = artifact && typeof artifact.sha256 === 'string' && SHA256_RE.test(artifact.sha256)
      ? artifact.sha256
      : null;

    if (safeUrl) {
      const link = el('a', 'btn btn-primary', 'Download from GitHub');
      link.href = safeUrl;
      link.rel = 'noopener noreferrer';
      link.target = '_blank';
      container.appendChild(link);
    } else {
      const btn = el('button', 'btn btn-disabled', 'Awaiting GitHub Release');
      btn.type = 'button';
      btn.disabled = true;
      container.appendChild(btn);
    }

    if (validSha) {
      const copyBtn = el('button', 'btn btn-secondary', 'Copy SHA-256');
      copyBtn.type = 'button';
      copyBtn.addEventListener('click', () => copyChecksum(validSha));
      container.appendChild(copyBtn);
    }
  }

  function renderWebAction(container) {
    const link = el('a', onlineConfigured ? 'btn btn-primary' : 'btn btn-secondary', 'Open Web Receiver');
    link.href = './connect';
    container.appendChild(link);
  }

  function renderEditionCard(edition, isRecommended) {
    const artifact = findArtifact(edition.id);
    const isWeb = edition.id === 'WEB_RECEIVER';
    const badgeInfo = isWeb ? onlineBadge : buildStatusBadge(artifact);
    const card = el('article', isRecommended ? 'edition-card is-recommended' : 'edition-card');

    const top = el('div', 'edition-top');
    const titleWrap = el('div');
    titleWrap.appendChild(el('h3', '', edition.name));
    titleWrap.appendChild(el('span', 'label-small', `${edition.platform.toUpperCase()} · ${edition.format}`));
    top.appendChild(titleWrap);
    top.appendChild(el('span', badgeInfo.cls, badgeInfo.label));
    card.appendChild(top);

    card.appendChild(el('p', 'muted', edition.summary));

    const meta = el('div', 'meta-list');
    const addRow = (k, v) => {
      const row = el('div', 'meta-row');
      row.appendChild(el('span', 'meta-key', k));
      row.appendChild(el('span', 'meta-val', v));
      meta.appendChild(row);
    };
    addRow('Min OS', edition.minOs);
    addRow('Arch', edition.arch);
    const sizeLabel = artifact ? formatBytes(artifact.sizeBytes) : null;
    if (sizeLabel) addRow('Size', sizeLabel);
    card.appendChild(meta);

    if (artifact && typeof artifact.sha256 === 'string' && SHA256_RE.test(artifact.sha256)) {
      card.appendChild(el('div', 'hash-box', `SHA-256: ${artifact.sha256.slice(0, 20)}…${artifact.sha256.slice(-12)}`));
    } else {
      card.appendChild(el('p', 'muted', edition.channelNote));
    }

    const actions = el('div', 'actions');
    if (isWeb) renderWebAction(actions);
    else renderEditionActions(actions, artifact);
    card.appendChild(actions);

    return card;
  }

  function renderFilters() {
    const host = document.getElementById('platform-filters');
    if (!host) return;
    host.textContent = '';
    for (const platform of PLATFORMS) {
      const btn = el('button', platform === activeFilter ? 'chip active' : 'chip', platform);
      btn.type = 'button';
      btn.setAttribute('aria-pressed', String(platform === activeFilter));
      btn.addEventListener('click', () => {
        activeFilter = platform;
        renderFilters();
        renderGrid();
      });
      host.appendChild(btn);
    }
  }

  function renderRecommended() {
    const label = document.getElementById('detected-platform-label');
    const reason = document.getElementById('recommended-reason');
    const channel = document.getElementById('release-channel-badge');
    const recHost = document.getElementById('recommended-card');

    if (label) label.textContent = recommendation.platformLabel;
    if (reason) reason.textContent = recommendation.reason;
    if (channel) {
      const ch = typeof releaseManifest.channel === 'string' ? releaseManifest.channel.toUpperCase() : 'DEV';
      const ver = typeof releaseManifest.version === 'string' ? releaseManifest.version : '1.0.0';
      channel.textContent = `V${ver} · ${ch}`;
      channel.className = ch === 'STABLE' ? 'badge badge-success' : 'badge badge-info';
    }
    if (!recHost) return;
    recHost.textContent = '';
    const edition = EDITIONS.find((e) => e.id === recommendation.editionId) || EDITIONS[1];
    recHost.appendChild(renderEditionCard(edition, true));
  }

  function renderGrid() {
    const grid = document.getElementById('editions-grid');
    const count = document.getElementById('editions-count');
    if (!grid) return;
    grid.textContent = '';
    const filtered = activeFilter === 'All'
      ? EDITIONS
      : EDITIONS.filter((e) => e.platform === activeFilter);
    if (count) count.textContent = `${filtered.length} ${filtered.length === 1 ? 'EDITION' : 'EDITIONS'}`;
    for (const edition of filtered) {
      grid.appendChild(renderEditionCard(edition, edition.id === recommendation.editionId));
    }
  }

  async function loadReleaseManifest() {
    try {
      const res = await fetch('./releases.json', { cache: 'no-store' });
      if (res.ok) {
        const data = await res.json();
        if (data && typeof data === 'object' && Array.isArray(data.artifacts)) {
          releaseManifest = data;
        }
      }
    } catch {
      // Keep safe empty manifest; UI remains honest without fabricating links.
    }
    renderRecommended();
    renderGrid();
  }

  /** The backend reads GitHub Releases, so new builds appear without redeploying this site. */
  function applyLiveReleases(releases) {
    const latest = releases.find((r) => !r.prerelease) || releases[0];
    if (!latest || !Array.isArray(latest.assets)) return;
    // First match wins. The names and labels are those of build-and-release.yml.
    const builds = {
      ANDROID_PERFORMANCE: [[/^og-share-android-release\.apk$/, 'available'], [/^og-share-android-debug\.apk$/, 'debug-build']],
      WINDOWS: [[/windows-setup.*\.exe$/, 'unsigned-preview'], [/\.exe$/, 'unsigned-preview']],
      MACOS: [[/arm64.*\.dmg$/, 'unsigned-preview'], [/\.dmg$/, 'unsigned-preview']],
      LINUX: [[/\.AppImage$/, 'available'], [/\.deb$/, 'available']],
      IOS_IPADOS: [[/\.ipa$/, 'unsigned-ipa']]
    };
    const find = (id) => {
      for (const [name, status] of builds[id] || []) {
        const asset = latest.assets.find((a) => name.test(a.name));
        if (asset) return { url: asset.url, sha256: asset.sha256, sizeBytes: asset.sizeBytes, status };
      }
      return null;
    };
    releaseManifest = {
      ...releaseManifest,
      version: String(latest.version).replace(/^v/, ''),
      channel: latest.prerelease ? 'prerelease' : 'stable',
      artifacts: releaseManifest.artifacts.map((entry) => ({ ...entry, ...find(entry.id) }))
    };
  }

  function setOnlineStatus(label, cls) {
    onlineBadge = { label, cls: `badge ${cls}` };
    const badge = document.getElementById('online-status');
    if (!badge) return;
    badge.textContent = label;
    badge.className = onlineBadge.cls;
  }

  async function checkOnline() {
    let base = null;
    try {
      base = (await (await fetch('./config.json', { cache: 'no-store' })).json()).apiBase;
    } catch {
      // Treated as not configured.
    }
    if (typeof base !== 'string') return setOnlineStatus('NOT SET UP YET', 'badge-neutral');
    onlineConfigured = true;
    const get = (path) => fetch(base + path, { signal: AbortSignal.timeout(10000) }).then((r) => (r.ok ? r.json() : Promise.reject(new Error(String(r.status)))));
    await Promise.all([
      get('/healthz').then(() => setOnlineStatus('SERVER ONLINE', 'badge-success'), () => setOnlineStatus('SERVER UNREACHABLE', 'badge-warning')),
      get('/v1/releases').then((data) => applyLiveReleases(data.releases || []), () => {})
    ]);
  }

  renderFilters();
  renderRecommended();
  renderGrid();
  loadReleaseManifest().then(checkOnline).then(() => {
    renderRecommended();
    renderGrid();
  });
})();
