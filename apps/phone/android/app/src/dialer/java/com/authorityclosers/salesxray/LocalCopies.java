package com.authorityclosers.salesxray;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Private copies from an earlier installation. Only the native screen can read this list. */
final class LocalCopies {
    private final SharedPreferences store;
    private final File dir;

    LocalCopies(Context context) {
        store = context.getSharedPreferences("sx_local_copies", Context.MODE_PRIVATE);
        File root = context.getFilesDir();
        if (root == null) throw new IllegalStateException("local_files");
        dir = new File(root, "shared");
    }

    private static int mode(File path) {
        try {
            return Os.lstat(path.getPath()).st_mode;
        } catch (ErrnoException error) {
            if (error.errno == OsConstants.ENOENT) return 0;
            return -1; // Inaccessible is neither missing nor safe to open.
        }
    }

    // Jobs remain intact until this snapshot is durable. A stop before that point
    // only removes acknowledged copies. A stop afterwards reuses the snapshot.
    void prepare(Context context) {
        boolean retry = store.contains("unlisted");
        if (!retry && store.contains("items")) return;
        JSONArray kept = read();
        if (kept == null) return;
        Set<String> known = new HashSet<>();
        for (int i = 0; i < kept.length(); i++) known.add(kept.optJSONObject(i).optString("name"));
        int type = mode(dir);
        File[] files = OsConstants.S_ISDIR(type) ? dir.listFiles() : null;
        boolean unlisted = type == -1 || (OsConstants.S_ISDIR(type) && files == null);
        if (unlisted && retry) return;
        Map<String, ?> jobs = context.getSharedPreferences("sx_auto_capture", Context.MODE_PRIVATE).getAll();
        if (unlisted) {
            // Preserve ownership before jobs go away, then retry discovery of unassigned files next start.
            Set<File> paths = new HashSet<>();
            for (Map.Entry<String, ?> entry : jobs.entrySet()) {
                JSONObject job = job(entry);
                if (job == null) continue;
                String source = job.optString("source");
                String name = Uri.parse(source).getLastPathSegment();
                if (!validName(name)) continue;
                File file = new File(dir, name);
                if (source.equals(Uri.fromFile(file).toString())) paths.add(file);
            }
            files = paths.toArray(new File[0]);
        }
        if (files != null) for (File file : files) {
            if (known.contains(file.getName())) continue;
            int kind = type == -1 ? -1 : mode(file);
            if (kind != -1 && !OsConstants.S_ISREG(kind)) continue;
            String source = Uri.fromFile(file).toString();
            long modified = kind == -1 ? 0 : file.lastModified();
            JSONObject row = describe(file.getName(), source, modified, jobs);
            if (row == null && (kind == -1 || !file.delete()))
                row = describe(file.getName(), source, modified, jobs, false);
            if (row != null) kept.put(row);
        }
        SharedPreferences.Editor edit = store.edit().putString("items", kept.toString());
        if (!retry) {
            Map<String, Integer> counts = new java.util.HashMap<>();
            for (Map.Entry<String, ?> entry : jobs.entrySet()) {
                JSONObject job = job(entry);
                if (job == null) continue;
                String person = folderOwner(job);
                if (!person.isEmpty()) counts.put(person, counts.getOrDefault(person, 0) + 1);
            }
            for (Map.Entry<String, Integer> entry : counts.entrySet())
                edit.putLong("folder:" + entry.getKey(), entry.getValue());
        }
        if (unlisted) edit.putBoolean("unlisted", true);
        else edit.remove("unlisted");
        if (!edit.commit()) throw new IllegalStateException("local_list");
    }

    private static JSONObject job(Map.Entry<String, ?> entry) {
        if (entry.getKey() == null || !entry.getKey().startsWith("job:") || !(entry.getValue() instanceof String)) return null;
        try {
            return new JSONObject((String) entry.getValue());
        } catch (JSONException unreadable) {
            return null;
        }
    }

    static String folderOwner(JSONObject job) {
        String scope = job.optString("identity");
        String source = job.optString("source");
        String state = job.optString("state");
        if (!LeadDials.scoped(scope) || job.optBoolean("shared") || job.optLong("uploadedAt") > 0
                || source.isEmpty() || source.startsWith("file:///") && source.contains("/files/shared/")
                || !("waiting".equals(state) || "held".equals(state) || "uploading".equals(state))) return "";
        return scope.substring(scope.indexOf(':') + 1);
    }

    static JSONObject describe(String name, String source, long modified, Map<String, ?> jobs) {
        return describe(name, source, modified, jobs, true);
    }

    private static JSONObject describe(String name, String source, long modified, Map<String, ?> jobs, boolean discardSent) {
        String owner = "", lead = "";
        boolean conflict = false;
        long at = modified;
        boolean matched = false, confirmed = true;
        for (Map.Entry<String, ?> entry : jobs.entrySet()) {
            JSONObject job = job(entry);
            if (job == null || !source.equals(job.opt("source"))) continue;
            matched = true;
            String state = job.optString("state");
            confirmed &= job.optLong("uploadedAt") > 0 || "analysing".equals(state) || "report_ready".equals(state) || "received".equals(state);
            if (job.optLong("stamp") > 0) at = job.optLong("stamp");
            String scope = job.optString("identity");
            if (LeadDials.scoped(scope)) {
                if (!owner.isEmpty() && !owner.equals(scope)) conflict = true;
                owner = scope;
                if (job.opt("leadName") instanceof String) lead = job.optString("leadName").trim();
            }
        }
        if (conflict) owner = "";
        else if (discardSent && matched && confirmed) return null;
        try {
            JSONObject row = new JSONObject().put("name", name).put("identity", owner)
                .put("at", owner.isEmpty() ? modified : at);
            if (!owner.isEmpty() && !lead.isEmpty() && !lead.matches("[+0-9 ()-]+")) row.put("lead", lead);
            return row;
        } catch (JSONException invalid) {
            throw new IllegalStateException(invalid);
        }
    }

    private JSONArray read() {
        try {
            JSONArray rows = new JSONArray(store.getString("items", "[]"));
            for (int i = rows.length() - 1; i >= 0; i--) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null || !(row.opt("identity") instanceof String)
                        || !validName(row.optString("name", null))) rows.remove(i);
            }
            return rows;
        } catch (JSONException | ClassCastException invalid) {
            // Never reassign private files from an unreadable snapshot to the next seller.
            return null;
        }
    }

    private void write(JSONArray rows) {
        if (!store.edit().putString("items", rows.toString()).commit()) throw new IllegalStateException("local_list");
    }

    private static boolean belongs(JSONObject row, String person) {
        String scope = row.optString("identity");
        return LeadDials.scoped(scope) && scope.endsWith(":" + person);
    }

    private static boolean validName(String name) {
        return name != null && !name.isEmpty() && !name.contains("/") && !".".equals(name) && !"..".equals(name);
    }

    private File path(JSONObject row) {
        String name = row.optString("name");
        if (!validName(name) || !OsConstants.S_ISDIR(mode(dir))) throw new IllegalStateException("local_path");
        return new File(dir, name);
    }

    File source(JSONObject row) {
        File file = path(row);
        if (!OsConstants.S_ISREG(mode(file))) throw new IllegalStateException("local_source");
        return file;
    }

    List<JSONObject> visible(String person, long now) {
        List<JSONObject> files = new ArrayList<>();
        if (person.isEmpty() || !OsConstants.S_ISDIR(mode(dir)) || now < store.getLong("later:" + person, 0)) return files;
        JSONArray rows = read();
        if (rows == null) return files;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && belongs(row, person)
                    && OsConstants.S_ISREG(mode(path(row)))) files.add(row);
        }
        return files;
    }

    // Never expose a path, job, call time or action for an unassigned copy.
    List<Long> lockedTimes() {
        List<Long> times = new ArrayList<>();
        if (store.contains("lockedSeen") || !OsConstants.S_ISDIR(mode(dir))) return times;
        JSONArray rows = read();
        if (rows != null) for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (!LeadDials.scoped(row.optString("identity"))) {
                File file = path(row);
                if (OsConstants.S_ISREG(mode(file))) times.add(file.lastModified());
            }
        }
        return times;
    }

    long notice() { return store.getLong("notice", 0) & ~store.getLong("seenKinds", 0); }

    void acknowledgeKinds(long kinds) {
        store.edit().putLong("seenKinds", store.getLong("seenKinds", 0) | kinds).apply();
    }

    long folderCount(String person) { return store.getLong("folder:" + person, 0); }

    void acknowledge(String key) {
        store.edit().putBoolean(key, true).apply();
    }

    void clearFolderCount(String person) { store.edit().remove("folder:" + person).apply(); }

    void later(String person, long now) {
        if (!store.edit().putLong("later:" + person, now + 86_400_000L).commit())
            throw new IllegalStateException("local_later");
    }

    // Unlink first. An interruption can leave a stale row, never an unowned file.
    void remove(JSONObject row) {
        String name = row.optString("name");
        if (mode(dir) != 0) {
            File file = path(row);
            if (mode(file) != 0 && !file.delete()) throw new IllegalStateException("local_remove");
        }
        JSONArray rows = read();
        if (rows == null) return;
        for (int i = rows.length() - 1; i >= 0; i--) {
            if (name.equals(rows.optJSONObject(i).optString("name"))) rows.remove(i);
        }
        write(rows);
    }

    void eraseOwner(String person) {
        JSONArray rows = read();
        if (rows == null) return;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (belongs(row, person)) remove(row);
        }
        if (!store.edit().remove("later:" + person).remove("folder:" + person).commit()) throw new IllegalStateException("local_later");
    }

    interface Document {
        OutputStream open() throws IOException;
        InputStream reopen() throws IOException;
        void discard() throws IOException;
    }

    static void copy(File file, Document document) throws IOException {
        try {
            writeAndCheck(file, document);
        } catch (IOException | RuntimeException failed) {
            try { document.discard(); } catch (IOException | RuntimeException ignored) {}
            throw failed;
        }
    }

    private static void writeAndCheck(File file, Document document) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long size = file.length(), written = 0, checked = 0;
        try (InputStream in = new java.io.FileInputStream(file); OutputStream out = document.open()) {
            if (out == null) throw new IOException();
            for (int n; (n = in.read(buffer)) != -1;) {
                out.write(buffer, 0, n);
                written += n;
            }
        }
        if (written != size || file.length() != size) throw new IOException();
        try (InputStream saved = document.reopen()) {
            if (saved == null) throw new IOException();
            for (int n; (n = saved.read(buffer)) != -1;) {
                checked += n;
                if (checked > size) throw new IOException();
            }
        }
        if (checked != size) throw new IOException();
    }
}
