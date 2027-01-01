// Run in an empty same-origin document, before the first company page or queue reader.
(async () => {
  const store = localStorage;
  const done = "sx.dialer.migrated.v1";
  if (store.getItem(done) === "1") return true;

  const keep = (rows) => rows.filter((row) =>
    !/\/(calls\/phone|phone-log)\/?(?:[?#]|$)/.test(row?.url ?? ""));
  const key = "sx-writes:v1";
  const raw = store.getItem(key);
  if (raw) {
    // A truncated local copy must not strand a valid IndexedDB mirror behind the first screen.
    let rows;
    try { rows = JSON.parse(raw); } catch { rows = null; }
    if (Array.isArray(rows)) store.setItem(key, JSON.stringify(keep(rows)));
    else store.removeItem(key);
  }
  for (const name of Object.keys(store)) {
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
  store.setItem(done, "1");
  if (store.getItem(done) !== "1") throw new Error("migration marker missing");
  return true;
})()
