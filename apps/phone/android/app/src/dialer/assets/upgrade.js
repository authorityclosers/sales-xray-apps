// Only served in the empty preparation documents, before either queue reader starts.
(async () => {
  function checkTime() {
    if (typeof expiresAt === "number" && Date.now() >= expiresAt) throw Error("deferred");
  }
  checkTime();
  const store = localStorage;
  const key = "sx-writes:v1", closed = key + ":closed";
  const done = "sx.dialer.migrated.v2", isolated = "sx.dialer.mirror-off";
  const reading = typeof phase === "string" && phase === "read";
  const clearing = typeof phase === "string" && phase === "clear";
  const incoming = typeof previous === "object" && previous;
  const removed = typeof closedPerson === "string" && closedPerson;
  const migrated = !reading && !clearing && store.getItem(done) === "1";
  const noticeKey = "sx.dialer.notice";
  let notice = Number(store.getItem(noticeKey)) || 0;
  if (migrated && !removed && !incoming && !store.getItem(isolated)) return {notice, committed: true};
  function flag(bit) {
    notice |= bit;
    store.setItem(noticeKey, String(notice));
  }
  function list(name) {
    const raw = store.getItem(name);
    if (raw == null) return [];
    try {
      const value = JSON.parse(raw);
      if (Array.isArray(value)) return value;
    } catch {}
    // Never retire an unreadable source. Preserve a damaged local copy before
    // recovering from the mirror so that new edits do not overwrite it.
    if (reading || clearing) throw Error("invalid source");
    store.setItem("sx.dialer.damaged:" + name, raw);
    return [];
  }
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
  const unavailable = error => ["SecurityError", "InvalidStateError", "NotFoundError", "VersionError", "NotAllowedError"]
    .includes(error?.name);
  // A missing or incompatible mirror cannot be used by the exported queue either.
  // Refused writes to a working store still fail preparation and leave the source intact.
  function mirror(change, importing = false) {
    return new Promise((resolve, reject) => {
      let open;
      try {
        if (!globalThis.indexedDB) return resolve(false);
        open = indexedDB.open("sx-writes", 1);
      } catch (error) { return unavailable(error) ? resolve(false) : reject(error); }
      open.onerror = () => unavailable(open.error) ? resolve(false) : reject(open.error);
      let blocked = false;
      open.onblocked = event => { blocked = true; reject(event); };
      open.onupgradeneeded = () => open.result.createObjectStore("queue");
      open.onsuccess = () => {
        const db = open.result;
        if (blocked) { db.close(); return; }
        let tx;
        try {
          checkTime();
          tx = db.transaction("queue", reading ? "readonly" : "readwrite", { durability: "strict" });
          tx.oncomplete = () => { db.close(); resolve(true); };
          tx.onabort = tx.onerror = () => { db.close(); reject(new Error("queue cleanup failed")); };
          const queue = tx.objectStore("queue");
          // The receipt and destination queue commit atomically. A later replay
          // may already have sent and removed the row before source retirement.
          const receipt = importing ? queue.get("imported") : null;
          const read = queue.get("list");
          read.onsuccess = () => {
            try {
              checkTime();
              if (read.result !== undefined && !Array.isArray(read.result)) throw Error("invalid mirror");
              const imported = new Set(receipt?.result);
              const next = change(read.result ?? [], imported);
              if (importing) queue.put([...imported], "imported");
              if (reading) return;
              if (next.length || Array.isArray(read.result) && !clearing) queue.put(next, "list");
              else if (read.result !== undefined) queue.delete("list");
            } catch (error) {
              reject(error);
              tx.abort();
            }
          };
        } catch (error) {
          db.close();
          if (unavailable(error)) resolve(false);
          else reject(error);
        }
      };
    });
  }
  function merge(rows, additions, closedIds) {
    const ids = new Set(closedIds.keys());
    return [...rows, ...additions].filter(row => {
      if (!row?.id) return true;
      if (ids.has(row.id)) return false;
      ids.add(row.id);
      return true;
    });
  }
  const closedIds = new Map(list(closed).filter(pair =>
    Array.isArray(pair) && typeof pair[0] === "string" && typeof pair[1] === "number"));
  if (clearing) {
    // Called only after the destination committed its strict transaction.
    if (!await mirror(() => [])) return {deferred: true};
    checkTime();
    store.removeItem(key);
    store.removeItem(closed);
    return {};
  }

  // Keep unassigned text outside all keys the page can claim, even across a restart.
  if (!migrated) for (const name of Object.keys(store)) {
    if (name.startsWith("sx.chats.out:") && store.getItem(name)) flag(4);
    if (name.startsWith("sx-draft:") || name === "sx:task-titles") {
      if (reading || !store.getItem("sx:typed-by")?.trim()) {
        flag(2);
        if (!reading) {
          const hidden = "sx.dialer.locked:" + name;
          store.setItem(hidden, store.getItem(name));
          if (store.getItem(hidden) !== store.getItem(name)) throw Error("draft not stored");
          store.removeItem(name);
        }
      }
    }
    if (!reading && (/^(?:sx-capture-setup:|sx-recordings-later:|sx\.capture:|sx\.recording-terms\.)/.test(name)
        || ["sx.recordingLine.today", "sx-fix-recording", "sx-phone-onboarded", "sx:leads-cache:v1",
            "sx-after-call-dialled", "sx-leads-app-call", "sx-leads-pending-call", "sx-leads-asked-calls"].includes(name)))
      store.removeItem(name);
  }

  // Do not create databases at an empty address.
  if (!store.getItem(key) && !closedIds.size && !incoming?.rows?.length && !incoming?.closed?.length) {
    let empty = false;
    try {
      empty = globalThis.indexedDB?.databases && !(await indexedDB.databases())
        .some(db => db.name === "sx-writes" || db.name === "sx-outbox");
    } catch { /* The individual stores may still be available. */ }
    checkTime();
    if (empty) {
      if (reading) return {rows: [], closed: [], notice, clear: false};
      store.removeItem(isolated);
      store.setItem(done, "1");
      if (store.getItem(done) !== "1") throw Error("migration marker missing");
      return {notice, committed: true};
    }
  }
  let rows = keep(list(key));
  if (!reading && store.getItem(key)) {
    if (rows.length) store.setItem(key, JSON.stringify(rows));
    else store.removeItem(key);
  }
  if (incoming && !incoming.deferred) {
    for (const [id, at] of incoming.closed) closedIds.set(id, Math.max(at, closedIds.get(id) || 0));
    if (closedIds.size) store.setItem(closed, JSON.stringify([...closedIds]));
  }
  const transferring = incoming && !incoming.deferred && (incoming.rows.length || incoming.closed.length);
  const available = await mirror((copy, imported) => {
    const other = keep(copy);
    if (reading) rows = merge(rows, other, closedIds);
    if (!transferring) return other;
    const additions = keep(incoming.rows).filter(row => !imported.has(row.id));
    for (const row of incoming.rows) imported.add(row.id);
    rows = merge(merge(rows, other, closedIds), additions, closedIds);
    return rows;
  }, transferring);
  checkTime();
  // Leave the old address intact if the destination cannot make a durable copy.
  if (transferring && available) {
    const written = JSON.stringify(rows);
    store.setItem(key, written);
    if (store.getItem(key) !== written) throw Error("queue not stored");
  }
  if (!reading && !available) store.setItem(isolated, "1");
  if (!reading && available && store.getItem(isolated)) store.removeItem(isolated);

  // Read counts only. Persist the explanation before discarding any attachment.
  if (!migrated) {
    try {
      if (globalThis.indexedDB) {
        const count = await new Promise((resolve, reject) => {
          const open = indexedDB.open("sx-outbox");
          open.onerror = () => reject(open.error);
          open.onblocked = reject;
          open.onsuccess = () => {
            const db = open.result;
            try {
              if (!db.objectStoreNames.contains("items")) return resolve(0);
              // A successful count still owns a transaction. Closing the connection
              // takes effect only once that transaction has finished.
              const tx = db.transaction("items");
              const request = tx.objectStore("items").count();
              tx.oncomplete = () => resolve(request.result);
              tx.onabort = tx.onerror = () => reject(new Error("count failed"));
            } catch (error) { reject(error); }
            finally { db.close(); }
          };
        });
        checkTime();
        if (count) flag(1);
        await new Promise((resolve, reject) => {
          const deletion = indexedDB.deleteDatabase("sx-outbox");
          deletion.onerror = () => reject(deletion.error);
          // blocked is advisory. WebView can report it while the last
          // connection closes, then deliver success for this same request.
          // The native startup deadline bounds a genuinely held connection.
          deletion.onsuccess = resolve;
        });
      }
    } catch (error) {
      if (!unavailable(error)) throw error;
    }
  }
  checkTime();
  if (reading) {
    const scoped = rows.filter(row => {
      if (typeof row?.identity === "string" && /^[^:\s]+:[^:\s]+$/.test(row.identity)
          && typeof row.id === "string" && row.id && typeof row.body === "string"
          && typeof row.url === "string" && row.url.startsWith("/v1/lead-desk/")
          && ["POST", "PATCH"].includes(row.method)) return true;
      flag(2);
      return false;
    });
    return {rows: scoped, closed: [...closedIds], notice, deferred: !available,
      clear: available && !!(rows.length || closedIds.size || store.getItem(key))};
  }
  store.setItem(done, "1");
  if (store.getItem(done) !== "1") throw new Error("migration marker missing");
  return {notice, committed: available, deferred: !!transferring && !available};
})()
