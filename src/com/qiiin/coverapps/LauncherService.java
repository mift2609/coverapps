package com.qiiin.coverapps;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class LauncherService extends AccessibilityService {
    private static final String TAG = "CoverApps";
    private static final String CHANNEL = "coverapps";
    private static final int COLS = 4;
    private static final int COVER_DISPLAY_ID = 1;

    private int displayId = COVER_DISPLAY_ID;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Context coverCtx;
    private WindowManager wm;
    private float density;
    private FrameLayout launcher;
    private LinearLayout grid;
    private LinearLayout nav;
    private WindowManager.LayoutParams launcherLp;
    private WindowManager.LayoutParams navLp;
    private boolean launcherAdded = false;
    private boolean navAdded = false;
    private int lastDisplayState = Display.STATE_UNKNOWN;
    private DisplayManager dm;
    private DisplayManager.DisplayListener displayListener;
    private IBinder overlayToken;
    private final List<Entry> entries = new ArrayList<>();

    private static class Entry {
        ActivityInfo ai;
        String label;
        Drawable icon;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override
    public void onInterrupt() { }

    @Override
    public void onServiceConnected() {
        if (launcher != null) return;
        displayId = COVER_DISPLAY_ID;

        dm = getSystemService(DisplayManager.class);
        Display cover = dm.getDisplay(displayId);
        if (cover == null) {
            for (Display d : dm.getDisplays()) {
                if (d.getDisplayId() != Display.DEFAULT_DISPLAY) {
                    cover = d;
                    break;
                }
            }
        }
        if (cover == null) {
            Log.e(TAG, "no cover display");
            return;
        }
        coverCtx = createDisplayContext(cover);
        wm = (WindowManager) coverCtx.getSystemService(Context.WINDOW_SERVICE);
        density = coverCtx.getResources().getDisplayMetrics().density;

        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(1, buildNotification());

        // Display 1 tidak dapat token overlay accessibility dari sistem (tak ada di
        // DisplayManager.getDisplays()), jadi pakai token overlay display 0.
        try {
            Context c0 = createDisplayContext(dm.getDisplay(0))
                    .createWindowContext(
                            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null);
            final WindowManager w0 = (WindowManager) c0.getSystemService(
                    Context.WINDOW_SERVICE);
            final View probe = new View(c0);
            WindowManager.LayoutParams lp0 = new WindowManager.LayoutParams(
                    1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSPARENT);
            probe.addOnAttachStateChangeListener(
                    new View.OnAttachStateChangeListener() {
                        @Override
                        public void onViewAttachedToWindow(View v) {
                            final IBinder token = v.getWindowToken();
                            Log.d(TAG, "overlayToken=" + token);
                            handler.post(() -> {
                                initOverlay(token);
                                try { w0.removeView(probe); } catch (Exception ignored) { }
                            });
                        }

                        @Override
                        public void onViewDetachedFromWindow(View v) { }
                    });
            w0.addView(probe, lp0);
        } catch (Throwable t) {
            Log.e(TAG, "probe fail", t);
        }
    }

    private void initOverlay(IBinder token) {
        if (launcher != null) return;
        overlayToken = token;
        buildLauncher();
        buildNav();

        launcherLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT);
        launcherLp.gravity = Gravity.TOP | Gravity.START;
        launcherLp.token = overlayToken;
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            launcherLp.setFitInsetsTypes(0);
            launcherLp.setFitInsetsSides(0);
            launcherLp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }

        navLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        navLp.gravity = Gravity.BOTTOM | Gravity.START;
        navLp.x = dp(4);
        navLp.y = dp(4);
        navLp.token = overlayToken;

        Display initial = dm.getDisplay(displayId);
        lastDisplayState = initial == null ? Display.STATE_UNKNOWN : initial.getState();
        displayListener = new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int id) { }

            @Override
            public void onDisplayRemoved(int id) { }

            @Override
            public void onDisplayChanged(int id) {
                if (id != displayId) return;
                Display d = dm.getDisplay(displayId);
                if (d == null) return;
                int state = d.getState();
                if (state == Display.STATE_ON && lastDisplayState != Display.STATE_ON) {
                    runRoot("wm dismiss-keyguard", false);
                    handler.postDelayed(LauncherService.this::showLauncher, 300);
                }
                lastDisplayState = state;
            }
        };
        dm.registerDisplayListener(displayListener, handler);

        if (lastDisplayState == Display.STATE_ON) {
            runRoot("wm dismiss-keyguard", false);
        }
        showLauncher();
    }

    private Notification buildNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL, "CoverApps", NotificationManager.IMPORTANCE_LOW));
        }
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle("CoverApps")
                .setContentText("Launcher layar cover aktif")
                .setSmallIcon(R.drawable.ic_stat)
                .setOngoing(true)
                .build();
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    private void buildLauncher() {
        launcher = new FrameLayout(coverCtx);
        launcher.setBackgroundColor(Color.parseColor("#0D1117"));

        ScrollView sv = new ScrollView(coverCtx);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);

        grid = new LinearLayout(coverCtx);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(4), dp(26), dp(4), dp(8));
        sv.addView(grid, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        launcher.addView(sv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void buildNav() {
        nav = new LinearLayout(coverCtx);
        nav.setOrientation(LinearLayout.HORIZONTAL);

        TextView home = makeButton("\u2630");
        home.setOnClickListener(v -> showLauncher());

        TextView back = makeButton("\u2190");
        back.setOnClickListener(v -> runRoot("input -d 1 keyevent KEYCODE_BACK", false));

        nav.addView(home);
        nav.addView(back);
    }

    private TextView makeButton(String text) {
        TextView b = new TextView(coverCtx);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xCC1F2937);
        b.setBackground(bg);
        int s = dp(42);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        b.setLayoutParams(lp);
        return b;
    }

    private void refreshApps() {
        entries.clear();
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN, null);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list = pm.queryIntentActivities(main, 0);
        String self = getPackageName();
        for (ResolveInfo ri : list) {
            if (ri.activityInfo == null) continue;
            if (self.equals(ri.activityInfo.packageName)) continue;
            Entry e = new Entry();
            e.ai = ri.activityInfo;
            CharSequence cs = ri.loadLabel(pm);
            e.label = cs == null ? ri.activityInfo.packageName : cs.toString();
            try {
                e.icon = ri.loadIcon(pm);
            } catch (Exception ex) {
                e.icon = null;
            }
            entries.add(e);
        }
        final Collator collator = Collator.getInstance();
        Collections.sort(entries, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return collator.compare(a.label, b.label);
            }
        });
    }

    private void populateGrid() {
        refreshApps();
        grid.removeAllViews();
        int count = entries.size();
        int iconSize = dp(52);
        for (int i = 0; i < count; i += COLS) {
            LinearLayout row = new LinearLayout(coverCtx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = 0; j < COLS; j++) {
                int idx = i + j;
                if (idx < count) {
                    final Entry e = entries.get(idx);
                    LinearLayout item = new LinearLayout(coverCtx);
                    item.setOrientation(LinearLayout.VERTICAL);
                    item.setGravity(Gravity.CENTER_HORIZONTAL);
                    item.setPadding(dp(2), dp(3), dp(2), dp(3));
                    LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    item.setLayoutParams(itemLp);

                    ImageView iv = new ImageView(coverCtx);
                    iv.setLayoutParams(new LinearLayout.LayoutParams(iconSize, iconSize));
                    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    iv.setImageDrawable(e.icon);

                    TextView tv = new TextView(coverCtx);
                    tv.setText(e.label);
                    tv.setTextColor(Color.parseColor("#E6EDF3"));
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                    tv.setGravity(Gravity.CENTER);
                    tv.setSingleLine(true);
                    tv.setEllipsize(TextUtils.TruncateAt.END);
                    tv.setMaxWidth(dp(116));
                    tv.setPadding(0, dp(2), 0, 0);

                    item.addView(iv);
                    item.addView(tv);
                    item.setOnClickListener(v -> launchApp(e.ai));
                    row.addView(item);
                } else {
                    View space = new View(coverCtx);
                    space.setLayoutParams(new LinearLayout.LayoutParams(
                            0, 1, 1f));
                    row.addView(space);
                }
            }
            grid.addView(row);
        }
    }

    private void showLauncher() {
        if (launcher == null) return;
        if (navAdded) {
            try { wm.removeView(nav); } catch (Exception ignored) { }
            navAdded = false;
        }
        if (launcherAdded) {
            try { wm.removeView(launcher); } catch (Exception ignored) { }
            launcherAdded = false;
        }
        populateGrid();
        try {
            wm.addView(launcher, launcherLp);
            launcherAdded = true;
        } catch (Exception e) {
            Log.e(TAG, "add launcher failed", e);
        }
    }

    private void hideLauncher() {
        if (launcherAdded) {
            try { wm.removeView(launcher); } catch (Exception ignored) { }
            launcherAdded = false;
        }
        if (nav != null && !navAdded) {
            try {
                wm.addView(nav, navLp);
                navAdded = true;
            } catch (Exception e) {
                Log.e(TAG, "add nav failed", e);
            }
        }
    }

    private void launchApp(final ActivityInfo ai) {
        hideLauncher();
        final String component = ai.packageName + "/" + ai.name;
        runRoot("am start --display " + displayId
                + " --user 0 -n " + component, true);
    }

    private void runRoot(final String cmd, final boolean reopenOnFail) {
        new Thread(() -> {
            int rc = -1;
            StringBuilder out = new StringBuilder();
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
                BufferedReader br = new BufferedReader(
                        new InputStreamReader(p.getInputStream()));
                String line;
                while ((line = br.readLine()) != null) {
                    out.append(line).append('\n');
                }
                br.close();
                rc = p.waitFor();
            } catch (Exception e) {
                out.append("exec error: ").append(e);
            }
            Log.d(TAG, "root [" + cmd + "] rc=" + rc + " out=" + out);
            if (reopenOnFail && rc != 0) {
                handler.post(LauncherService.this::showLauncher);
            }
        }).start();
    }

    @Override
    public void onDestroy() {
        if (dm != null && displayListener != null) {
            try { dm.unregisterDisplayListener(displayListener); } catch (Exception ignored) { }
        }
        if (wm != null) {
            if (launcherAdded) {
                try { wm.removeView(launcher); } catch (Exception ignored) { }
            }
            if (navAdded) {
                try { wm.removeView(nav); } catch (Exception ignored) { }
            }
        }
        super.onDestroy();
    }
}
