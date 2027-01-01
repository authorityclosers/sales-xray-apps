package com.authorityclosers.salesxray;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Only a tap on the native page creates a one-use approval. No serialized form. */
final class CompanyConsent {
    static final class Yes {
        final String scope, origin;
        private boolean used;
        private Yes(String scope, String origin) { this.scope = scope; this.origin = origin; }
        synchronized boolean consume(String verified, String base) {
            if (used) return false;
            used = true;
            return scope.equals(verified) && origin.equals(base);
        }
    }

    static String company(JSONObject directory, String tenant) {
        if (tenant.isEmpty() || !tenant.equals(directory.optString("selected_tenant_id"))) return "";
        JSONArray items = directory.optJSONArray("workspaces");
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject row = items.optJSONObject(i);
            if (row != null && tenant.equals(row.optString("tenant_id")) && row.optBoolean("sales_xray_enabled")
                    && "organisation".equals(row.optString("kind"))) return row.optString("name").trim();
        }
        return "";
    }

    static boolean sameOrigin(String base, Uri uri) {
        return base != null && uri != null && "https".equals(uri.getScheme()) && uri.getUserInfo() == null
            && (uri.getPort() == -1 || uri.getPort() == 443) && base.equals("https://" + uri.getHost());
    }

    private final Activity activity;
    private final Dialog dialog;
    private final LinearLayout page;
    private final int ink, muted, teal, surface, line, ground, onTeal;

    private CompanyConsent(Activity activity, String company, String title) {
        this.activity = activity;
        boolean dark = (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        ink = dark ? 0xfff5f5f7 : 0xff0a0c10;
        muted = dark ? 0xffa1a1a8 : 0xff5b626e;
        teal = dark ? 0xff2dd4bf : 0xff07746b;
        onTeal = dark ? 0xff0b0c0e : Color.WHITE;
        surface = dark ? 0xff1c1c1e : Color.WHITE;
        line = dark ? 0xff2a2a2d : 0xffe4e6eb;
        ground = dark ? 0xff0b0c0e : 0xfff7f8fa;
        dialog = new Dialog(activity, dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar) {
            @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
                int mask = android.view.MotionEvent.FLAG_WINDOW_IS_OBSCURED;
                if (android.os.Build.VERSION.SDK_INT >= 29) mask |= android.view.MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED;
                if ((event.getFlags() & mask) != 0) { cancel(); return true; }
                return super.dispatchTouchEvent(event);
            }
        };
        dialog.setTitle(title);
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(ground);
        scroll.setFitsSystemWindows(true);
        page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(16), dp(20), dp(24));
        scroll.addView(page);
        dialog.setContentView(scroll);
        text(page, company, 15, teal, true);
        text(page, title, 29, ink, true).setPadding(0, dp(22), 0, dp(18));
    }

    private int dp(int value) { return Math.round(activity.getResources().getDisplayMetrics().density * value); }

    private GradientDrawable shape(int fill) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(16));
        if (fill == surface) shape.setStroke(dp(1), line);
        return shape;
    }

    private TextView text(LinearLayout parent, String words, int size, int color, boolean bold) {
        TextView t = new TextView(activity);
        t.setText(words);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(dp(2), 1);
        t.setPadding(0, dp(4), 0, dp(4));
        parent.addView(t, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        return t;
    }

    private TextView action(String label, boolean primary, Runnable tap) {
        TextView t = text(page, label, 16, primary ? onTeal : ink, true);
        t.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View v, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(v, info);
                info.setClassName("android.widget.Button");
            }
        });
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(54));
        t.setFocusable(true);
        t.setFilterTouchesWhenObscured(true);
        t.setBackground(shape(primary ? teal : surface));
        ((LinearLayout.LayoutParams) t.getLayoutParams()).topMargin = dp(10);
        t.setOnClickListener(v -> {
            if (!dialog.isShowing() || activity.isFinishing() || activity.isDestroyed() || !v.isEnabled()) return;
            if (activity instanceof androidx.lifecycle.LifecycleOwner &&
                    !((androidx.lifecycle.LifecycleOwner) activity).getLifecycle().getCurrentState()
                        .isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return;
            v.setEnabled(false);
            tap.run();
        });
        return t;
    }

    static Dialog show(Activity a, String company, String scope, String base, Consumer<Yes> answer) {
        CompanyConsent ui = new CompanyConsent(a, company, "Log work calls?");
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ui.shape(ui.surface));
        int pad = ui.dp(16);
        card.setPadding(pad, pad, pad, pad);
        ui.page.addView(card);
        ui.text(card, "Your work SIM", 18, ui.teal, true);
        ui.text(card, "Sales XRay checks call history on all lines on this phone to save work SIM calls with your company's leads, even when the app is closed or not in use. This includes the number, time, length, direction and call type, including missed calls. With two SIMs you then choose your work SIM. Automatic logging waits for your choice.", 16, ui.ink, false);
        ui.text(card, "Who can see them", 18, ui.teal, true).setPadding(0, pad, 0, 0);
        ui.text(card, "Matching calls are sent to " + company + " when you are connected. You, and owners, administrators, sales managers and viewers with access to the lead, can see them.", 16, ui.ink, false);
        ui.text(card, "On this phone", 18, ui.teal, true).setPadding(0, pad, 0, 0);
        ui.text(card, "Calls with other numbers are checked on this phone and not sent. Matched calls wait on this phone while you stay signed in. Logging starts again from your next sign-in. Add earlier calls by hand.", 16, ui.ink, false);
        ui.text(card, "Line IDs and recent use stay on this phone. We check calls from setup or your latest sign-in against the leads assigned to you at the time. We send check status and use matching calls for follow-up reminders.", 16, ui.ink, false);
        TextView policy = ui.text(ui.page, "Privacy policy", 15, ui.teal, true);
        policy.setMinHeight(ui.dp(48));
        policy.setGravity(Gravity.CENTER_VERTICAL);
        policy.setFocusable(true);
        policy.setOnClickListener(v -> {
            try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(base + "/privacy"))); }
            catch (android.content.ActivityNotFoundException unavailable) { policy.setText(base + "/privacy"); }
        });
        boolean blocked = PermissionAsks.anyBlocked(a, CallLogSync.wanted());
        if (!CallLogSync.hasAccess(a)) ui.text(ui.page, blocked ? "Allow call history in phone settings, then return to setup."
            : "Android may ask for access to call history.", 14, ui.muted, false);
        ui.action(blocked ? "Open settings" : "Log work calls", true, () -> {
            if (blocked) {
                ui.dialog.cancel();
                a.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + a.getPackageName())));
                return;
            }
            ui.dialog.setOnDismissListener(null);
            ui.dialog.dismiss();
            answer.accept(new Yes(scope, base));
        }).setId(android.R.id.button1);
        ui.action("Not now", false, ui.dialog::cancel).setId(android.R.id.button2);
        ui.dialog.setOnDismissListener(d -> answer.accept(null));
        ui.dialog.show();
        return ui.dialog;
    }

    static Dialog choose(Activity a, String company, JSONArray lines, Consumer<String> answer) {
        CompanyConsent ui = new CompanyConsent(a, company, "Which SIM is for work?");
        ui.text(ui.page, "Choose the line you use for work. Logging on your new selection starts now. Line numbers below are labels, not SIM slots.", 16, ui.ink, false);
        RadioGroup options = new RadioGroup(a);
        options.setId(android.R.id.list);
        options.setBackground(ui.shape(ui.surface));
        ui.page.addView(options);
        for (int i = 0; i < lines.length(); i++) {
            JSONObject row = lines.optJSONObject(i);
            if (row == null || row.optString("id").isEmpty()) continue;
            RadioButton option = new RadioButton(a);
            option.setFilterTouchesWhenObscured(true);
            option.setId(View.generateViewId());
            option.setTag(row.optString("id"));
            option.setText(row.optString("label", "Line " + (i + 1)) + "  ·  Last used " +
                android.text.format.DateUtils.getRelativeDateTimeString(a, row.optLong("date"), 60000, 86400000, 0));
            option.setTextColor(ui.ink);
            option.setMinHeight(ui.dp(62));
            options.addView(option);
        }
        if (options.getChildCount() == 0) ui.text(ui.page, "The phone hasn’t identified distinct lines yet.", 16, ui.ink, true);
        ui.text(ui.page, "Make a call on each line, work SIM last. Reopen this page and check the times before choosing.", 15, ui.muted, false);
        TextView use = ui.action("Use this SIM", true, () -> {
            View checked = options.findViewById(options.getCheckedRadioButtonId());
            if (checked == null) return;
            ui.dialog.setOnDismissListener(null);
            ui.dialog.dismiss();
            answer.accept((String) checked.getTag());
        });
        use.setId(android.R.id.button1);
        use.setEnabled(false);
        use.setAlpha(.45f);
        options.setOnCheckedChangeListener((group, id) -> { use.setEnabled(id != -1); use.setAlpha(id == -1 ? .45f : 1); });
        ui.action("Not now", false, ui.dialog::cancel);
        ui.dialog.setOnDismissListener(d -> answer.accept(null));
        ui.dialog.show();
        return ui.dialog;
    }
}
