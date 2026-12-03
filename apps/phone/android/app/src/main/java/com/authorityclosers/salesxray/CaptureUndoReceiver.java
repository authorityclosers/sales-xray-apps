package com.authorityclosers.salesxray;
import android.content.*;
import org.json.JSONObject;
public class CaptureUndoReceiver extends BroadcastReceiver {
    public void onReceive(Context c, Intent intent) {
        String id = intent.getStringExtra("id");
        if (id == null) return;
        try {
            JSONObject job = AutoCapture.job(c, id);
            AutoCapture.decline(c, id, job.optString("identity"));
        } catch (Exception ignored) { }
    }
}
