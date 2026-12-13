package com.authorityclosers.salesxray;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import androidx.core.content.ContextCompat;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Finds the call recordings a phone makes by itself (Samsung, Xiaomi, OnePlus,
 * Realme, Oppo, Vivo, Motorola and others save them as ordinary audio files).
 * Nothing leaves the phone here; the web app uploads only what the person picks.
 */
final class RecordingScanner {

    /** Folder names the built-in phone apps use, relative to shared storage. */
    static final String[] KNOWN_FOLDERS = {
        "Recordings/Call",
        "Recordings/Call recordings",
        "Recordings/Call Recordings",
        "Recordings/PhoneRecord",
        "Music/Recordings/Call Recordings",
        "MIUI/sound_recorder/call_rec",
        "Record/Call",
        "Record/PhoneRecord",
        "PhoneRecord",
        "Call",
        "CallRecordings",
        "Call Recordings",
        "Sounds/CallRecord",
        "Recordings/Call recordings",
        "Recordings/Record/Call",
        "Recordings/CallRecord",
        "Music/Call Recordings",
        "record",
    };

    /** Every folder a maker's dialer may use (RecorderRules), plus the older list above. */
    static String[] folders() {
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>(Arrays.asList(KNOWN_FOLDERS));
        for (String[] maker : new String[][] { RecorderRules.XIAOMI, RecorderRules.SAMSUNG, RecorderRules.OPLUS, RecorderRules.VIVO, RecorderRules.HUAWEI, RecorderRules.OTHER }) {
            all.addAll(Arrays.asList(maker));
        }
        return all.toArray(new String[0]);
    }

    /** Path fragments that mark a call-recorder folder in the media index. */
    private static final String[] PATH_HINTS = { "%call%", "%phonerecord%", "%call_rec%", "%callrecord%" };

    private static final Set<String> AUDIO = new HashSet<>(
        Arrays.asList("m4a", "mp3", "mpeg", "aac", "amr", "awb", "wav", "3gp", "ogg", "opus", "flac")
    );

    /**
     * Formats the Sales Xray upload accepts and analyses. AAC, AMR (narrow and
     * wide band), 3GP and Opus joined on 18 Oct (UX study item 7): the server's
     * media allowlist and decoder already took them.
     */
    private static final Set<String> SUPPORTED = new HashSet<>(
        Arrays.asList("m4a", "mp3", "mpeg", "wav", "ogg", "flac", "aac", "amr", "awb", "3gp", "opus")
    );

    private static final String[] SKIP = { "whatsapp", "telegram", "signal", "notification", "ringtone", "alarm" };

    private RecordingScanner() {}

    static boolean hasAudioAccess(Context context) {
        String permission = Build.VERSION.SDK_INT >= 33
            ? Manifest.permission.READ_MEDIA_AUDIO
            : Manifest.permission.READ_EXTERNAL_STORAGE;
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean hasAllFilesAccess() {
        return Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager();
    }

    /**
     * Can the recorder folders be read by path? With all-files access always;
     * with audio access on Android 9 and older, and on Android 11 and newer
     * (shared storage lets an app read audio files it may see by their path).
     */
    static boolean canReadFolders(Context context) {
        if (hasAllFilesAccess()) return true;
        boolean audio = hasAudioAccess(context);
        return audio && (Build.VERSION.SDK_INT < 29 || Build.VERSION.SDK_INT >= 30);
    }

    static final class FolderCount {

        int recordings;
        long newestMs;
    }

    /** Audio files in one folder and the newest one's time (0 when none or unreadable). */
    static FolderCount count(File folder) {
        FolderCount count = new FolderCount();
        File[] files = folder.listFiles();
        if (files == null) return count;
        for (File file : files) {
            if (!file.isFile() || !AUDIO.contains(extension(file.getName()))) continue;
            count.recordings++;
            count.newestMs = Math.max(count.newestMs, file.lastModified());
        }
        return count;
    }

    /** Newest first, at most {@code limit} items. */
    static List<JSONObject> list(Context context, int limit) {
        return list(context, limit, 0);
    }

    /** Most recordings the media index gives one list when no window is asked (the older bound). */
    private static final int MEDIA_MAX = 500;

    /**
     * Newest first, at most {@code limit} items, only ones saved since
     * {@code sinceMs} (0: any time). With a window ("Find my old calls", two
     * weeks back) the media index and the picked folder are asked for that
     * window only, so older archive files don't use up the bounded list.
     */
    static List<JSONObject> list(Context context, int limit, long sinceMs) {
        List<JSONObject> found = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        fromApp(context, found, seen);
        if (hasAudioAccess(context) || hasAllFilesAccess()) fromMediaIndex(context, found, seen, sinceMs, Math.max(MEDIA_MAX, limit));
        // Some phones hide the call folder from the media index (.nomedia), so
        // the maker's folders are also read by path where Android allows it.
        if (canReadFolders(context)) fromFolders(found, seen);
        // Folders the seller picked (S8): read through Android's folder grant, no other access needed.
        fromPickedFolders(context, found, seen, sinceMs);
        if (sinceMs > 0) found.removeIf(item -> item.optLong("addedMs") < sinceMs);
        found.sort((a, b) -> Long.compare(b.optLong("addedMs"), a.optLong("addedMs")));
        return found.size() > limit ? new ArrayList<>(found.subList(0, limit)) : found;
    }

    static JSONArray toJson(List<JSONObject> items) {
        JSONArray array = new JSONArray();
        for (JSONObject item : items) array.put(item);
        return array;
    }

    private static void fromMediaIndex(Context context, List<JSONObject> found, Set<String> seen, long sinceMs, int max) {
        Uri collection = Build.VERSION.SDK_INT >= 29
            ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String pathColumn = Build.VERSION.SDK_INT >= 29 ? MediaStore.MediaColumns.RELATIVE_PATH : MediaStore.MediaColumns.DATA;
        String[] projection = {
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            pathColumn,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
            "duration",
            MediaStore.MediaColumns.DATE_MODIFIED,
        };
        StringBuilder selection = new StringBuilder("(");
        for (int i = 0; i < PATH_HINTS.length; i++) {
            if (i > 0) selection.append(" OR ");
            selection.append("LOWER(").append(pathColumn).append(") LIKE ?");
        }
        selection.append(")");
        String[] values = PATH_HINTS;
        if (sinceMs > 0) {
            // The media index keeps whole seconds.
            selection.append(" AND ").append(MediaStore.MediaColumns.DATE_ADDED).append(" >= ?");
            values = Arrays.copyOf(PATH_HINTS, PATH_HINTS.length + 1);
            values[PATH_HINTS.length] = String.valueOf(sinceMs / 1000);
        }
        try (
            Cursor cursor = context
                .getContentResolver()
                .query(collection, projection, selection.toString(), values, MediaStore.MediaColumns.DATE_ADDED + " DESC")
        ) {
            if (cursor == null) return;
            while (cursor.moveToNext() && found.size() < max) {
                long id = cursor.getLong(0);
                String name = cursor.getString(1);
                String folder = cursor.getString(2);
                if (name == null || skip(folder) || !AUDIO.contains(extension(name))) continue;
                long size = cursor.getLong(4);
                if (!seen.add(fileKey(name, size))) continue;
                Uri uri = ContentUris.withAppendedId(collection, id);
                JSONObject entry = item("media:" + uri, name, folderLabel(folder), cursor.getLong(3) * 1000L, cursor.getLong(6), size, cursor.getString(5));
                // When the dialer last wrote it (automatic uploads check the file is unchanged before sending it).
                try { entry.put("modifiedMs", cursor.isNull(7) ? cursor.getLong(3) * 1000L : cursor.getLong(7) * 1000L); } catch (JSONException ignored) {}
                found.add(entry);
            }
        } catch (RuntimeException ignored) {
            // A phone without a media index, or a revoked permission: show nothing.
        }
    }

    private static void fromFolders(List<JSONObject> found, Set<String> seen) {
        File root = Environment.getExternalStorageDirectory();
        for (String relative : folders()) {
            File folder = new File(root, relative);
            File[] files = folder.listFiles();
            if (files == null) continue;
            for (File file : files) {
                if (!file.isFile() || !AUDIO.contains(extension(file.getName()))) continue;
                if (!seen.add(fileKey(file.getName(), file.length()))) continue;
                found.add(item("file:" + file.getAbsolutePath(), file.getName(), relative, file.lastModified(), 0, file.length(), null));
            }
        }
    }

    private static void fromPickedFolders(Context context, List<JSONObject> found, Set<String> seen, long sinceMs) {
        for (RecordingFolder.Document file : RecordingFolder.files(context, sinceMs)) {
            if (skip(file.folder) || !AUDIO.contains(extension(file.name))) continue;
            if (!seen.add(fileKey(file.name, file.size))) continue;
            String mime = file.mime == null || !file.mime.startsWith("audio/") ? null : file.mime;
            found.add(item("tree:" + file.uri, file.name, file.folder, file.modifiedMs, 0, file.size, mime));
        }
    }

    /** Conversations recorded in Sales Xray itself (AppRecorder). */
    private static void fromApp(Context context, List<JSONObject> found, Set<String> seen) {
        File dir = context.getExternalFilesDir(AppRecorder.FOLDER);
        File[] files = dir == null ? null : dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (!file.isFile() || file.length() == 0 || !AUDIO.contains(extension(file.getName()))) continue;
            if (!seen.add(fileKey(file.getName(), file.length()))) continue;
            JSONObject entry = item("app:" + file.getName(), file.getName(), "Sales X-Ray", file.lastModified(), 0, file.length(), null);
            boolean call = file.getName().startsWith(CallRecorderService.PREFIX);
            try {
                entry.put("title", call ? "Call recorded by Sales X-Ray" : "Recorded in Sales X-Ray");
                entry.put("inApp", true);
                entry.put("captured", call ? "accessibility" : "in_app");
            } catch (JSONException ignored) {}
            found.add(entry);
        }
    }

    private static JSONObject item(String source, String name, String folder, long addedMs, long durationMs, long size, String mime) {
        JSONObject json = new JSONObject();
        String ext = extension(name);
        try {
            json.put("source", source);
            json.put("name", name);
            json.put("title", title(name));
            json.put("folder", folder);
            json.put("addedMs", addedMs);
            json.put("durationMs", durationMs);
            json.put("size", size);
            json.put("ext", ext);
            json.put("mime", mime != null ? mime : mimeFor(ext));
            json.put("supported", SUPPORTED.contains(ext));
            // How it was captured, so quality can be compared (CEO 19 Oct): the phone's own
            // dialer here; "accessibility" or "in_app" for Sales X-Ray's own files (fromApp).
            json.put("captured", "dialer");
        } catch (JSONException ignored) {}
        return json;
    }

    /** "Call recording Ravi Sharma_241005_101530.m4a" becomes "Ravi Sharma". */
    static String title(String name) {
        String base = name.replaceFirst("\\.[^.]+$", "");
        base = base.replaceAll("(?i)^(call ?recording|call_rec|record|callrecord)[ _-]*", "");
        base = base.replaceAll("[_-]?\\d{6,}([_-]\\d{4,6})*$", "");
        base = base.replace('_', ' ').trim();
        return base.isEmpty() ? "Call recording" : base;
    }

    private static boolean skip(String folder) {
        if (folder == null) return false;
        String lower = folder.toLowerCase(Locale.ROOT);
        for (String word : SKIP) if (lower.contains(word)) return true;
        return false;
    }

    private static String folderLabel(String folder) {
        if (folder == null) return "";
        String trimmed = folder.replaceAll("/+$", "");
        int storage = trimmed.indexOf("/0/");
        return storage >= 0 ? trimmed.substring(storage + 3) : trimmed;
    }

    /** Treat the same file listed by the media index and a folder as one candidate. */
    static String fileKey(String name, long size) {
        return name.toLowerCase(Locale.ROOT) + ":" + size;
    }

    static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String mimeFor(String ext) {
        switch (ext) {
            case "m4a":
                return "audio/mp4";
            case "mp3":
            case "mpeg":
                return "audio/mpeg";
            case "wav":
                return "audio/wav";
            case "ogg":
            case "opus":
                return "audio/ogg";
            case "flac":
                return "audio/flac";
            case "aac":
                return "audio/aac";
            case "amr":
                return "audio/amr";
            case "awb":
                return "audio/amr-wb";
            case "3gp":
                return "audio/3gpp";
            default:
                return "application/octet-stream";
        }
    }

    static InputStream open(Context context, String source) throws IOException {
        if (source.startsWith("media:")) {
            InputStream stream = context.getContentResolver().openInputStream(mediaUri(source));
            if (stream == null) throw new IOException("recording_unavailable");
            return stream;
        }
        if (source.startsWith("tree:")) {
            InputStream stream = context.getContentResolver().openInputStream(RecordingFolder.allowed(context, source));
            if (stream == null) throw new IOException("recording_unavailable");
            return stream;
        }
        return new FileInputStream(allowedFile(context, source));
    }

    /**
     * A listed recording's size and last-written time now ({size, modifiedMs}), through the same checks as
     * {@link #open}; null when it is gone. Automatic uploads send a file only while both are unchanged.
     */
    static long[] stat(Context context, String source) throws IOException {
        if (source.startsWith("media:")) {
            try (Cursor cursor = context.getContentResolver().query(mediaUri(source),
                new String[] { MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED }, null, null, null)) {
                if (cursor == null || !cursor.moveToFirst()) return null;
                return new long[] { cursor.getLong(0), cursor.getLong(1) * 1000L };
            }
        }
        if (source.startsWith("tree:")) {
            try (Cursor cursor = context.getContentResolver().query(RecordingFolder.allowed(context, source), new String[] {
                android.provider.DocumentsContract.Document.COLUMN_SIZE, android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            }, null, null, null)) {
                if (cursor == null || !cursor.moveToFirst()) return null;
                return new long[] { cursor.getLong(0), cursor.getLong(1) };
            }
        }
        File file = allowedFile(context, source);
        return file.isFile() ? new long[] { file.length(), file.lastModified() } : null;
    }

    /** The same recordings as {@link #open}, as a file descriptor (AudioLevels decodes from it). */
    static ParcelFileDescriptor descriptor(Context context, String source) throws IOException {
        if (source.startsWith("media:")) {
            ParcelFileDescriptor descriptor = context.getContentResolver().openFileDescriptor(mediaUri(source), "r");
            if (descriptor == null) throw new IOException("recording_unavailable");
            return descriptor;
        }
        if (source.startsWith("tree:")) {
            ParcelFileDescriptor descriptor = context.getContentResolver().openFileDescriptor(RecordingFolder.allowed(context, source), "r");
            if (descriptor == null) throw new IOException("recording_unavailable");
            return descriptor;
        }
        return ParcelFileDescriptor.open(allowedFile(context, source), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    /** Duration from the readable recording, including files outside the media index. */
    static long durationMs(Context context, String source) {
        MediaMetadataRetriever media = new MediaMetadataRetriever();
        try (ParcelFileDescriptor descriptor = descriptor(context, source)) {
            media.setDataSource(descriptor.getFileDescriptor());
            return Long.parseLong(media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
        } catch (Exception unreadable) {
            return 0;
        } finally {
            try { media.release(); } catch (Exception ignored) {}
        }
    }

    /** Only the shared audio index, never contacts, calls or other providers. */
    private static Uri mediaUri(String source) throws IOException {
        Uri uri = Uri.parse(source.substring(6));
        if (!"media".equals(uri.getAuthority()) || uri.getPath() == null || !uri.getPath().contains("/audio/media/")) {
            throw new IOException("recording_not_allowed");
        }
        return uri;
    }

    private static File allowedFile(Context context, String source) throws IOException {
        if (source.startsWith("app:")) {
            // Only a file directly inside the app's own Recordings folder.
            File dir = context.getExternalFilesDir(AppRecorder.FOLDER);
            String name = source.substring(4);
            if (dir != null && !name.contains("/") && !name.contains("\\") && !name.startsWith(".")) {
                File file = new File(dir, name);
                if (file.getCanonicalPath().startsWith(dir.getCanonicalPath() + File.separator)) return file;
            }
            throw new IOException("recording_not_allowed");
        }
        if (source.startsWith("file:")) {
            File file = new File(source.substring(5));
            // Only files inside the known call-recorder folders may be read.
            String path = file.getCanonicalPath();
            File root = Environment.getExternalStorageDirectory();
            for (String relative : folders()) {
                if (path.startsWith(new File(root, relative).getCanonicalPath() + File.separator)) return file;
            }
        }
        throw new IOException("recording_not_allowed");
    }
}
