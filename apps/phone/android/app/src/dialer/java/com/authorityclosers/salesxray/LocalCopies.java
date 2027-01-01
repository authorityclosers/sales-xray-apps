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
import java.util.List;
import java.util.Map;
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
            throw new IllegalStateException("local_files", error);
        }
    }

    // Jobs remain intact until this snapshot is durable. A stop before that point
    // only removes acknowledged copies. A stop afterwards reuses the snapshot.
    void prepare(Context context) {
        if (store.contains("items")) return;
        JSONArray kept = new JSONArray();
        if (OsConstants.S_ISDIR(mode(dir))) {
            File[] files = dir.listFiles();
            if (files == null) throw new IllegalStateException("local_files");
            Map<String, ?> jobs = context.getSharedPreferences("sx_auto_capture", Context.MODE_PRIVATE).getAll();
            for (File file : files) {
                if (!OsConstants.S_ISREG(mode(file))) continue;
                JSONObject row = describe(file.getName(), Uri.fromFile(file).toString(), file.lastModified(), jobs);
                if (row != null) kept.put(row);
                else if (!file.delete()) throw new IllegalStateException("local_remove");
            }
        }
        write(kept);
    }

    static JSONObject describe(String name, String source, long modified, Map<String, ?> jobs) {
        String owner = "";
        long at = modified;
        boolean matched = false, confirmed = true;
        for (Map.Entry<String, ?> entry : jobs.entrySet()) {
            if (!entry.getKey().startsWith("job:") || !(entry.getValue() instanceof String)) continue;
            JSONObject job;
            try {
                job = new JSONObject((String) entry.getValue());
            } catch (JSONException unreadable) {
                continue;
            }
            if (!source.equals(job.opt("source"))) continue;
            matched = true;
            String state = job.optString("state");
            confirmed &= "analysing".equals(state) || "report_ready".equals(state) || "received".equals(state);
            if (job.optLong("stamp") > 0) at = job.optLong("stamp");
            String scope = job.optString("identity");
            if (LeadDials.scoped(scope)) {
                if (!owner.isEmpty() && !owner.equals(scope)) throw new IllegalStateException("local_owner");
                owner = scope;
            }
        }
        if (matched && confirmed) return null;
        try {
            return new JSONObject().put("name", name).put("identity", owner).put("at", at);
        } catch (JSONException invalid) {
            throw new IllegalStateException(invalid);
        }
    }

    private JSONArray read() {
        try {
            return new JSONArray(store.getString("items", "[]"));
        } catch (JSONException invalid) {
            throw new IllegalStateException("local_list", invalid);
        }
    }

    private void write(JSONArray rows) {
        if (!store.edit().putString("items", rows.toString()).commit()) throw new IllegalStateException("local_list");
    }

    private static boolean belongs(JSONObject row, String person) {
        String scope = row.optString("identity");
        return LeadDials.scoped(scope) && scope.endsWith(":" + person);
    }

    private File path(JSONObject row) {
        String name = row.optString("name");
        if (name.isEmpty() || name.contains("/") || ".".equals(name) || "..".equals(name)
                || !OsConstants.S_ISDIR(mode(dir))) throw new IllegalStateException("local_path");
        return new File(dir, name);
    }

    File source(JSONObject row) {
        File file = path(row);
        if (!OsConstants.S_ISREG(mode(file))) throw new IllegalStateException("local_source");
        return file;
    }

    List<JSONObject> visible(String person, long now) {
        List<JSONObject> files = new ArrayList<>();
        if (person.isEmpty() || now < store.getLong("later:" + person, 0)) return files;
        JSONArray rows = read();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && (row.optString("identity").isEmpty() || belongs(row, person))
                    && OsConstants.S_ISREG(mode(path(row)))) files.add(row);
        }
        return files;
    }

    void later(String person, long now) {
        if (!store.edit().putLong("later:" + person, now + 86_400_000L).commit())
            throw new IllegalStateException("local_later");
    }

    // Unlink first. An interruption can leave a stale row, never an unowned file.
    void remove(JSONObject row) {
        File file = path(row);
        if (mode(file) != 0 && !file.delete()) throw new IllegalStateException("local_remove");
        JSONArray rows = read();
        for (int i = rows.length() - 1; i >= 0; i--) {
            if (file.getName().equals(rows.optJSONObject(i).optString("name"))) rows.remove(i);
        }
        write(rows);
    }

    void eraseOwner(String person) {
        JSONArray rows = read();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (belongs(row, person)) remove(row);
        }
        if (!store.edit().remove("later:" + person).commit()) throw new IllegalStateException("local_later");
    }

    interface Document {
        OutputStream open() throws IOException;
        InputStream reopen() throws IOException;
    }

    static void copy(File file, Document document) throws IOException {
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
