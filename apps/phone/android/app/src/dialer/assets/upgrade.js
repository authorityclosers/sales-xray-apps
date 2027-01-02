// Runs only in the two empty, origin-bound preparation documents.
(async () => {
  function checkTime() {
    if (Date.now() >= expiresAt) throw Error("deferred");
  }
  checkTime();
  const store = localStorage;
  const reading = phase === "read";
  const old = "sx-writes", current = "sx-company-writes";
  const people = new Set(closedPerson.split(",").filter(Boolean));
  const keys = Object.keys(store);
  const names = new Set((await indexedDB.databases()).map(db => db.name));
  checkTime();
  const belongs = identity => typeof identity === "string" && people.has(identity.split(":")[0]);
  const pending = "sx-company-close:";
  if (!reading) {
    const missing = keys.filter(k => k.startsWith(pending)).map(k => k.slice(pending.length))
      .filter(id => /^[a-zA-Z0-9_-]+$/.test(id) && !people.has(id));
    // A bridge request was interrupted. Record it on the phone first, then
    // visit both addresses with the complete list of closed accounts.
    if (missing.length) return {retry: missing};
  }

  function list(key) {
    const value = JSON.parse(store.getItem(key) ?? "[]");
    if (!Array.isArray(value)) throw Error("invalid queue");
    return value;
  }
  function save(key, rows) {
    const value = rows.length ? JSON.stringify(rows) : null;
    if (value === null) store.removeItem(key);
    else store.setItem(key, value);
    if (store.getItem(key) !== value) throw Error("storage unavailable");
  }

  // Neither an open request nor a successful read is a durable commit.
  function database(name, table, write, operation) {
    return new Promise((resolve, reject) => {
      const open = indexedDB.open(name);
      open.onerror = () => reject(open.error);
      open.onupgradeneeded = () => {
        if (name !== current) open.transaction.abort();
        else open.result.createObjectStore(table);
      };
      open.onsuccess = () => {
        const db = open.result;
        try {
          checkTime();
          if (!db.objectStoreNames.contains(table)) throw Error("missing store");
          const tx = db.transaction(table, write ? "readwrite" : "readonly", {durability:"strict"});
          tx.onabort = () => reject(tx.error ?? Error("aborted"));
          tx.oncomplete = () => resolve();
          const target = tx.objectStore(table);
          const receipt = name === current ? target.get("imported") : null;
          const removed = name === current ? target.get("closed") : null;
          const read = name === "sx-outbox" ? target.count() : target.get("list");
          read.onsuccess = () => {
            try {
              checkTime();
              operation(read.result, target, receipt?.result, removed?.result);
            } catch (error) {
              tx.abort();
              reject(error);
            }
          };
        } catch (error) { reject(error); }
        finally { db.close(); }
      };
    });
  }

  let notice = 0;
  const legacyKey = old + ":v1";
  const freshKey = current + ":v1";
  const outbox = "sx-outbox";
  // Retirement is requested only on a later cold start, after Android saved
  // both the notice and the transaction result. A blocked delete can finish
  // asynchronously. Failure leaves an isolated database for a later attempt.
  if (retire) {
    for (const db of [old, outbox]) if (names.has(db)) {
      try { indexedDB.deleteDatabase(db); } catch {}
    }
    const oldSettings = keys.filter(key => /^(?:sx-capture-setup:|sx-recordings-later:|sx\.capture:|sx\.recording-terms\.)/.test(key)
      || ["sx.recordingLine.today","sx-fix-recording","sx-phone-onboarded","sx:leads-cache:v1",
          "sx-after-call-dialled","sx-leads-app-call","sx-leads-pending-call","sx-leads-asked-calls"].includes(key));
    for (const key of [legacyKey, legacyKey + ":closed", ...oldSettings]) {
      try { store.removeItem(key); } catch {}
    }
  }
  const rows = [];
  let discarded = [];
  let damaged = false;
  if (!retire) {
    if (names.has(outbox)) await database(outbox, "items", false, count => { if (count) notice |= 1; });
    try {
      discarded = list(legacyKey + ":closed");
      const local = list(legacyKey);
      const kept = local.filter(row => !belongs(row?.identity));
      if (kept.length !== local.length) save(legacyKey, kept);
      rows.push(...kept);
    } catch {
      // A good mirror can still supply the row. Never retire a damaged source.
      damaged = true;
    }
    if (names.has(old)) await database(old, "queue", people.size > 0, (copy = [], target) => {
      if (!Array.isArray(copy)) { damaged = true; return; }
      const kept = copy.filter(row => !belongs(row?.identity));
      if (kept.length !== copy.length) target.put(kept, "list");
      rows.push(...kept);
    });
  }
  for (const key of keys) {
    if (key.startsWith("sx-draft:") || key === "sx-after-call-state:v1") notice |= 2;
    if (key.startsWith("sx.chats.out:") && store.getItem(key)) {
      let entry;
      try { entry = JSON.parse(store.getItem(key)); } catch {}
      if (belongs(entry?.who)) store.removeItem(key);
      else notice |= 4;
    }
    if (!people.size) continue;
    if (key.startsWith("sx-company:") && people.has(key.split(":")[1])) store.removeItem(key);
    if (key === "sx-after-call-pending" || key === "sx-after-call-state:v1") {
      let value;
      try { value = JSON.parse(store.getItem(key)); } catch { continue; }
      const removed = scope => typeof scope === "string" && people.has(scope.split(":")[1]);
      if (removed(value?.account)) store.removeItem(key);
      if (Array.isArray(value)) {
        const kept = value.filter(item => !removed(item?.identity));
        if (kept.length !== value.length) save(key, kept);
      }
    }
  }
  if (reading) return {rows, discarded, notice, damaged};

  // Validate each copy before comparing IDs. Ignore transport bookkeeping
  // when comparing content, and never choose between different authors.
  const closed = new Set([...discarded, ...previous.discarded, ...list(freshKey + ":closed")]
    .filter(pair => Array.isArray(pair) && typeof pair[0] === "string" && Number.isFinite(pair[1]))
    .map(pair => pair[0]));
  const commands = new Map(), conflicts = new Set();
  const canonical = (_, value) => value && typeof value === "object" && !Array.isArray(value)
    ? Object.fromEntries(Object.keys(value).sort().map(key => [key, value[key]])) : value;
  function valid(row) {
    if (typeof row?.id !== "string" || !row.id || typeof row.identity !== "string" ||
        !/^[^:\s]+:[^:\s]+$/.test(row.identity) || typeof row.url !== "string" ||
        !row.url.startsWith("/v1/lead-desk/") || !["POST","PATCH"].includes(row.method) ||
        typeof row.body !== "string" || !Number.isFinite(row.at) || !Number.isFinite(row.nextAt) ||
        !["waiting","check"].includes(row.state)) return null;
    try {
      const path = decodeURIComponent(new URL(row.url, "https://localhost").pathname);
      if (!path.startsWith("/v1/lead-desk/") || /\/phone-log(?:\/|$)/.test(path)) return null;
      const body = JSON.parse(row.body);
      if (!body || Array.isArray(body) || typeof body !== "object" ||
          (body.command_id ?? body.commandId) !== row.id) return null;
      if (/\/calls\/phone\/*$/.test(path)) delete body.duration_seconds;
      return {...row, body: JSON.stringify(body, canonical)};
    } catch { return null; }
  }
  // After an earlier save, only the lead revision may have advanced in
  // one copy. Compare every other field, including the revision key itself.
  function newer(a, b) {
    if (["identity","method","url"].some(k => a[k] !== b[k])) return null;
    if (a.body === b.body) return b;
    const left = JSON.parse(a.body), right = JSON.parse(b.body);
    for (const key of ["expected_revision", "expectedRevision"]) {
      const low = left[key], high = right[key];
      if (![low, high].every(n => Number.isSafeInteger(n) && n >= 0)) continue;
      if (JSON.stringify({...left, [key]:high}, canonical) === b.body) return low > high ? a : b;
    }
    return null;
  }
  for (const candidate of [...rows, ...previous.rows]) {
    const row = valid(candidate);
    if (!row) {
      if (candidate?.url && !String(candidate.url).includes("/phone-log") &&
          !String(candidate.url).includes("/calls/phone")) notice |= 8;
      continue;
    }
    if (closed.has(row.id) || belongs(row.identity)) continue;
    const prior = commands.get(row.id);
    const latest = prior ? newer(prior, row) : row;
    if (!latest) conflicts.add(row.id);
    else {
      const check = prior?.state === "check" ? prior : row.state === "check" ? row : null;
      commands.set(row.id, check ? {...check, body:latest.body} : latest);
    }
  }
  if (conflicts.size) notice |= 8;
  const local = list(freshKey);
  let next;
  if (commands.size || people.size || (names.has(current) && !retire)) {
    await database(current, "queue", true, (copy = [], queue, receipt = [], removed = []) => {
      if (!Array.isArray(copy) || !Array.isArray(receipt)) throw Error("invalid destination");
      const imported = new Set(receipt);
      for (const pair of removed) if (Array.isArray(pair) && Number.isFinite(pair[1])) closed.add(pair[0]);
      const live = new Map();
      for (const item of [...local, ...copy]) {
        const key = item?.localAttempt ? item.id + ":" + item.localAttempt : item?.id;
        if (belongs(item?.identity) || closed.has(key)) continue;
        const earlier = live.get(item?.id);
        if (!earlier || !valid(earlier)) live.set(item?.id, item);
      }
      for (const [id, row] of commands) {
        if (conflicts.has(id) || imported.has(id)) continue;
        // A damaged destination entry is not proof that a command arrived.
        if (!valid(live.get(id))) live.set(id, row);
        imported.add(id);
      }
      next = [...live.values()];
      queue.put(next, "list");
      queue.put([...imported], "imported");
    });
    checkTime();
    save(freshKey, next);
  }
  for (const person of people) store.removeItem(pending + person);
  return {notice, conflicts: conflicts.size, committed: true, deferred: damaged || previous.damaged};
})()
