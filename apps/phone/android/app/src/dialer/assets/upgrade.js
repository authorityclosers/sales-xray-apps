// Run in an empty same-origin document, before the first company page or queue reader.
(async () => {
  const store = localStorage;
  const done = "sx.dialer.migrated.v2";
  // A 154 start has no command id. Retry the comparison until the native commit succeeds.
  const legacy = typeof checkLegacy !== "undefined" && checkLegacy;
  const removed = typeof closedPerson === "string" && closedPerson;
  const migrated = store.getItem(done) === "1";
  if (migrated && !legacy && !removed) return [];

  const key = "sx-writes:v1";
  const queued = new Map();
  const closed = new Set();
  if (legacy) {
    let entries;
    try { entries = JSON.parse(store.getItem(key + ":closed")); } catch {}
    if (Array.isArray(entries)) for (const pair of entries)
      if (Array.isArray(pair) && typeof pair[1] === "number") closed.add(pair[0]);
  }
  const keep = (rows, mirror = false) => rows.filter(row => {
    if (removed && typeof row?.identity === "string" && row.identity.startsWith(removed + ":")) return false;
    if (migrated && !legacy) return true;
    const path = typeof row?.url === "string" ? row.url.split(/[?#]/, 1)[0] : "";
    if (/\/phone-log\/?$/.test(path)) return false;
    if (!/\/calls\/phone\/?$/.test(path)) return true;
    if (typeof row.body !== "string") return false;
    let body;
    try { body = JSON.parse(row.body); } catch { return false; }
    if (!body || typeof body !== "object" || Array.isArray(body)) return false;
    if ("duration_seconds" in body) {
      delete body.duration_seconds;
      row.body = JSON.stringify(body);
    }
    // Match the write queue's local-first merge. A dismissed mirror entry never replays.
    const lead = /\/leads\/([^/]+)\/calls\/phone\/?$/.exec(path)?.[1];
    if (legacy && lead && row.method === "POST" && typeof row.identity === "string"
        && typeof row.at === "number" && typeof row.nextAt === "number"
        && (row.state === "waiting" || row.state === "check")
        && typeof row.id === "string" && row.id && row.id === body.command_id
        && !queued.has(row.id) && !(mirror && closed.has(row.id)))
      queued.set(row.id, [row.identity, lead]);
    return true;
  });
  const raw = store.getItem(key);
  if (raw) {
    // A truncated local copy must not strand a valid IndexedDB mirror behind the first screen.
    let rows;
    try { rows = JSON.parse(raw); } catch { rows = null; }
    if (Array.isArray(rows)) store.setItem(key, JSON.stringify(keep(rows)));
    else store.removeItem(key);
  }
  if (!migrated) for (const name of Object.keys(store)) {
    if (/^(?:sx-capture-setup:|sx-recordings-later:|sx\.capture:|sx\.recording-terms\.)/.test(name)
        || ["sx.recordingLine.today", "sx-fix-recording", "sx-phone-onboarded", "sx:leads-cache:v1",
            "sx-after-call-dialled", "sx-leads-app-call", "sx-leads-pending-call", "sx-leads-asked-calls"].includes(name))
      store.removeItem(name);
  }

  // The write queue also mirrors its list in IndexedDB. Keep notes, results and other seller edits.
  await new Promise((resolve, reject) => {
    const open = indexedDB.open("sx-writes", 1);
    open.onerror = open.onblocked = reject;
    open.onupgradeneeded = () => open.result.createObjectStore("queue");
    open.onsuccess = () => {
      const db = open.result;
      let tx;
      try {
        tx = db.transaction("queue", "readwrite", { durability: "strict" });
      } catch (error) {
        db.close();
        reject(error);
        return;
      }
      tx.oncomplete = () => { db.close(); resolve(); };
      tx.onabort = tx.onerror = () => { db.close(); reject(new Error("queue cleanup failed")); };
      const queue = tx.objectStore("queue");
      const read = queue.get("list");
      read.onsuccess = () => {
        try {
          if (Array.isArray(read.result)) queue.put(keep(read.result, true), "list");
          else if (read.result !== undefined) queue.delete("list");
        } catch (error) {
          reject(error);
          tx.abort();
        }
      };
    };
  });
  // Old attachments were not scoped to a seller. Do not open the app until
  // deletion has finished, including on phones with the earlier migration marker.
  if (!migrated) await new Promise((resolve, reject) => {
    const deletion = indexedDB.deleteDatabase("sx-outbox");
    deletion.onerror = deletion.onblocked = () => reject(new Error("outbox cleanup failed"));
    deletion.onsuccess = resolve;
  });
  store.setItem(done, "1");
  if (store.getItem(done) !== "1") throw new Error("migration marker missing");
  return [...queued.values()];
})()
