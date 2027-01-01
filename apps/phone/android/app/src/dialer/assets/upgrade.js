// Run in an empty same-origin document, before the first company page or queue reader.
(async () => {
  const store = localStorage;
  const done = "sx.dialer.migrated.v2";
  const removed = typeof closedPerson === "string" && closedPerson;
  const migrated = store.getItem(done) === "1";
  if (migrated && !removed) return;

  const key = "sx-writes:v1";
  const keep = rows => rows.filter(row => {
    if (removed && typeof row?.identity === "string" && row.identity.startsWith(removed + ":")) return false;
    if (migrated) return true;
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
          if (Array.isArray(read.result)) queue.put(keep(read.result), "list");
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
})()
