import { Capacitor } from '@capacitor/core';
import { CapacitorSQLite, SQLiteConnection } from '@capacitor-community/sqlite';

const DB_NAME = 'chitchat_local';
let sqlite = null;
let db = null;
let ready = false;

export async function initLocalStore() {
  if (!Capacitor.isNativePlatform()) return false;
  if (ready) return true;
  sqlite = new SQLiteConnection(CapacitorSQLite);
  const consistency = await sqlite.checkConnectionsConsistency();
  const connected = await sqlite.isConnection(DB_NAME, false);
  if (consistency.result && connected.result) {
    db = await sqlite.retrieveConnection(DB_NAME, false);
  } else {
    db = await sqlite.createConnection(DB_NAME, false, 'no-encryption', 1, false);
  }
  await db.open();
  await db.execute(`
    CREATE TABLE IF NOT EXISTS messages (
      id TEXT PRIMARY KEY NOT NULL,
      conversation_id TEXT NOT NULL,
      sender_id TEXT,
      created_at TEXT NOT NULL,
      payload TEXT NOT NULL
    );
    CREATE INDEX IF NOT EXISTS idx_messages_conversation_date
      ON messages(conversation_id, created_at);
  `);
  ready = true;
  return true;
}

export async function cacheMessages(messages = []) {
  if (!ready || !messages.length) return;
  for (const message of messages) {
    if (!message?.id || !message?.conversation_id || !message?.created_at) continue;
    await db.run(
      'INSERT OR REPLACE INTO messages (id, conversation_id, sender_id, created_at, payload) VALUES (?, ?, ?, ?, ?)',
      [String(message.id), String(message.conversation_id), String(message.sender_id || ''), String(message.created_at), JSON.stringify(message)]
    );
  }
}

export async function getCachedMessages(conversationId, limit = 150) {
  if (!ready) return [];
  const result = await db.query(
    'SELECT payload FROM messages WHERE conversation_id = ? ORDER BY created_at DESC LIMIT ?',
    [String(conversationId), Number(limit)]
  );
  return (result.values || []).map(row => {
    try { return JSON.parse(row.payload); } catch { return null; }
  }).filter(Boolean).reverse();
}

export async function getNewestCachedMessageTime(conversationId) {
  if (!ready) return null;
  const result = await db.query(
    'SELECT created_at FROM messages WHERE conversation_id = ? ORDER BY created_at DESC LIMIT 1',
    [String(conversationId)]
  );
  return result.values?.[0]?.created_at || null;
}
