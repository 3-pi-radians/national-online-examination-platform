/**
 * Durable, encrypted answer log on the candidate terminal (IndexedDB). Every answer change is written here
 * before it is sent anywhere, so a browser crash, a restart or a lost connection to the centre server loses
 * nothing. Records are encrypted with AES-GCM under a per-session key that is generated in the browser as
 * non-extractable and kept only in IndexedDB.
 */

export interface AnswerEvent {
  eventId: string;
  seq: number;
  questionKey: string;
  answer: unknown;
  marked: boolean;
  clientTime: string;
}

interface StoredEvent {
  eventId: string;
  sessionRef: string;
  seq: number;
  acked: number; // 0 = only on this terminal, 1 = held by the centre server
  iv: Uint8Array;
  data: ArrayBuffer;
}

const DB = 'noep-cbt';
let dbPromise: Promise<IDBDatabase> | null = null;

function db(): Promise<IDBDatabase> {
  if (!dbPromise) {
    dbPromise = new Promise((resolve, reject) => {
      const req = indexedDB.open(DB, 1);
      req.onupgradeneeded = () => {
        const d = req.result;
        d.createObjectStore('keys');
        d.createObjectStore('meta');
        const ev = d.createObjectStore('events', { keyPath: 'eventId' });
        ev.createIndex('bySession', 'sessionRef');
      };
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
  }
  return dbPromise;
}

function tx<T>(store: string, mode: IDBTransactionMode, fn: (s: IDBObjectStore) => IDBRequest<T> | void): Promise<T> {
  return db().then((d) => new Promise<T>((resolve, reject) => {
    const t = d.transaction(store, mode);
    const s = t.objectStore(store);
    const r = fn(s);
    let result: T;
    if (r) r.onsuccess = () => { result = r.result; };
    t.oncomplete = () => resolve(result);
    t.onerror = () => reject(t.error);
    t.onabort = () => reject(t.error);
  }));
}

async function sessionKey(sessionRef: string): Promise<CryptoKey> {
  const existing = await tx<CryptoKey | undefined>('keys', 'readonly', (s) => s.get(sessionRef));
  if (existing) return existing;
  const key = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
  await tx('keys', 'readwrite', (s) => s.put(key, sessionRef));
  return key;
}

const enc = new TextEncoder();
const dec = new TextDecoder();

/** Writes an answer event durably (encrypted) and returns once it is on disk. */
export async function saveEvent(sessionRef: string, e: AnswerEvent): Promise<void> {
  const key = await sessionKey(sessionRef);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const data = await crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData: enc.encode(sessionRef) }, key, enc.encode(JSON.stringify(e)));
  const rec: StoredEvent = { eventId: e.eventId, sessionRef, seq: e.seq, acked: 0, iv, data };
  await tx('events', 'readwrite', (s) => s.put(rec));
  await setLastSeq(sessionRef, e.seq);
}

async function all(sessionRef: string): Promise<StoredEvent[]> {
  return tx<StoredEvent[]>('events', 'readonly', (s) => s.index('bySession').getAll(sessionRef));
}

async function decrypt(sessionRef: string, r: StoredEvent): Promise<AnswerEvent> {
  const key = await sessionKey(sessionRef);
  const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: r.iv, additionalData: enc.encode(sessionRef) }, key, r.data);
  return JSON.parse(dec.decode(plain));
}

/** Events not yet confirmed by the centre server, oldest first. */
export async function pendingEvents(sessionRef: string): Promise<AnswerEvent[]> {
  const rows = (await all(sessionRef)).filter((r) => !r.acked).sort((a, b) => a.seq - b.seq);
  return Promise.all(rows.map((r) => decrypt(sessionRef, r)));
}

/** Every event this terminal recorded (used to rebuild answers after a restart). */
export async function allEvents(sessionRef: string): Promise<(AnswerEvent & { acked: boolean })[]> {
  const rows = (await all(sessionRef)).sort((a, b) => a.seq - b.seq);
  return Promise.all(rows.map(async (r) => ({ ...(await decrypt(sessionRef, r)), acked: !!r.acked })));
}

export async function markAcked(ids: string[]): Promise<void> {
  if (!ids.length) return;
  await db().then((d) => new Promise<void>((resolve, reject) => {
    const t = d.transaction('events', 'readwrite');
    const s = t.objectStore('events');
    ids.forEach((id) => {
      const g = s.get(id);
      g.onsuccess = () => { if (g.result) s.put({ ...g.result, acked: 1 }); };
    });
    t.oncomplete = () => resolve();
    t.onerror = () => reject(t.error);
  }));
}

export async function lastSeq(sessionRef: string): Promise<number> {
  return (await tx<number | undefined>('meta', 'readonly', (s) => s.get(`seq:${sessionRef}`))) ?? 0;
}

async function setLastSeq(sessionRef: string, seq: number) {
  const cur = await lastSeq(sessionRef);
  if (seq > cur) await tx('meta', 'readwrite', (s) => s.put(seq, `seq:${sessionRef}`));
}

/** Reserves the next sequence number (never below what the centre server already holds). */
let seqChain: Promise<number> = Promise.resolve(0);
export function nextSeq(sessionRef: string, serverLastSeq: number): Promise<number> {
  seqChain = seqChain.then(async () => {
    const n = Math.max(await lastSeq(sessionRef), serverLastSeq) + 1;
    await tx('meta', 'readwrite', (s) => s.put(n, `seq:${sessionRef}`));
    return n;
  });
  return seqChain;
}

export function newEventId(): string {
  return crypto.randomUUID();
}
