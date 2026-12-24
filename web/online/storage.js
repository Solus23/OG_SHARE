/** Browser persistence: identity keys in IndexedDB, received files on disk where the browser allows it. */
const MEMORY_LIMIT = 512 * 1024 * 1024;
const STALE_MS = 24 * 3_600_000;

function database() {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open('ogshare', 1);
    request.onupgradeneeded = () => request.result.createObjectStore('kv');
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
}

function settle(request) {
  return new Promise((resolve, reject) => {
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
}

export async function openStore() {
  const db = await database();
  return {
    get: (key) => settle(db.transaction('kv').objectStore('kv').get(key)),
    set: (key, value) => settle(db.transaction('kv', 'readwrite').objectStore('kv').put(value, key)),
  };
}

let naming = Promise.resolve();
/** One at a time: two files with the same name must not both find it free. */
function uniqueHandle(directory, name) {
  const handle = naming.then(() => freeHandle(directory, name));
  naming = handle.catch(() => {});
  return handle;
}

async function freeHandle(directory, name) {
  const dot = name.lastIndexOf('.');
  const [stem, extension] = dot > 0 ? [name.slice(0, dot), name.slice(dot)] : [name, ''];
  for (let i = 0; ; i++) {
    const candidate = i === 0 ? name : `${stem} (${i})${extension}`;
    try {
      await directory.getFileHandle(candidate);
    } catch (error) {
      if (error.name === 'NotFoundError') return directory.getFileHandle(candidate, { create: true });
      throw error;
    }
  }
}

async function diskSink(directory, name, toBlob) {
  const handle = await uniqueHandle(directory, name);
  const stream = await handle.createWritable();
  const full = (error) => {
    throw error.name === 'QuotaExceededError' ? new Error('The browser ran out of storage space. Try "Save to folder" or free some space.') : error;
  };
  return {
    write: (position, data) => stream.write({ type: 'write', position, data }).catch(full),
    async close() {
      await stream.close().catch(full);
      return toBlob ? handle.getFile() : null;
    },
    async abort() {
      await stream.abort().catch(() => {});
      await directory.removeEntry(handle.name).catch(() => {});
    },
  };
}

function memorySink(file) {
  let parts = new Map();
  return {
    write: async (offset, data) => { parts.set(offset, data); },
    close: async () => new Blob([...parts].sort(([a], [b]) => a - b).map(([, data]) => data), { type: file.type }),
    abort: async () => { parts = new Map(); },
  };
}

export async function clearStaleFiles() {
  const root = await navigator.storage?.getDirectory?.().catch(() => null);
  if (!root?.keys) return;
  for await (const name of root.keys()) {
    if (Date.now() - Number(name.split('-')[1]) > STALE_MS) await root.removeEntry(name, { recursive: true }).catch(() => {});
  }
}

/**
 * Picks where an accepted transfer is written: a folder the user chose, else the browser's private disk
 * space, else memory for small transfers. Throws when the files cannot fit.
 */
export async function prepare(transfer) {
  if (transfer.directory) return (file) => diskSink(transfer.directory, file.name, false);
  const root = await navigator.storage?.getDirectory?.().catch(() => null);
  if (root && 'createWritable' in FileSystemFileHandle.prototype) {
    const { quota = 0, usage = 0 } = await navigator.storage.estimate();
    if (transfer.bytes > quota - usage) throw new Error('Not enough browser storage for these files. Try "Save to folder" or free some space.');
    const directory = await root.getDirectoryHandle(`rx-${Date.now()}-${transfer.id}`, { create: true });
    return (file) => diskSink(directory, file.name, true);
  }
  if (transfer.bytes > MEMORY_LIMIT) throw new Error('This browser can only receive up to 512 MB at a time');
  return async (file) => memorySink(file);
}
