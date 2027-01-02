package com.authorityclosers.salesxray;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/** One confirmed seller, one document, one system save request at a time. */
final class LocalChoice {
    static final int CREATE = 7168;
    private final Activity activity;
    private final LocalCopies copies;
    private final String person;
    private final List<JSONObject> rows;
    private Dialog dialog;
    private boolean retired, picking;

    LocalChoice(Activity activity, String person) {
        this.activity = activity;
        this.person = person;
        copies = new LocalCopies(activity);
        rows = copies.visible(person, System.currentTimeMillis());
    }

    boolean forPerson(String current) { return person.equals(current); }

    void close() {
        retired = true;
        if (dialog != null) dialog.dismiss();
    }

    private void tell(String text) {
        if (!retired) Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    private void notice(String heading, String text, Runnable acknowledge) {
        dialog.setCancelable(false);
        ((TextView) dialog.findViewById(R.id.local_title)).setText(heading);
        ((TextView) dialog.findViewById(R.id.local_message)).setText(text);
        dialog.findViewById(R.id.local_delete).setVisibility(View.GONE);
        dialog.findViewById(R.id.local_later).setVisibility(View.GONE);
        TextView ok = dialog.findViewById(R.id.local_save);
        ok.setText("OK");
        ok.setOnClickListener(v -> {
            dialog.dismiss();
            if (retired) return;
            acknowledge.run();
            show();
        });
        display();
    }

    static String sharedDay(long modified) {
        return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(modified));
    }

    void show() {
        if (retired || activity.isFinishing() || activity.isDestroyed()) return;
        boolean delayed = ((DialerApplication) activity.getApplication()).takeNotice();
        List<Long> locked = copies.lockedTimes();
        long count = copies.folderCount(person);
        long notice = copies.notice();
        if (!delayed && rows.isEmpty() && locked.isEmpty() && count == 0 && notice == 0) return;
        dialog = new Dialog(activity, NightMode.dark(activity)
            ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialer_local_files);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnCancelListener(ignored -> later());
        TextView title = dialog.findViewById(R.id.local_title);
        TextView message = dialog.findViewById(R.id.local_message);
        TextView dates = dialog.findViewById(R.id.local_dates);
        TextView delete = dialog.findViewById(R.id.local_delete);
        TextView later = dialog.findViewById(R.id.local_later);
        View save = dialog.findViewById(R.id.local_save);
        DateFormat date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
        if (delayed) {
            notice("Some older work has not come over yet.",
                "It is still on this phone. We'll try again when you reopen the app.", () -> {});
            return;
        }
        if (notice != 0) {
            List<String> kinds = new java.util.ArrayList<>();
            if ((notice & 1) != 0) kinds.add("unsent problem reports or feedback");
            if ((notice & 2) != 0) kinds.add("unfinished notes");
            if ((notice & 4) != 0) kinds.add("unsent chat messages");
            if ((notice & 8) != 0) kinds.add("waiting changes");
            notice("Some items from the old version can't be sent or opened in this version.",
                android.text.TextUtils.join(", ", kinds) + ".", () -> copies.acknowledgeKinds(notice));
            return;
        }
        if (!locked.isEmpty()) {
            StringBuilder datesOnly = new StringBuilder();
            for (long time : locked) datesOnly.append("Shared on ").append(sharedDay(time)).append("\n");
            notice(locked.size() == 1 ? "1 recording from the old version stays locked in this app"
                : locked.size() + " recordings from the old version stay locked in this app",
                datesOnly + "\nWe can't tell which seller shared it. It may still be in this phone's own recordings. "
                    + "Removing the app deletes the locked copy.", () -> copies.acknowledge("lockedSeen"));
            return;
        }
        if (count > 0) {
            notice(count == 1 ? "1 more recording may not have been uploaded" : count + " more recordings may not have been uploaded",
                "This version won't upload them. Check your phone's recordings folder.",
                () -> copies.clearFolderCount(person));
            return;
        }
        title.setText(rows.size() == 1 ? "1 recording may not have been sent" : rows.size() + " recordings may not have been sent");
        StringBuilder lines = new StringBuilder();
        for (JSONObject row : rows) {
            if (lines.length() > 0) lines.append('\n');
            lines.append(date.format(new Date(row.optLong("at"))));
            if (row.has("lead")) lines.append(" · ").append(row.optString("lead"));
        }
        dates.setText(lines.toString());
        later.setOnClickListener(v -> later());
        save.setOnClickListener(v -> {
            dialog.dismiss();
            next();
        });
        delete.setOnClickListener(v -> {
            title.setText(rows.size() == 1 ? "Delete this recording?" : "Delete these recordings?");
            message.setText("This removes the app’s copies permanently. You can’t undo this.");
            save.setVisibility(View.GONE);
            delete.setText("Delete permanently");
            delete.setOnClickListener(confirmed -> {
                dialog.dismiss();
                try {
                    for (JSONObject row : rows) copies.remove(row);
                } catch (RuntimeException failed) {
                    tell("Couldn’t delete all the recordings. Try again when you reopen the app.");
                }
            });
            later.setText("Cancel");
            later.setOnClickListener(cancel -> {
                dialog.dismiss();
                show();
            });
        });
        display();
    }

    private void display() {
        dialog.show();
        dialog.getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
    }

    private void later() {
        dialog.dismiss();
        try {
            copies.later(person, System.currentTimeMillis());
        } catch (RuntimeException failed) {
            tell("Couldn’t save your choice. The recordings are still in the app.");
        }
    }

    private void next() {
        if (retired || rows.isEmpty()) return;
        JSONObject row = rows.get(0);
        String date = new SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(new Date(row.optLong("at")));
        String name = row.optString("name");
        String extension = name.substring(name.lastIndexOf('.') + 1);
        if (!extension.matches("[a-zA-Z0-9]{1,6}")) extension = "audio";
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("audio/*").putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            .putExtra(Intent.EXTRA_TITLE, "Call recording " + date + "." + extension);
        try {
            picking = true;
            activity.startActivityForResult(create, CREATE);
        } catch (RuntimeException unavailable) {
            picking = false;
            kept();
        }
    }

    private void kept() {
        tell("Not saved. Your recording is still in the app.");
        show();
    }

    void result(Uri uri) {
        if (!picking || retired) return;
        picking = false;
        if (uri == null || !"content".equals(uri.getScheme())) {
            kept();
            return;
        }
        JSONObject row = rows.get(0);
        ContentResolver resolver = activity.getContentResolver();
        new Thread(() -> {
            try {
                File file = copies.source(row);
                LocalCopies.copy(file, new LocalCopies.Document() {
                    public OutputStream open() throws IOException { return resolver.openOutputStream(uri, "wt"); }
                    public void discard() throws IOException {
                        android.provider.DocumentsContract.deleteDocument(resolver, uri);
                    }
                    public InputStream reopen() throws IOException { return resolver.openInputStream(uri); }
                });
            } catch (IOException | RuntimeException failed) {
                activity.runOnUiThread(this::kept);
                return;
            }
            activity.runOnUiThread(() -> {
                if (retired) return;
                try {
                    copies.remove(row);
                    rows.remove(0);
                    if (rows.isEmpty()) tell("Saved to this phone.");
                    else next();
                } catch (RuntimeException failed) {
                    tell("Saved. Couldn’t remove the app’s copy.");
                }
            });
        }, "local-save").start();
    }
}
