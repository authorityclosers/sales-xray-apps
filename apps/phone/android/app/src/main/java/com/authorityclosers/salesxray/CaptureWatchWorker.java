package com.authorityclosers.salesxray;
import android.content.Context;
import androidx.annotation.NonNull;
import androidx.work.*;
public class CaptureWatchWorker extends Worker {
    public CaptureWatchWorker(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }
    @NonNull public Result doWork() {
        if (!BuildConfig.DIRECT) return Result.success();
        Context c = getApplicationContext();
        boolean off = !AutoCapture.prefs(c).getBoolean("on", false);
        // The seller's own Off stays off; uploads this phone turned off by itself look for their seller first.
        if (off && !AutoCapture.comesBack(c)) return Result.success();
        CaptureNet.begin();
        try {
            if (off && (!CaptureNet.await(c, this) || !AutoCapture.restore(c))) return Result.success();
            // The call-end trigger again on every look: it does not survive a reboot or an update (CaptureTriggerJob).
            CaptureTrigger.arm(c);
            if (!CaptureNet.await(c, this)) return Result.retry();
            AutoCapture.scan(c); return Result.success();
        }
        catch (CaptureApi.Failure e) {
            // Signed out or refused: uploads stay on, the seller is told, and the next look resumes them.
            String reason = AutoCapture.explain(null, e);
            if (CaptureRules.RETRY.equals(reason)) return Result.retry();
            if (off) return Result.success();
            AutoCapture.pause(c, reason);
            return Result.success();
        }
        catch (Exception e) { return Result.retry(); }
        finally { CaptureNet.end(); }
    }
}
