const DB_NAME = "chitchat_webview_cache_v1";
let dbPromise = null;
const mediaUrls = new Map();

function openDb() {
  if (dbPromise) return dbPromise;
  dbPromise = new Promise((resolve, reject) => {
    const request = indexedDB.open(DB_NAME, 1);
    request.onupgradeneeded = () => {
      const db = request.result;
      const messages = db.createObjectStore("messages", { keyPath: "id" });
      messages.createIndex("conversation_id", "conversation_id", { unique: false });
      messages.createIndex("created_at", "created_at", { unique: false });
      db.createObjectStore("media", { keyPath: "message_id" });
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error || new Error("Local cache unavailable."));
  });
  return dbPromise;
}

export async function initLocalStore() {
  try { await openDb(); return true; } catch (error) { console.warn("Local cache unavailable:", error); return false; }
}

export async function cacheMessages(messages = []) {
  if (!messages.length) return;
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction("messages", "readwrite");
    const store = tx.objectStore("messages");
    for (const message of messages) {
      if (message?.id && message?.conversation_id && message?.created_at) store.put(message);
    }
    tx.oncomplete = resolve;
    tx.onerror = () => reject(tx.error);
  });
}

export async function getCachedMessages(conversationId, limit = 150) {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const request = db.transaction("messages").objectStore("messages").index("conversation_id").getAll(IDBKeyRange.only(String(conversationId)));
    request.onsuccess = () => resolve((request.result || []).sort((a,b) => String(a.created_at).localeCompare(String(b.created_at))).slice(-Number(limit)));
    request.onerror = () => reject(request.error);
  });
}

export async function getNewestCachedMessageTime(conversationId) {
  const rows = await getCachedMessages(conversationId, 1);
  return rows.at(-1)?.created_at || null;
}

export async function getCachedMedia(messageId) {
  const db = await openDb();
  return new Promise((resolve, reject) => {
    const request = db.transaction("media").objectStore("media").get(String(messageId));
    request.onsuccess = () => {
      const blob = request.result?.blob;
      if (!blob) return resolve(null);
      let uri = mediaUrls.get(String(messageId));
      if (!uri) { uri = URL.createObjectURL(blob); mediaUrls.set(String(messageId), uri); }
      resolve({ uri, webviewUrl: uri });
    };
    request.onerror = () => reject(request.error);
  });
}

export async function cacheMediaFile(messageId, url, mimeType = "application/octet-stream") {
  if (!messageId || !url) return null;
  const existing = await getCachedMedia(messageId);
  if (existing) return existing;
  const response = await fetch(url);
  if (!response.ok) throw new Error("Could not download this media for offline storage.");
  const blob = await response.blob();
  const db = await openDb();
  await new Promise((resolve, reject) => {
    const tx = db.transaction("media", "readwrite");
    tx.objectStore("media").put({ message_id: String(messageId), blob, mime_type: blob.type || mimeType });
    tx.oncomplete = resolve;
    tx.onerror = () => reject(tx.error);
  });
  return getCachedMedia(messageId);
}
