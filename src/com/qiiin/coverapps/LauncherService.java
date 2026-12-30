package com.qiiin.coverapps;

import android.accessibilityservice.AccessibilityService;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Display;
import android.view.OrientationEventListener;
import android.view.Gravity;
import android.view.MotionEvent;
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
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LauncherService extends AccessibilityService {
    private static final String TAG = "CoverApps";
    private static final String CHANNEL = "coverapps";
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
    private FrameLayout navEdge;
    private WindowManager.LayoutParams navEdgeLp;
    private boolean navEdgeAdded = false;
    private boolean appMode = false;
    private String pendingPackage;
    private OrientationEventListener orientListener;
    private int lastAutoLock = -1;
    private boolean overlaysHiddenForDialog = false;
    private boolean portrait = false;
    private int lastRotation = -1;
    private int lastDispW = -1;
    private int lastDispH = -1;
    private BroadcastReceiver batReceiver;
    private String lastComponent;
    private LinearLayout headerView;
    private ScrollView launcherScroll;
    private boolean recentsEmpty;
    private FrameLayout drawer;
    private TextView drawerTitle;
    private LinearLayout dock;
    private LinearLayout homeGrid;
    private boolean appsDirty = true;
    private boolean gridDirty = true;
    private boolean gridBuilt;

    private final Runnable hideNavRunnable = new Runnable() {
        @Override
        public void run() {
            hideNavButtons();
        }
    };

    private LinearLayout statusBar;
    private WindowManager.LayoutParams statusLp;
    private boolean statusAdded = false;
    private TextView headerClock;
    private TextView headerDate;
    private TextView headerBattery;
    private TextView hintView;
    private boolean hintDismissed;
    private boolean torchOn;
    private boolean nfcOn;
    private boolean dndOn;
    private boolean rotationLocked;
    private boolean homePortrait;
    private static final long ORIENTATION_SETTLE_MS = 2200L;
    private static final long ORIENTATION_RETRY_MS = 700L;
    private static final int ORIENTATION_MAX_RETRIES = 3;
    private int orientationRetries;
    private int batteryPct = -1;
    private boolean batteryCharging;
    private TextView panelInfo;
    private TextView notifView;
    private TextView tvClock;
    private ImageView ivWifi;
    private ImageView ivBt;
    private ImageView ivSignal;
    private TextView tvWifi;
    private TextView tvData;
    private TextView tvAir;
    private TextView tvBt;
    private boolean wifiOn;
    private volatile boolean statusBusy;
    private volatile int notifGen;
    private boolean dataOn;
    private boolean airOn;
    private boolean btOn;

    private FrameLayout panel;
    private WindowManager.LayoutParams panelLp;
    private boolean panelAdded = false;
    private boolean panelNotifMode = false;
    private TextView panelTitle;
    private LinearLayout quickSection;
    private LinearLayout notifSection;
    private FrameLayout recents;
    private WindowManager.LayoutParams recentsLp;
    private boolean recentsAdded = false;
    private LinearLayout recentsList;
    private volatile int recentsGen;
    private volatile long recentsClearedAt;
    private volatile long recentsClearedUptime;
    private TextView btnWifi;
    private TextView btnData;
    private TextView btnAir;
    private TextView btnBt;
    private TextView btnTorch;
    private TextView btnHotspot;
    private TextView btnNfc;
    private TextView btnDnd;
    private TextView btnRot;
    private boolean hotspotOn;
    private LinearLayout notifList;
    private int notifCount = 0;

    private int lastDisplayState = Display.STATE_UNKNOWN;
    private DisplayManager dm;
    private DisplayManager.DisplayListener displayListener;
    private BroadcastReceiver pkgReceiver;
    private final List<Entry> entries = new ArrayList<>();

    private static class Entry {
        ActivityInfo ai;
        String label;
        Drawable icon;
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateClock();
            updateBattery();
            Display d = dm == null ? null : dm.getDisplay(displayId);
            if (d != null && d.getState() == Display.STATE_ON) refreshStatus();
            handler.postDelayed(this, 15000);
        }
    };

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkgCs = event.getPackageName();
        if (pkgCs == null) return;
        String pkg = pkgCs.toString();
        if (pendingPackage != null && pkg.equals(pendingPackage)) {
            pendingPackage = null;
            handler.postDelayed(this::hideLauncher, 120);
        } else if (appMode && pendingPackage == null
                && !pkg.equals(lastComponent == null ? ""
                        : lastComponent.substring(0, Math.max(0, lastComponent.indexOf("/"))))
                && (pkg.equals("com.android.systemui")
                        || pkg.equals("com.sec.android.app.launcher"))) {
            showLauncher();
        }
    }

    private final Runnable dialogWatcher = new Runnable() {
        @Override
        public void run() {
            handler.postDelayed(this, 600);
            if (!appMode) {
                if (overlaysHiddenForDialog) restoreOverlaysAfterDialog();
                return;
            }
            new Thread(() -> {
                final boolean showing = rootOut(
                        "dumpsys activity activities | grep -m1 topResumedActivity")
                        .contains("permissioncontroller");
                handler.post(() -> {
                    if (showing) hideOverlaysForDialog();
                    else restoreOverlaysAfterDialog();
                });
            }).start();
        }
    };

    private void hideOverlaysForDialog() {
        if (overlaysHiddenForDialog || wm == null) return;
        overlaysHiddenForDialog = true;
        handler.removeCallbacks(hideNavRunnable);
        hidePanel();
        hideRecents();
        if (statusAdded) {
            try { wm.removeView(statusBar); } catch (Exception ignored) { }
            statusAdded = false;
        }
        if (navAdded) {
            try { wm.removeView(nav); } catch (Exception ignored) { }
            navAdded = false;
        }
        if (navEdgeAdded) {
            try { wm.removeView(navEdge); } catch (Exception ignored) { }
            navEdgeAdded = false;
        }
    }

    private void restoreOverlaysAfterDialog() {
        if (!overlaysHiddenForDialog) return;
        overlaysHiddenForDialog = false;
        if (appMode) {
            raiseStatus();
            hideNavButtons();
        } else {
            raiseStatus();
            showNavButtons();
        }
    }

    @Override
    public void onInterrupt() { }

    @Override
    public void onServiceConnected() {
        if (launcher != null) return;
        SharedPreferences prefs = getSharedPreferences("coverapps", MODE_PRIVATE);
        recentsClearedAt = prefs.getLong("recentsClearedAt", 0);
        recentsClearedUptime = prefs.getLong("recentsClearedUptime", 0);
        displayId = COVER_DISPLAY_ID;

        dm = getSystemService(DisplayManager.class);
        Display cover = dm.getDisplay(displayId);
        if (cover == null) {
            for (Display d : dm.getDisplays()) {
                if (d.getDisplayId() != Display.DEFAULT_DISPLAY) {
                    cover = d;
                    displayId = d.getDisplayId();
                    break;
                }
            }
        }
        if (cover == null) {
            Log.e(TAG, "no cover display");
            return;
        }
        coverCtx = createDisplayContext(cover);
        android.content.res.Configuration cfg = new android.content.res.Configuration(coverCtx.getResources().getConfiguration());
        cfg.densityDpi = 160;
        cfg.fontScale = 1.0f;
        coverCtx = coverCtx.createConfigurationContext(cfg);
        wm = (WindowManager) coverCtx.getSystemService(Context.WINDOW_SERVICE);
        refreshOrientation(cover);
        lastRotation = cover.getRotation();
        // Layar cover native 512x260@160dpi; reset override lama biar bisa diputar.
        runRoot("wm size reset -d " + displayId
                + " 2>/dev/null; wm density reset -d " + displayId
                + " 2>/dev/null; wm fixed-to-user-rotation -d " + displayId
                + " enabled", false);

        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(1, buildNotification());

        buildLauncher();
        buildNav();
        buildStatusBar();
        buildPanel();
        buildRecents();

        // TYPE_PRESENTATION (2037): tidak butuh token overlay, ada di atas activity
        // (termasuk Settings) dan tidak disembunyikan flag hide-non-system-overlay.
        final int overlayType = 2037;
        launcherLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT);
        launcherLp.gravity = Gravity.TOP | Gravity.START;

        navLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        navLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;

        navEdgeLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                dp(16),
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        navEdgeLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;

        statusLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        statusLp.gravity = Gravity.TOP | Gravity.START;

        panelLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        panelLp.gravity = Gravity.TOP | Gravity.START;

        recentsLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT);
        recentsLp.gravity = Gravity.TOP | Gravity.START;

        if (android.os.Build.VERSION.SDK_INT >= 30) {
            for (WindowManager.LayoutParams lp : new WindowManager.LayoutParams[]{
                    launcherLp, navLp, navEdgeLp, statusLp, panelLp, recentsLp}) {
                lp.setFitInsetsTypes(0);
                lp.setFitInsetsSides(0);
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
        }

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
                DisplayMetrics m = coverCtx.getResources().getDisplayMetrics();
                int rot = d.getRotation();
                boolean rotChanged = rot != lastRotation;
                boolean sizeChanged = m.widthPixels != lastDispW
                        || m.heightPixels != lastDispH;
                // Jangan kunci ke orientasi launcher saat app terbuka. App
                // boleh minta landscape/portrait sendiri; kalau kunci di sini,
                // Speedtest (landscape) akan melingkar landscape->portrait.
                // Orientasi app dikunci nanti di stabilizeAppOrientation(),
                // setelah app stabil dan teriyakn penuh di layar cover.
                lastRotation = rot;
                if (launcher != null && (rotChanged || sizeChanged)) {
                    rebuildForRotation(d);
                    return;
                }
                int state = d.getState();
                if (state == Display.STATE_ON && lastDisplayState != Display.STATE_ON) {
                    updateClock();
                    updateBattery();
                    runRoot("wm dismiss-keyguard", false);
                    if (!appMode) showLauncher();
                    else {
                        raiseStatus();
                        restoreAppAfterWake();
                    }
                }
                lastDisplayState = state;
            }
        };
        dm.registerDisplayListener(displayListener, handler);

        pkgReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                appsDirty = true;
                gridDirty = true;
                handler.post(() -> {
                    // Grid sing lagi katon langsung dibangun maneh;
                    // nek launcher lagi didhelikake, cukup ditandai kotor.
                    if (launcherAdded) populateGrid();
                });
            }
        };
        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
        pf.addDataScheme("package");
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(pkgReceiver, pf, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(pkgReceiver, pf);
        }

        batReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                updateClock();
                updateBattery();
            }
        };
        IntentFilter bf = new IntentFilter();
        bf.addAction(Intent.ACTION_BATTERY_CHANGED);
        bf.addAction(Intent.ACTION_POWER_CONNECTED);
        bf.addAction(Intent.ACTION_POWER_DISCONNECTED);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(batReceiver, bf, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(batReceiver, bf);
        }

        if (lastDisplayState == Display.STATE_ON) {
            runRoot("wm dismiss-keyguard", false);
        }
        updateClock();
        handler.post(tick);
        handler.post(dialogWatcher);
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
                .setContentText("Launcher layar sampul aktif")
                .setSmallIcon(R.drawable.ic_stat)
                .setOngoing(true)
                .build();
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    private int cols() {
        return portrait ? 3 : 4;
    }

    private void refreshOrientation(Display d) {
        DisplayMetrics m = coverCtx.getResources().getDisplayMetrics();
        density = 1.0f; // cover 512x260@160dpi; metrics bisa 2x sakwise reboot
        if (d != null) {
            int rot = d.getRotation();
            portrait = rot == android.view.Surface.ROTATION_90
                    || rot == android.view.Surface.ROTATION_270;
        } else {
            portrait = m.heightPixels > m.widthPixels;
        }
        rotationLocked = portrait;
        if (!appMode) homePortrait = portrait;
        lastDispW = m.widthPixels;
        lastDispH = m.heightPixels;
    }

    private class SwipeFrameLayout extends FrameLayout {
        private float downY;
        private float downX;
        private boolean opened;

        SwipeFrameLayout(Context c) {
            super(c);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downY = ev.getY();
                    downX = ev.getX();
                    opened = false;
                    break;
                case MotionEvent.ACTION_MOVE: {
                    float dy = ev.getY() - downY;
                    float dx = ev.getX() - downX;
                    if (!opened && Math.abs(dy) > Math.abs(dx)) {
                        if (dy > dp(14)) {
                            opened = true;
                            if (drawer != null
                                    && drawer.getVisibility() == View.VISIBLE) {
                                hideDrawer();
                            } else if (downY < dp(48)) {
                                showPanel(downX < getWidth() / 2f);
                            } else {
                                showPanel(true);
                            }
                            return true;
                        }
                        if (downY > dp(80) && dy < -dp(36)
                                && (drawer == null
                                        || drawer.getVisibility() != View.VISIBLE)) {
                            opened = true;
                            showDrawer();
                            return true;
                        }
                    }
                    break;
                }
            }
            if (opened) return true;
            return super.dispatchTouchEvent(ev);
        }
    }

    private class SwipeUpFrameLayout extends FrameLayout {
        private float downY;
        private float downX;

        SwipeUpFrameLayout(Context c) {
            super(c);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downY = ev.getY();
                    downX = ev.getX();
                    break;
                case MotionEvent.ACTION_MOVE: {
                    float dy = ev.getY() - downY;
                    float dx = ev.getX() - downX;
                    if (dy < -dp(36) && Math.abs(dy) > Math.abs(dx)) {
                        hidePanel();
                        hideRecents();
                        return true;
                    }
                    if (Math.abs(dx) > dp(48) && Math.abs(dx) > Math.abs(dy)) {
                        if (panelNotifMode && dx > 0) setPanelMode(false);
                        else if (!panelNotifMode && dx < 0) setPanelMode(true);
                        downX = ev.getX();
                        downY = ev.getY();
                        return true;
                    }
                    break;
                }
                case MotionEvent.ACTION_UP:
                    if (downY > getHeight() - dp(64)
                            && Math.abs(ev.getY() - downY) < dp(12)
                            && Math.abs(ev.getX() - downX) < dp(12)) {
                        hidePanel();
                        return true;
                    }
                    break;
            }
            return super.dispatchTouchEvent(ev);
        }
    }

    private void rebuildForRotation(Display d) {
        if (wm == null) return;
        boolean wasAppMode = appMode;
        if (panelAdded) {
            try { wm.removeView(panel); } catch (Exception ignored) { }
        }
        if (recentsAdded) {
            try { wm.removeView(recents); } catch (Exception ignored) { }
        }
        if (statusAdded) {
            try { wm.removeView(statusBar); } catch (Exception ignored) { }
        }
        if (launcherAdded) {
            try { wm.removeView(launcher); } catch (Exception ignored) { }
        }
        if (navAdded) {
            try { wm.removeView(nav); } catch (Exception ignored) { }
        }
        if (navEdgeAdded) {
            try { wm.removeView(navEdge); } catch (Exception ignored) { }
        }
        launcherAdded = navAdded = navEdgeAdded = false;
        statusAdded = panelAdded = recentsAdded = false;
        handler.removeCallbacks(hideNavRunnable);
        coverCtx = createDisplayContext(d);
        wm = (WindowManager) coverCtx.getSystemService(Context.WINDOW_SERVICE);
        refreshOrientation(d);
        gridBuilt = false;
        gridDirty = true;
        buildLauncher();
        buildNav();
        buildStatusBar();
        buildPanel();
        buildRecents();
        if (wasAppMode) {
            appMode = true;
            raiseStatus();
            showNavButtons();
        } else {
            showLauncher();
        }
    }

    private void buildLauncher() {
        launcher = new SwipeFrameLayout(coverCtx);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFD9D9D9, 0xFFBFBFBF, 0xFFD9D9D9});
        launcher.setBackground(bg);

        headerView = new LinearLayout(coverCtx);
        LinearLayout header = headerView;
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(34), dp(14), dp(4));
        LinearLayout clockBox = new LinearLayout(coverCtx);
        clockBox.setOrientation(LinearLayout.VERTICAL);
        headerClock = new TextView(coverCtx);
        headerClock.setTextColor(0xFF222222);
        headerClock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        headerClock.setTypeface(Typeface.DEFAULT_BOLD);
        headerClock.setIncludeFontPadding(false);
        clockBox.addView(headerClock);
        headerDate = new TextView(coverCtx);
        headerDate.setTextColor(0xFF444444);
        headerDate.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        headerDate.setIncludeFontPadding(false);
        clockBox.addView(headerDate);
        header.addView(clockBox, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        headerBattery = new TextView(coverCtx);
        headerBattery.setTextColor(Color.WHITE);
        headerBattery.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        headerBattery.setTypeface(Typeface.DEFAULT_BOLD);
        headerBattery.setGravity(Gravity.CENTER);
        headerBattery.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(dp(18));
        pill.setColor(0xFF333333);
        headerBattery.setBackground(pill);
        header.addView(headerBattery);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        hlp.gravity = Gravity.TOP;
        header.setVisibility(View.GONE);
        launcher.addView(header, hlp);

        TextView hint = new TextView(coverCtx);
        hintView = hint;
        hint.setText("\u25CF  \u25CB");
        hint.setTextColor(0xFF222222);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setGravity(Gravity.CENTER);
        if (hintDismissed) hint.setVisibility(View.GONE);
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        hintLp.gravity = Gravity.CENTER;
        hintLp.bottomMargin = dp(28);
        launcher.addView(hint, hintLp);

        homeGrid = new LinearLayout(coverCtx);
        homeGrid.setOrientation(LinearLayout.VERTICAL);
        homeGrid.setPadding(dp(12), dp(8), dp(12), dp(8));
        FrameLayout.LayoutParams hgLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        hgLp.gravity = Gravity.TOP;
        hgLp.topMargin = dp(110);
        homeGrid.setVisibility(View.GONE);
        launcher.addView(homeGrid, hgLp);

        // Dock favorit nang ngisor, kaya launcher utama.
        dock = new LinearLayout(coverCtx);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable dockBg = new GradientDrawable();
        dockBg.setCornerRadius(dp(22));
        dockBg.setColor(0x99FFFFFF);
        
        dock.setBackground(dockBg);
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        dockLp.gravity = Gravity.BOTTOM;
        dockLp.setMargins(dp(14), 0, dp(14), dp(54));
        launcher.addView(dock, dockLp);

        // App drawer: overlay sak layar, didhelikake nganti swipe munggah.
        drawer = new FrameLayout(coverCtx);
        GradientDrawable drawerBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFD9D9D9, 0xFFBFBFBF, 0xFFD9D9D9});
        drawer.setBackground(drawerBg);
        drawer.setVisibility(View.GONE);

        LinearLayout drawerHead = new LinearLayout(coverCtx);
        drawerHead.setOrientation(LinearLayout.HORIZONTAL);
        drawerHead.setGravity(Gravity.CENTER_VERTICAL);
        drawerHead.setPadding(dp(14), dp(30), dp(8), dp(2));
        drawerHead.setBackgroundColor(0xFFB8B8B8);
        drawerTitle = new TextView(coverCtx);
        drawerTitle.setText("Semua Aplikasi");
        drawerTitle.setTextColor(Color.WHITE);
        drawerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        drawerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        drawerTitle.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        drawerHead.addView(drawerTitle);
        FrameLayout.LayoutParams dhLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        dhLp.gravity = Gravity.TOP;
        drawer.addView(drawerHead, dhLp);

        ScrollView sv = new ScrollView(coverCtx);
        launcherScroll = sv;
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(true);
        sv.setScrollbarFadingEnabled(false);
        grid = new LinearLayout(coverCtx);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(6), dp(72), dp(6), dp(64));
        sv.addView(grid, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        drawer.addView(sv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        drawerHead.bringToFront();
        launcher.addView(drawer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void showDrawer() {
        if (drawer == null) return;
        dismissHint();
        populateGrid();
        drawer.setVisibility(View.VISIBLE);
        if (launcherScroll != null) {
            launcherScroll.post(() -> launcherScroll.scrollTo(0, 0));
        }
    }

    private void hideDrawer() {
        if (drawer != null) drawer.setVisibility(View.GONE);
    }

    private void dismissHint() {
        if (hintDismissed) return;
        hintDismissed = true;
        if (hintView != null) hintView.setVisibility(View.GONE);
    }

    private class SwipeDownNavLayout extends LinearLayout {
        private float downY;
        private float downX;

        SwipeDownNavLayout(Context c) {
            super(c);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downY = ev.getY();
                    downX = ev.getX();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (ev.getY() - downY > dp(12)
                            && Math.abs(ev.getY() - downY) > Math.abs(ev.getX() - downX)) {
                        hideNavButtons();
                        return true;
                    }
                    break;
            }
            return super.dispatchTouchEvent(ev);
        }
    }

    private void checkBackToHome() {
        if (!appMode) return;
        String dump = rootOut("dumpsys activity activities");
        String section = dump;
        int ds = dump.indexOf("Display #1");
        if (ds >= 0) {
            int de = dump.indexOf("\nDisplay #", ds + 1);
            section = de > ds ? dump.substring(ds, de) : dump.substring(ds);
        }
        java.util.regex.Matcher tm = Pattern
                .compile("topResumedActivity=ActivityRecord\\{[^}]*u0 (\\S+)")
                .matcher(section);
        String top = tm.find() ? tm.group(1) : "";
        String lastPkg = lastComponent.contains("/")
                ? lastComponent.substring(0, lastComponent.indexOf("/")) : "";
        if (top.isEmpty() || !top.startsWith(lastPkg)) {
            showLauncher();
        }
    }

    private void buildNav() {
        nav = new SwipeDownNavLayout(coverCtx);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER);
        nav.setPadding(dp(6), dp(2), dp(6), dp(6));

        TextView panelBtn = makeButton("☰");
        panelBtn.setContentDescription("Panel cepat");
        panelBtn.setOnClickListener(v -> {
            resetNavTimer();
            hideDrawer();
            showPanel();
        });

        TextView home = makeButton("□");
        home.setContentDescription("Beranda");
        home.setOnClickListener(v -> showLauncher());

        TextView recent = makeButton("||| ");
        recent.setContentDescription("Aplikasi terakhir");
        recent.setOnClickListener(v -> {
            resetNavTimer();
            // Recents bawaan Samsung ora tampil nang display cover,
            // dadi nganggo panel recent dhewe nang overlay.
            showRecents();
        });

        TextView back = makeButton("‹");
        back.setContentDescription("Kembali");
        back.setOnClickListener(v -> {
            resetNavTimer();
            if (!appMode) {
                hideDrawer();
                hidePanel();
                hideRecents();
                return;
            }
            performGlobalAction(GLOBAL_ACTION_BACK);
            handler.postDelayed(this::checkBackToHome, 700);
        });

        nav.addView(recent);
        nav.addView(home);
        nav.addView(back);

        navEdge = new FrameLayout(coverCtx);
        View handle = new View(coverCtx);
        GradientDrawable hbg = new GradientDrawable();
        hbg.setCornerRadius(dp(2));
        hbg.setColor(0x66FFFFFF);
        handle.setBackground(hbg);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(dp(44), dp(3));
        hlp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(3);
        navEdge.addView(handle, hlp);
        navEdge.setOnTouchListener(new View.OnTouchListener() {
            float y0;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        y0 = ev.getY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (y0 - ev.getY() > dp(8)) {
                            moved = true;
                            showNavButtons();
                            return true;
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) showNavButtons();
                        return true;
                }
                return true;
            }
        });
    }

    private void resetNavTimer() {
        handler.removeCallbacks(hideNavRunnable);
        if (appMode && navAdded) handler.postDelayed(hideNavRunnable, 5000);
    }

    private void showNavButtons() {
        if (nav == null || overlaysHiddenForDialog) return;
        hideNavEdge();
        // Copot + pasang maneh ben nav mesthi nang nduwur launcher;
        // yen ora, overlay launcher sing dipasang maneh nutupi nav pill.
        if (navAdded) {
            try { wm.removeView(nav); } catch (Exception ignored) { }
            navAdded = false;
        }
        try {
            wm.addView(nav, navLp);
            navAdded = true;
        } catch (Exception e) {
            Log.e(TAG, "add nav failed", e);
        }
        resetNavTimer();
    }

    private void hideNavButtons() {
        handler.removeCallbacks(hideNavRunnable);
        if (navAdded) {
            try { wm.removeView(nav); } catch (Exception ignored) { }
            navAdded = false;
        }
        if (overlaysHiddenForDialog) return;
        if (navEdge != null && !navEdgeAdded && wm != null) {
            try {
                wm.addView(navEdge, navEdgeLp);
                navEdgeAdded = true;
            } catch (Exception e) {
                Log.e(TAG, "add navEdge failed", e);
            }
        }
    }

    private void hideNavEdge() {
        if (navEdgeAdded) {
            try { wm.removeView(navEdge); } catch (Exception ignored) { }
            navEdgeAdded = false;
        }
    }

    private TextView makeButton(String text) {
        TextView b = new TextView(coverCtx);
        b.setText(text);
        b.setTextColor(0xFF333333);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setSingleLine(true);
        GradientDrawable nbg = new GradientDrawable();
        nbg.setCornerRadius(dp(14));
        nbg.setColor(0x00000000);
        b.setBackground(nbg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void buildStatusBar() {
        statusBar = new LinearLayout(coverCtx);
        statusBar.setOrientation(LinearLayout.HORIZONTAL);
        statusBar.setGravity(Gravity.CENTER_VERTICAL);
        statusBar.setBackgroundColor(0x00000000);
        statusBar.setPadding(dp(8), dp(2), dp(6), dp(2));
        statusBar.setOnTouchListener(new View.OnTouchListener() {
            float y0;
            float x0;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    y0 = ev.getY();
                    x0 = ev.getX();
                    return true;
                }
                if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
                    if (ev.getY() - y0 > -dp(20)) {
                        showPanel(x0 < v.getWidth() / 2f);
                    }
                    return true;
                }
                return true;
            }
        });

        // Notif pill bener-bener tengah: sisi kiwa & tengah ditimbang 1:1.
        tvClock = makeStatusIcon("");
        tvClock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvClock.setTypeface(Typeface.DEFAULT_BOLD);
        statusBar.addView(tvClock);
        View leftSpacer = new View(coverCtx);
        statusBar.addView(leftSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        notifView = new TextView(coverCtx);
        notifView.setText("");
        notifView.setTextColor(Color.WHITE);
        notifView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        notifView.setIncludeFontPadding(false);
        notifView.setPadding(dp(6), dp(2), dp(6), dp(2));
        GradientDrawable nbg = new GradientDrawable();
        nbg.setCornerRadius(dp(10));
        nbg.setColor(0x00000000);
        notifView.setBackground(nbg);
        statusBar.addView(notifView);

        LinearLayout icons = new LinearLayout(coverCtx);
        icons.setOrientation(LinearLayout.HORIZONTAL);
        icons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams iconsLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        iconsLp.gravity = Gravity.CENTER_VERTICAL;
        statusBar.addView(icons, iconsLp);

        tvWifi = makeStatusIcon("\u224B");
        tvData = makeStatusIcon("\u2582\u2584\u2586");
        tvAir = makeStatusIcon("\u2708");
        tvBt = makeStatusIcon("\u16D2");
        ivBt = makeStatusImage("stat_sys_data_bluetooth");
        ivWifi = makeStatusImage("stat_sys_wifi_signal_4");
        ivSignal = makeStatusImage("stat_sys_signal_4");
        icons.addView(ivBt);
        icons.addView(ivWifi);
        icons.addView(ivSignal);
        icons.addView(tvAir);
    }

    private ImageView makeStatusImage(String name) {
        ImageView iv = new ImageView(coverCtx);
        int res = getResources().getIdentifier(name, "drawable", "android");
        if (res != 0) iv.setImageResource(res);
        iv.setColorFilter(0xFF222222);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(16), dp(16)));
        iv.setPadding(dp(2), 0, dp(2), 0);
        return iv;
    }

    private TextView makeStatusIcon(String text) {
        TextView t = new TextView(coverCtx);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        t.setIncludeFontPadding(false);
        t.setPadding(dp(3), 0, dp(3), 0);
        t.setTextColor(0xFF222222);
        return t;
    }

    private void compactClose(TextView b) {
        b.setTextColor(0xFF333333);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        b.setMinHeight(dp(34));
        b.setMinWidth(dp(76));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(28));
        bg.setColor(0xFF8A8A8A);
        b.setBackground(bg);
    }

    private void updateClock() {
        Date now = new Date();
        String hm = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(now);
        if (headerClock != null) headerClock.setText(hm);
        if (tvClock != null) tvClock.setText(hm.replace(":", "."));
        if (headerDate != null) headerDate.setText(
                new SimpleDateFormat("EEEE, d MMM", new Locale("id", "ID")).format(now));
        updatePanelInfo(hm);
    }

    private void updatePanelInfo(String hm) {
        if (panelInfo == null) return;
        String bat = batteryPct < 0 ? "" : "  " + (batteryCharging ? "\u26A1 " : "") + batteryPct + "%";
        panelInfo.setText(hm + bat);
    }

    private void updateBattery() {
        try {
            Intent bi = registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bi == null) return;
            int level = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int status = bi.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
            int pct = scale > 0 ? Math.round(level * 100f / scale) : level;
            batteryPct = pct;
            batteryCharging = charging;
            String txt = (charging ? "\u26A1 " : "") + pct + "%";
            if (headerBattery != null) headerBattery.setText(txt);
            updatePanelInfo(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
        } catch (Exception ignored) { }
    }

    private void refreshStatus() {
        if (statusBusy) return;
        statusBusy = true;
        new Thread(() -> {
            String out = rootOut("echo W=$(settings get global wifi_on);"
                    + "echo A=$(settings get global airplane_mode_on);"
                    + "echo D=$(settings get global mobile_data);"
                    + "echo B=$(settings get global bluetooth_on);"
                    + "echo H=$(ip -o link show swlan0 2>/dev/null"
                    + " | grep -c LOWER_UP);"
                    + "echo N=$(cmd nfc status 2>/dev/null | grep -c 'is enabled');"
                    + "echo Z=$(settings get global zen_mode)");
            boolean w = out.contains("W=1");
            boolean a = out.contains("A=1");
            boolean d = out.contains("D=1");
            boolean b = out.contains("B=1");
            boolean h = out.contains("H=1");
            boolean n = out.contains("N=1");
            String z = fieldValue(out, "Z=");
            boolean zz = z.equals("1") || z.equals("2") || z.equals("3");
            statusBusy = false;
            handler.post(() -> {
                wifiOn = w;
                airOn = a;
                dataOn = d;
                btOn = b;
                hotspotOn = h;
                nfcOn = n;
                dndOn = zz;
                Display dd = dm == null ? null : dm.getDisplay(displayId);
                rotationLocked = dd != null
                        && (dd.getRotation() == android.view.Surface.ROTATION_90
                        || dd.getRotation() == android.view.Surface.ROTATION_270);
                applyStatus();
            });
        }).start();
    }

    private String fieldValue(String out, String key) {
        for (String line : out.split("\n")) {
            if (line.startsWith(key)) return line.substring(key.length()).trim();
        }
        return "";
    }

    private void applyStatus() {
        if (tvWifi != null) {
            if (ivWifi != null) ivWifi.setVisibility(wifiOn ? View.VISIBLE : View.GONE);
            if (ivSignal != null) ivSignal.setVisibility(dataOn && !airOn ? View.VISIBLE : View.GONE);
            tvAir.setVisibility(airOn ? View.VISIBLE : View.GONE);
            if (ivBt != null) ivBt.setVisibility(btOn ? View.VISIBLE : View.GONE);
            notifView.setText(notifCount > 0 ? "\u2022" : "");
        }
        if (btnWifi != null) {
            styleToggle(btnWifi, "WiFi", wifiOn);
            styleToggle(btnData, "Data", dataOn);
            styleToggle(btnAir, "Pesawat", airOn);
            styleToggle(btnBt, "Bluetooth", btOn);
            if (btnTorch != null) styleToggle(btnTorch, "Senter", torchOn);
            if (btnHotspot != null) {
                styleToggle(btnHotspot, "Hotspot", hotspotOn);
            }
            if (btnNfc != null) {
                styleToggle(btnNfc, "NFC", nfcOn);
                styleToggle(btnDnd, "Jangan ganggu", dndOn);
                styleToggle(btnRot, "Putar layar", rotationLocked);
            }
        }
    }

    private void buildPanel() {
        panel = new SwipeUpFrameLayout(coverCtx);
        panel.setBackgroundColor(0xFFB8B8B8);
        panel.setClickable(true);

        LinearLayout box = new LinearLayout(coverCtx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(8), dp(6), dp(8), dp(6));
        panel.addView(box, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout head = new LinearLayout(coverCtx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        panelTitle = new TextView(coverCtx);
        TextView title = panelTitle;
        title.setText("Panel Cepat");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(title);

        panelInfo = new TextView(coverCtx);
        panelInfo.setTextColor(0xFF94A3B8);
        panelInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        panelInfo.setPadding(0, 0, dp(8), 0);
        panelInfo.setSingleLine(true);
        head.addView(panelInfo);

        box.addView(head);

        btnWifi = makeToggle("WiFi", () -> toggle("wifi"));
        btnData = makeToggle("Data", () -> toggle("data"));
        btnAir = makeToggle("Pesawat", () -> toggle("air"));
        btnBt = makeToggle("Bluetooth", () -> toggle("bt"));
        btnHotspot = makeToggle("Hotspot", () -> toggleHotspot());
        TextView btnRefresh = makeToggle("Segarkan", () -> {
            refreshStatus();
            loadNotifications();
        });
        btnTorch = makeToggle("Senter", () -> toggleTorch());
        btnNfc = makeToggle("NFC", () -> toggle("nfc"));
        btnDnd = makeToggle("Jangan ganggu", () -> toggle("dnd"));
        btnRot = makeToggle("Putar layar", () -> toggle("rot"));
        TextView btnLock = makeToggle("Kunci layar", () -> lockScreen());
        styleToggle(btnHotspot, "Hotspot", hotspotOn);
        styleNeutral(btnRefresh);
        styleToggle(btnTorch, "Senter", torchOn);
        styleToggle(btnNfc, "NFC", nfcOn);
        styleToggle(btnDnd, "Jangan ganggu", dndOn);
        styleToggle(btnRot, "Putar layar", rotationLocked);
        styleNeutral(btnLock);

        // Grid 2 kolom, tombol gedhe ben gampang dipencet driji.
        LinearLayout content = new LinearLayout(coverCtx);
        content.setOrientation(LinearLayout.VERTICAL);
        quickSection = new LinearLayout(coverCtx);
        quickSection.setOrientation(LinearLayout.VERTICAL);
        content.addView(quickSection);
        TextView[] toggles = {btnWifi, btnData, btnAir, btnBt,
                btnNfc, btnHotspot, btnTorch, btnDnd, btnRot, btnLock, btnRefresh};
        for (int i = 0; i < toggles.length; i += 2) {
            LinearLayout row = new LinearLayout(coverCtx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(toggles[i]);
            if (i + 1 < toggles.length) row.addView(toggles[i + 1]);
            quickSection.addView(row);
        }

        TextView musicTitle = new TextView(coverCtx);
        musicTitle.setText("Musik");
        musicTitle.setTextColor(0xFF94A3B8);
        musicTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        musicTitle.setPadding(dp(4), dp(8), dp(4), dp(2));
        quickSection.addView(musicTitle);
        LinearLayout musicRow = new LinearLayout(coverCtx);
        musicRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnPrev = makeToggle("\u23EE", () -> runRoot("input keyevent 88", false));
        TextView btnPlay = makeToggle("\u23EF", () -> runRoot("input keyevent 85", false));
        TextView btnNext = makeToggle("\u23ED", () -> runRoot("input keyevent 87", false));
        btnPrev.setContentDescription("Musik sebelumnya");
        btnPlay.setContentDescription("Putar atau jeda musik");
        btnNext.setContentDescription("Musik berikutnya");
        styleNeutral(btnPrev);
        styleNeutral(btnPlay);
        styleNeutral(btnNext);
        musicRow.addView(btnPrev);
        musicRow.addView(btnPlay);
        musicRow.addView(btnNext);
        quickSection.addView(musicRow);

        notifSection = new LinearLayout(coverCtx);
        notifSection.setOrientation(LinearLayout.VERTICAL);
        content.addView(notifSection);
        TextView notifTitle = new TextView(coverCtx);
        notifTitle.setText("Notifikasi");
        notifTitle.setTextColor(0xFF94A3B8);
        notifTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        notifTitle.setPadding(dp(4), dp(8), dp(4), dp(2));
        notifSection.addView(notifTitle);

        notifList = new LinearLayout(coverCtx);
        notifList.setOrientation(LinearLayout.VERTICAL);
        notifSection.addView(notifList);

        ScrollView nsv = new ScrollView(coverCtx);
        nsv.setVerticalScrollBarEnabled(true);
        nsv.setScrollbarFadingEnabled(false);
        nsv.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        nlp.topMargin = dp(4);
        box.addView(nsv, nlp);
    }

    private TextView makeToggle(String label, Runnable action) {
        TextView b = new TextView(coverCtx);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setSingleLine(true);
        b.setPadding(dp(6), dp(8), dp(6), dp(8));
        b.setMinHeight(dp(44));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void styleNeutral(TextView b) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(28));
        bg.setColor(0xFF8A8A8A);
        b.setBackground(bg);
    }

    private void styleToggle(TextView b, String label, boolean on) {
        b.setText(label + (on ? " ON" : " OFF"));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(28));
        bg.setColor(on ? 0xFFFFFFFF : 0xFF8A8A8A);
        b.setTextColor(on ? 0xFF222222 : Color.WHITE);
        b.setBackground(bg);
    }

    private void toggle(String what) {
        boolean cur;
        String cmd;
        switch (what) {
            case "wifi":
                cur = wifiOn;
                cmd = "cmd wifi set-wifi-enabled " + (cur ? "disabled" : "enabled");
                break;
            case "data":
                cur = dataOn;
                cmd = "svc data " + (cur ? "disable" : "enable");
                break;
            case "air":
                cur = airOn;
                cmd = "cmd connectivity airplane-mode " + (cur ? "disable" : "enable");
                break;
            case "nfc":
                cur = nfcOn;
                cmd = "cmd nfc " + (cur ? "disable-nfc" : "enable-nfc");
                break;
            case "dnd":
                cur = dndOn;
                cmd = "cmd notification set_dnd " + (cur ? "off" : "on");
                break;
            case "rot":
                homePortrait = !portrait;
                cur = rotationLocked;
                cmd = "wm user-rotation -d " + displayId
                        + " lock " + (cur ? "0" : "1");
                break;
            default:
                cur = btOn;
                cmd = "cmd bluetooth_manager " + (cur ? "disable" : "enable");
                break;
        }
        runRoot(cmd, false);
        handler.postDelayed(this::refreshStatus, 1200);
    }

    // Hotspot langsung on/off saka panel, tanpa Pengaturan.
    // TetherMain mlaku minangka root liwat app_process lan nelpon
    // TetheringManager nganggo SSID/password sing wis kesimpen.
    private void toggleHotspot() {
        final String action = hotspotOn ? "stop" : "start";
        // Optimistis: label langsung owah, refreshStatus mbenerke
        // miturut kahanan interface swlan0 sing tenan.
        hotspotOn = !hotspotOn;
        applyStatus();
        runRoot("CLASSPATH=$(pm path " + getPackageName()
                + " | cut -d: -f2) app_process /system/bin"
                + " com.qiiin.coverapps.TetherMain " + action, false);
        handler.postDelayed(this::refreshStatus, 2500);
        handler.postDelayed(this::refreshStatus, 6000);
    }

    private void toggleTorch() {
        try {
            android.hardware.camera2.CameraManager cm =
                    (android.hardware.camera2.CameraManager)
                            getSystemService(Context.CAMERA_SERVICE);
            String id = null;
            for (String cid : cm.getCameraIdList()) {
                Boolean flash = cm.getCameraCharacteristics(cid).get(
                        android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = cm.getCameraCharacteristics(cid).get(
                        android.hardware.camera2.CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash)
                        && facing != null && facing == android.hardware.camera2
                                .CameraCharacteristics.LENS_FACING_BACK) {
                    id = cid;
                    break;
                }
            }
            if (id == null && cm.getCameraIdList().length > 0) id = cm.getCameraIdList()[0];
            torchOn = !torchOn;
            cm.setTorchMode(id, torchOn);
            Log.d(TAG, "torch=" + torchOn);
        } catch (Exception e) {
            Log.e(TAG, "torch failed", e);
        }
        handler.postDelayed(this::refreshStatus, 600);
    }

    private void lockScreen() {
        hidePanel();
        hideNavButtons();
        runRoot("input keyevent 26", false);
    }

    private void setPanelMode(boolean notif) {
        panelNotifMode = notif;
        if (panelTitle != null) panelTitle.setText(notif ? "Notifikasi" : "Panel Cepat");
        if (quickSection != null) quickSection.setVisibility(notif ? View.GONE : View.VISIBLE);
        if (notifSection != null) notifSection.setVisibility(notif ? View.VISIBLE : View.GONE);
    }

    private void showPanel() { showPanel(false); }

    private void showPanel(boolean notif) {
        if (panel == null) return;
        setPanelMode(notif);
        dismissHint();
        if (panelAdded) {
            try { wm.removeView(panel); } catch (Exception ignored) { }
            panelAdded = false;
        }
        loadNotifications();
        refreshStatus();
        try {
            wm.addView(panel, panelLp);
            panelAdded = true;
        } catch (Exception e) {
            Log.e(TAG, "add panel failed", e);
        }
    }

    private void hidePanel() {
        if (panelAdded) {
            try { wm.removeView(panel); } catch (Exception ignored) { }
            panelAdded = false;
        }
    }

    private void loadNotifications() {
        if (notifList == null) return;
        notifList.removeAllViews();
        TextView loading = new TextView(coverCtx);
        loading.setText("Memuat notifikasi...");
        loading.setTextColor(0xFF94A3B8);
        loading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        loading.setPadding(dp(2), dp(4), dp(2), dp(4));
        notifList.addView(loading);
        final int gen = ++notifGen;
        new Thread(() -> {
            String dump = rootOut("dumpsys notification --noredact");
            List<String[]> items = parseNotifications(dump);
            handler.post(() -> { if (gen == notifGen) renderNotifications(items); });
        }).start();
    }

    private List<String[]> parseNotifications(String dump) {
        List<String[]> items = new ArrayList<>();
        String[] blocks = dump.split("NotificationRecord\\(");
        Pattern titlePat = Pattern.compile("android\\.title=(?:String|CharSequence) \\((.*)\\)\\s*$");
        Pattern textPat = Pattern.compile("android\\.text=(?:String|CharSequence) \\((.*)\\)\\s*$");
        Pattern pkgPat = Pattern.compile("pkg=([^ ]+)");
        for (int i = 1; i < blocks.length; i++) {
            String block = blocks[i];
            Matcher pm = pkgPat.matcher(block);
            String pkg = pm.find() ? pm.group(1) : "";
            if (pkg.equals(getPackageName())) continue;
            String title = null;
            String text = null;
            for (String line : block.split("\n")) {
                Matcher tm = titlePat.matcher(line.trim());
                if (tm.matches() && title == null) title = tm.group(1);
                Matcher xm = textPat.matcher(line.trim());
                if (xm.matches() && text == null) text = xm.group(1);
            }
            if (title == null && text == null) continue;
            items.add(new String[]{title == null ? pkg : title, text == null ? "" : text});
            if (items.size() >= 15) break;
        }
        return items;
    }

    private void renderNotifications(List<String[]> items) {
        if (notifList == null) return;
        notifList.removeAllViews();
        notifCount = items.size();
        notifView.setText(notifCount > 0 ? "Notif " + notifCount : "Notif");
        if (items.isEmpty()) {
            TextView empty = new TextView(coverCtx);
            empty.setText("Tidak ada notifikasi");
            empty.setTextColor(0xFF94A3B8);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            empty.setPadding(dp(2), dp(4), dp(2), dp(4));
            notifList.addView(empty);
            return;
        }
        for (String[] it : items) {
            LinearLayout line = new LinearLayout(coverCtx);
            line.setOrientation(LinearLayout.VERTICAL);
            line.setPadding(dp(8), dp(7), dp(8), dp(7));
            GradientDrawable lbg = new GradientDrawable();
            lbg.setCornerRadius(dp(8));
            lbg.setColor(0x331E293B);
            line.setBackground(lbg);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            llp.setMargins(0, dp(1), 0, dp(1));
            line.setLayoutParams(llp);

            TextView t = new TextView(coverCtx);
            t.setText(it[0]);
            t.setTextColor(Color.WHITE);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            line.addView(t);
            if (!it[1].isEmpty()) {
                TextView x = new TextView(coverCtx);
                x.setText(it[1]);
                x.setTextColor(0xFFCBD5E1);
                x.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                x.setSingleLine(true);
                x.setEllipsize(TextUtils.TruncateAt.END);
                line.addView(x);
            }
            notifList.addView(line);
        }
    }


    private void buildRecents() {
        recents = new SwipeUpFrameLayout(coverCtx);
        recents.setBackgroundColor(0xFF0D1117);
        recents.setClickable(true);

        LinearLayout box = new LinearLayout(coverCtx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(8), dp(30), dp(8), dp(6));
        recents.addView(box, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout head = new LinearLayout(coverCtx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(coverCtx);
        title.setText("Aplikasi Terakhir");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(title);
        TextView clear = new TextView(coverCtx);
        clear.setText("Hapus semua");
        clear.setContentDescription("Hapus semua aplikasi terakhir");
        clear.setTextColor(Color.WHITE);
        clear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        clear.setGravity(Gravity.CENTER);
        clear.setPadding(dp(10), dp(6), dp(10), dp(6));
        clear.setMinHeight(dp(34));
        GradientDrawable hbg = new GradientDrawable();
        hbg.setCornerRadius(dp(10));
        hbg.setColor(0xFF991B1B);
        clear.setBackground(hbg);
        clear.setOnClickListener(v -> clearRecents());
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(0, 0, dp(6), 0);
        clear.setLayoutParams(hlp);
        head.addView(clear);
        box.addView(head);

        ScrollView rsv = new ScrollView(coverCtx);
        rsv.setVerticalScrollBarEnabled(true);
        rsv.setScrollbarFadingEnabled(false);
        recentsList = new LinearLayout(coverCtx);
        recentsList.setOrientation(LinearLayout.VERTICAL);
        rsv.addView(recentsList, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        rlp.topMargin = dp(4);
        box.addView(rsv, rlp);
    }

    private void showRecents() {
        if (recents == null) return;
        hidePanel();
        if (recentsAdded) {
            try { wm.removeView(recents); } catch (Exception ignored) { }
            recentsAdded = false;
        }
        recentsList.removeAllViews();
        TextView loading = new TextView(coverCtx);
        loading.setText("Memuat aplikasi terakhir...");
        loading.setTextColor(0xFF94A3B8);
        loading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        loading.setPadding(dp(4), dp(10), dp(4), dp(10));
        recentsList.addView(loading);
        try {
            wm.addView(recents, recentsLp);
            recentsAdded = true;
        } catch (Exception e) {
            Log.e(TAG, "add recents failed", e);
            return;
        }
        final int gen = ++recentsGen;
        new Thread(() -> {
            if (appsDirty || entries.isEmpty()) refreshApps();
            String dump = rootOut("appops set --uid " + getPackageName()
                    + " GET_USAGE_STATS allow; dumpsys activity recents");
            List<Entry> items = parseRecents(dump);
            // Fallback UsageStats mung nek dumpsys pancen ora kebaca.
            // Nek parse kosong amarga wis dihapus, aja diisi maneh saka
            // UsageStats (lastTimeUsed keanyari pas force-stop).
            if (items.isEmpty() && (dump == null || !dump.contains("* Recent #"))) {
                items = usageRecents();
            }
            Log.d(TAG, "recents=" + items.size());
            final List<Entry> result = items;
            handler.post(() -> { if (gen == recentsGen) renderRecents(result); });
        }).start();
    }

    private void hideRecents() {
        recentsGen++;
        if (recentsAdded) {
            try { wm.removeView(recents); } catch (Exception ignored) { }
            recentsAdded = false;
        }
    }

    private Entry entryForPackage(String pkg) {
        for (Entry e : entries) {
            if (e.ai.packageName.equals(pkg)) return e;
        }
        return null;
    }

    private boolean isProtectedPkg(String pkg) {
        return pkg.equals(getPackageName())
                || pkg.equals("com.sec.android.app.launcher")
                || pkg.equals("com.android.systemui");
    }

    // Package + lastActiveTime (uptime ms) saben task saka dumpsys activity recents.
    private List<String[]> recentTasks(String dump) {
        List<String[]> tasks = new ArrayList<>();
        if (dump == null) return tasks;
        Pattern head = Pattern.compile(
                "\\* Recent #\\d+: Task\\{[^}]*?(?:A=\\d+:|I=)([a-zA-Z][\\w]*(?:\\.[a-zA-Z][\\w]*)+)");
        Pattern active = Pattern.compile("lastActiveTime=(\\d+)");
        String[] blocks = dump.split("(?=\\* Recent #)");
        for (String block : blocks) {
            Matcher hm = head.matcher(block);
            if (!hm.find()) continue;
            Matcher am = active.matcher(block);
            long lastActive = am.find() ? Long.parseLong(am.group(1)) : 0;
            tasks.add(new String[]{hm.group(1), String.valueOf(lastActive)});
        }
        return tasks;
    }

    private List<Entry> parseRecents(String dump) {
        List<Entry> items = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        // Sakwise reboot uptime reset, filter uptime lawas ora valid maneh
        // (task lawas wis ilang dhewe sakwise reboot).
        long clearedUptime = recentsClearedUptime;
        if (clearedUptime > SystemClock.uptimeMillis()) clearedUptime = 0;
        for (String[] task : recentTasks(dump)) {
            if (items.size() >= 12) break;
            String pkg = task[0];
            long lastActive = Long.parseLong(task[1]);
            if (seen.contains(pkg) || isProtectedPkg(pkg)) continue;
            if (clearedUptime > 0 && lastActive <= clearedUptime) continue;
            Entry e = entryForPackage(pkg);
            if (e == null) continue;
            seen.add(pkg);
            items.add(e);
        }
        return items;
    }

    private List<Entry> usageRecents() {
        List<Entry> items = new ArrayList<>();
        try {
            UsageStatsManager usm = (UsageStatsManager)
                    getSystemService(Context.USAGE_STATS_SERVICE);
            long now = System.currentTimeMillis();
            List<UsageStats> stats = usm.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY, now - 7L * 24 * 3600 * 1000, now);
            if (stats == null) return items;
            Collections.sort(stats, (a, b) ->
                    Long.compare(b.getLastTimeUsed(), a.getLastTimeUsed()));
            List<String> seen = new ArrayList<>();
            for (UsageStats st : stats) {
                String pkg = st.getPackageName();
                if (st.getLastTimeUsed() <= recentsClearedAt || seen.contains(pkg)) continue;
                if (pkg.equals(getPackageName())
                        || pkg.equals("com.sec.android.app.launcher")
                        || pkg.equals("com.android.systemui")) continue;
                Entry e = entryForPackage(pkg);
                if (e == null) continue;
                seen.add(pkg);
                items.add(e);
                if (items.size() >= 12) break;
            }
        } catch (Exception e) {
            Log.e(TAG, "usageRecents failed", e);
        }
        return items;
    }

    private void renderRecents(List<Entry> items) {
        recentsEmpty = items.isEmpty();
        if (recentsList == null) return;
        recentsList.removeAllViews();
        if (items.isEmpty()) {
            TextView empty = new TextView(coverCtx);
            empty.setText("Tidak ada aplikasi terakhir");
            empty.setTextColor(0xFF94A3B8);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            empty.setPadding(dp(4), dp(10), dp(4), dp(10));
            recentsList.addView(empty);
            return;
        }
        // Grid 2 kolom, item gedhe (dhuwur 64dp) ben gampang dipencet.
        for (int i = 0; i < items.size(); i += 2) {
            LinearLayout row = new LinearLayout(coverCtx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = 0; j < 2; j++) {
                int idx = i + j;
                if (idx >= items.size()) {
                    View space = new View(coverCtx);
                    space.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
                    row.addView(space);
                    continue;
                }
                final Entry entry = items.get(idx);
                LinearLayout item = new LinearLayout(coverCtx);
                item.setOrientation(LinearLayout.HORIZONTAL);
                item.setGravity(Gravity.CENTER_VERTICAL);
                item.setPadding(dp(10), dp(8), dp(8), dp(8));
                item.setMinimumHeight(dp(64));
                GradientDrawable rbg = new GradientDrawable();
                rbg.setCornerRadius(dp(12));
                rbg.setColor(0x331E293B);
                item.setBackground(rbg);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                ilp.setMargins(dp(3), dp(3), dp(3), dp(3));
                item.setLayoutParams(ilp);

                ImageView iv = new ImageView(coverCtx);
                iv.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setImageDrawable(entry.icon);
                item.addView(iv);

                TextView tv = new TextView(coverCtx);
                tv.setText(entry.label);
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setPadding(dp(8), 0, 0, 0);
                tv.setLayoutParams(new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                item.addView(tv);

                item.setOnClickListener(v -> {
                    hideRecents();
                    launchApp(entry.ai);
                });
                row.addView(item);
            }
            recentsList.addView(row);
        }
    }

    private void clearRecents() {
        // Android iki ora ana perintah remove task (am task remove = unknown
        // command), dadi: force-stop package recent + simpen wektu hapus
        // permanen ben daftar dumpsys lan UsageStats kesaring. App sing
        // dibukak maneh sakwise wektu hapus tetep muncul maneh.
        recentsClearedAt = System.currentTimeMillis();
        recentsClearedUptime = SystemClock.uptimeMillis();
        getSharedPreferences("coverapps", MODE_PRIVATE).edit()
                .putLong("recentsClearedAt", recentsClearedAt)
                .putLong("recentsClearedUptime", recentsClearedUptime)
                .apply();
        final int gen = ++recentsGen;
        if (recentsList != null) {
            recentsList.removeAllViews();
            TextView t = new TextView(coverCtx);
            t.setText("Menghapus aplikasi terakhir...");
            t.setTextColor(0xFF222222);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            t.setPadding(dp(4), dp(10), dp(4), dp(10));
            recentsList.addView(t);
        }
        new Thread(() -> {
            String dump = rootOut("dumpsys activity recents");
            List<String> pkgs = new ArrayList<>();
            for (String[] task : recentTasks(dump)) {
                String pkg = task[0];
                if (pkgs.contains(pkg) || isProtectedPkg(pkg)) continue;
                if (!pkg.matches("[a-zA-Z][\\w]*(\\.[a-zA-Z][\\w]*)+")) continue;
                pkgs.add(pkg);
            }
            StringBuilder cmd = new StringBuilder();
            for (String pkg : pkgs) {
                cmd.append("am force-stop ").append(pkg).append("; ");
            }
            String out = pkgs.isEmpty() ? "ora ana package" : rootOut(cmd.toString());
            // Anyari wektu hapus sakwise force-stop rampung, ben
            // lastTimeUsed sing keanyari pas app mandheg tetep kesaring.
            recentsClearedAt = System.currentTimeMillis();
            recentsClearedUptime = SystemClock.uptimeMillis();
            getSharedPreferences("coverapps", MODE_PRIVATE).edit()
                    .putLong("recentsClearedAt", recentsClearedAt)
                    .putLong("recentsClearedUptime", recentsClearedUptime)
                    .apply();
            Log.d(TAG, "clearRecents pkgs=" + pkgs.size() + " out=" + out);
            handler.post(() -> {
                if (gen == recentsGen) renderRecents(new ArrayList<Entry>());
            });
        }).start();
    }

    private void refreshApps() {
        if (!appsDirty && !entries.isEmpty()) return;
        entries.clear();
        PackageManager pm = getPackageManager();
        Map<String, Entry> byPkg = new LinkedHashMap<>();
        // Mung app sing tampil nang launcher utama (MAIN/LAUNCHER),
        // kabeh mlebu drawer. App sistem tersembunyi tanpa ikon
        // launcher ora dilebokke.
        addLauncherQuery(pm, byPkg, Intent.CATEGORY_LAUNCHER);
        entries.addAll(byPkg.values());
        final Collator collator = Collator.getInstance();
        Collections.sort(entries, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return collator.compare(a.label, b.label);
            }
        });
        appsDirty = false;
        Log.d(TAG, "apps=" + entries.size());
    }

    private boolean isExcludedPkg(String pkg) {
        return pkg.equals(getPackageName())
                || pkg.equals("android")
                || pkg.equals("com.android.systemui")
                || pkg.equals("com.android.shell")
                || pkg.equals("com.sec.android.app.launcher");
    }

    private void addLauncherQuery(PackageManager pm,
                                  Map<String, Entry> byPkg, String category) {
        Intent intent = new Intent(Intent.ACTION_MAIN, null);
        intent.addCategory(category);
        for (ResolveInfo ri : pm.queryIntentActivities(intent, 0)) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (byPkg.containsKey(pkg) || isExcludedPkg(pkg)) continue;
            Entry e = new Entry();
            e.ai = ri.activityInfo;
            CharSequence cs = ri.loadLabel(pm);
            e.label = cs == null ? pkg : cs.toString();
            try {
                e.icon = ri.loadIcon(pm);
            } catch (Exception ex) {
                e.icon = null;
            }
            byPkg.put(pkg, e);
        }
    }

    private void populateGrid() {
        boolean rebuild = appsDirty || gridDirty || !gridBuilt || entries.isEmpty();
        refreshApps();
        if (drawerTitle != null) {
            drawerTitle.setText("Semua Aplikasi (" + entries.size() + ")");
        }
        if (!rebuild) return;
        populateDock();
        grid.removeAllViews();
        int count = entries.size();
        int iconSize = dp(56);
        for (int i = 0; i < count; i += cols()) {
            LinearLayout row = new LinearLayout(coverCtx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = 0; j < cols(); j++) {
                int idx = i + j;
                if (idx < count) {
                    final Entry e = entries.get(idx);
                    LinearLayout item = new LinearLayout(coverCtx);
                    item.setOrientation(LinearLayout.VERTICAL);
                    item.setGravity(Gravity.CENTER_HORIZONTAL);
                    item.setPadding(dp(4), dp(8), dp(4), dp(8));
                    item.setMinimumHeight(dp(92));
                    GradientDrawable card = new GradientDrawable();
                    card.setCornerRadius(dp(16));
                    card.setColor(0x00000000);

                    item.setBackground(card);
                    LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    itemLp.setMargins(dp(4), dp(4), dp(4), dp(4));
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
                    tv.setMaxWidth(dp(150));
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
        gridBuilt = true;
        gridDirty = false;
    }

    // Dock favorit: Telepon, Pesan, Kamera, Galeri; nek ora ana,
    // diisi app pertama saka daftar.
    private void populateDock() {
        if (dock == null) return;
        dock.removeAllViews();
        String[] favorites = {
                "com.samsung.android.dialer",
                "com.samsung.android.messaging",
                "com.sec.android.app.camera",
                "com.sec.android.gallery3d"};
        List<Entry> dockEntries = new ArrayList<>();
        for (String pkg : favorites) {
            Entry e = entryForPackage(pkg);
            if (e != null) dockEntries.add(e);
        }
        for (Entry e : entries) {
            if (dockEntries.size() >= 4) break;
            if (!dockEntries.contains(e)) dockEntries.add(e);
        }
        for (final Entry e : dockEntries) {
            LinearLayout item = new LinearLayout(coverCtx);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(dp(4), dp(2), dp(4), dp(2));
            item.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            ImageView iv = new ImageView(coverCtx);
            iv.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setImageDrawable(e.icon);
            item.addView(iv);
            TextView tv = new TextView(coverCtx);
            tv.setText(e.label);
            tv.setTextColor(Color.parseColor("#E6EDF3"));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            item.addView(tv);
            item.setOnClickListener(v -> launchApp(e.ai));
            dock.addView(item);
        }
        if (homeGrid != null) {
            homeGrid.removeAllViews();
            java.util.List<Entry> homeEntries = new ArrayList<>();
            for (Entry e : entries) {
                if (!dockEntries.contains(e)) homeEntries.add(e);
                if (homeEntries.size() >= 9) break;
            }
            for (int i = 0; i < homeEntries.size(); i += 3) {
                LinearLayout row = new LinearLayout(coverCtx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int j = 0; j < 3; j++) {
                    int idx = i + j;
                    if (idx < homeEntries.size()) {
                        final Entry e = homeEntries.get(idx);
                        LinearLayout item = new LinearLayout(coverCtx);
                        item.setOrientation(LinearLayout.VERTICAL);
                        item.setGravity(Gravity.CENTER_HORIZONTAL);
                        item.setPadding(dp(2), dp(6), dp(2), dp(6));
                        item.setLayoutParams(new LinearLayout.LayoutParams(
                                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                        ImageView iv = new ImageView(coverCtx);
                        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
                        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        iv.setImageDrawable(e.icon);
                        TextView tv = new TextView(coverCtx);
                        tv.setText(e.label);
                        tv.setTextColor(0xFF222222);
                        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                        tv.setGravity(Gravity.CENTER);
                        tv.setSingleLine(true);
                        tv.setEllipsize(TextUtils.TruncateAt.END);
                        item.addView(iv);
                        item.addView(tv);
                        item.setOnClickListener(v -> launchApp(e.ai));
                        row.addView(item);
                    } else {
                        View sp = new View(coverCtx);
                        sp.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
                        row.addView(sp);
                    }
                }
                homeGrid.addView(row);
            }
        }
    }

    // Sakwise turu, Samsung nggawa SubHome (ireng) menyang ngarep lan
    // task app dadi visible=false, dadi layar mung ireng + status bar.
    // Balekke task app pungkasan menyang ngarep (am start ing task sing
    // isih ana mung nggawa menyang ngarep, ora miwiti maneh activity).
    // Nek task-e wis ora ana, tampilke launcher tinimbang ireng.
    private void restoreAppAfterWake() {
        final String comp = lastComponent;
        if (comp == null) {
            handler.postDelayed(this::showLauncher, 600);
            return;
        }
        new Thread(() -> {
            try { Thread.sleep(700); } catch (InterruptedException ignored) { }
            String dump = rootOut("dumpsys activity activities");
            String section = dump;
            int start = dump.indexOf("Display #1");
            if (start >= 0) {
                int end = dump.indexOf("\nDisplay #", start + 1);
                section = end > start ? dump.substring(start, end)
                        : dump.substring(start);
            }
            String top = "";
            for (String line : section.split("\n")) {
                if (line.contains("topResumedActivity=")) {
                    top = line;
                    break;
                }
            }
            if (!top.contains("SubHomeActivity")) return;
            String pkg = comp.contains("/")
                    ? comp.substring(0, comp.indexOf('/')) : comp;
            if (section.contains(pkg)) {
                String out = rootOut("am start --display " + displayId
                        + " --user 0 -n '" + comp + "'");
                Log.d(TAG, "restore after wake " + comp + " out=" + out);
                handler.post(this::raiseStatus);
            } else {
                handler.post(this::showLauncher);
            }
        }).start();
    }

    private void raiseStatus() {
        if (statusBar == null || overlaysHiddenForDialog) return;
        if (statusAdded) {
            try { wm.removeView(statusBar); } catch (Exception ignored) { }
            statusAdded = false;
        }
        try {
            wm.addView(statusBar, statusLp);
            statusAdded = true;
        } catch (Exception e) {
            Log.e(TAG, "add status failed", e);
        }
    }

    private void showLauncher() {
        if (launcher == null) return;
        boolean wasApp = appMode;
        appMode = false;
        if (wasApp) {
            runRoot("wm fixed-to-user-rotation -d " + displayId
                    + " enabled; wm user-rotation -d " + displayId
                    + " lock 1", false);
        }
        handler.removeCallbacks(hideNavRunnable);
        hidePanel();
        hideRecents();
        populateGrid();
        hideDrawer();
        if (launcherAdded) {
            // Wis nang home: aja copot-pasang window (bikin flicker/relayout).
            if (launcherScroll != null) launcherScroll.scrollTo(0, 0);
            raiseStatus();
            showNavButtons();
            return;
        }
        if (headerView != null) headerView.setVisibility(View.GONE);
        try {
            wm.addView(launcher, launcherLp);
            launcherAdded = true;
        } catch (Exception e) {
            Log.e(TAG, "add launcher failed", e);
        }
        raiseStatus();
        // Nav bar tetep nang home: recent isa dibukak langsung,
        // ora kudu mbukak app liya dhisik.
        showNavButtons();
    }

    private void hideLauncher() {
        hidePanel();
        hideRecents();
        appMode = true;
        if (launcherAdded) {
            try { wm.removeView(launcher); } catch (Exception ignored) { }
            launcherAdded = false;
        }
        showNavButtons();
        raiseStatus();
    }

    private void launchApp(final ActivityInfo ai) {
        hidePanel();
        hideRecents();
        appMode = true;
        pendingPackage = ai.packageName;
        final String component = ai.packageName + "/" + ai.name;
        lastComponent = component;
        homePortrait = portrait;
        // Kunci rotasi dilepas saat app mbukak supaya app bisa pilih orientasi
        // sendiri (landscape/portrait) tanpa letterbox. Jangan dikunci balik
        // ke orientasi launcher di onDisplayChanged -- itu yang bikin
        // Speedtest melingkar. Setelah app stabil & penuh,
        // stabilizeAppOrientation() kunci ke orientasi app; kalau user kembali
        // ke launcher, showLauncher() lagi kunci ke homePortrait.
        orientationRetries = 0;
        runRoot("wm set-ignore-orientation-request -d " + displayId
                + " false; wm fixed-to-user-rotation -d " + displayId
                + " enabled; wm user-rotation -d " + displayId
                + " lock 1; am start --display " + displayId
                + " --user 0 -n '" + component + "'", true);
        handler.postDelayed(() -> { if (pendingPackage != null) { pendingPackage = null; hideLauncher(); } }, 2500);
        handler.postDelayed(() -> stabilizeAppOrientation(ai), ORIENTATION_SETTLE_MS);
    }

    private boolean desiredPortrait(ActivityInfo ai) {
        if (ai.packageName.equals("org.zwanoo.android.speedtest")) return false;
        if (ai.packageName.equals("com.arlosoft.macrodroid")) return true;
        switch (ai.screenOrientation) {
            case android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT:
            case android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT:
            case android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT:
            case android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT:
                return true;
            case android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE:
            case android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE:
            case android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:
            case android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE:
                return false;
            default:
                return false;
        }
    }

    private void stabilizeAppOrientation(ActivityInfo ai) {
        if (!appMode || !lastComponent.equals(ai.packageName + "/" + ai.name)) return;
        Display d = dm.getDisplay(displayId);
        if (d == null) return;

        String dump = rootOut("dumpsys activity activities");
        String section = dump;
        int ds = dump.indexOf("Display #1");
        if (ds >= 0) {
            int de = dump.indexOf("\nDisplay #", ds + 1);
            section = de > ds ? dump.substring(ds, de) : dump.substring(ds);
        }
        java.util.regex.Matcher tm = Pattern
                .compile("topResumedActivity=ActivityRecord\\{[^}]*u0 (\\S+)")
                .matcher(section);
        String topComp = tm.find() ? tm.group(1) : "";
        String lastPkg = lastComponent.substring(0, lastComponent.indexOf('/'));
        String topPkg = topComp.contains("/") ? topComp.substring(0, topComp.indexOf('/')) : topComp;
        if (!topComp.equals(lastComponent) && !topPkg.equals(lastPkg)) {
            if (orientationRetries++ < ORIENTATION_MAX_RETRIES) {
                handler.postDelayed(() -> stabilizeAppOrientation(ai), ORIENTATION_RETRY_MS);
            } else {
                Log.d(TAG, "stabilize " + ai.packageName + " top bukan app, biarkan rotation unlocked");
            }
            return;
        }

        int cfgIdx = section.indexOf("CurrentConfiguration=", tm.start());
        String cfg = cfgIdx >= 0 ? section.substring(cfgIdx) : "";
        Matcher m = Pattern
                .compile("mBounds=Rect\\((-?\\d+), (-?\\d+) - (-?\\d+), (-?\\d+)\\)")
                .matcher(cfg);
        int dw = d.getWidth(), dh = d.getHeight();
        boolean fills = false;
        if (m.find()) {
            int aw = Integer.parseInt(m.group(3)) - Integer.parseInt(m.group(1));
            int ah = Integer.parseInt(m.group(4)) - Integer.parseInt(m.group(2));
            int maxD = Math.max(dw, dh), minD = Math.min(dw, dh);
            fills = aw >= maxD - 8 && ah >= minD - 8;
        }
        Log.d(TAG, "stabilize " + ai.packageName + " free rotation fills=" + fills);
    }

    private String rootOut(String cmd) {
        StringBuilder out = new StringBuilder();
        try {
            Process p = new ProcessBuilder("su", "-c", cmd)
                    .redirectErrorStream(true).start();
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = br.readLine()) != null) {
                out.append(line).append('\n');
            }
            br.close();
            if (!p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
        } catch (Exception e) {
            out.append("exec error: ").append(e);
        }
        return out.toString();
    }

    private void runRoot(final String cmd, final boolean reopenOnFail) {
        new Thread(() -> {
            int rc = -1;
            StringBuilder out = new StringBuilder();
            try {
                Process p = new ProcessBuilder("su", "-c", cmd)
                        .redirectErrorStream(true).start();
                BufferedReader br = new BufferedReader(
                        new InputStreamReader(p.getInputStream()));
                String line;
                while ((line = br.readLine()) != null) {
                    out.append(line).append('\n');
                }
                br.close();
                if (p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) rc = p.exitValue();
                else p.destroyForcibly();
            } catch (Exception e) {
                out.append("exec error: ").append(e);
            }
            Log.d(TAG, "root [" + cmd + "] rc=" + rc + " out=" + out);
            if (reopenOnFail && (rc != 0 || out.toString().contains("Error"))) {
                handler.post(LauncherService.this::showLauncher);
            }
        }).start();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        cleanup();
        return super.onUnbind(intent);
    }

    private void cleanup() {
        handler.removeCallbacksAndMessages(null);
        if (dm != null && displayListener != null) {
            try { dm.unregisterDisplayListener(displayListener); } catch (Exception ignored) { }
        }
        if (pkgReceiver != null) {
            try { unregisterReceiver(pkgReceiver); } catch (Exception ignored) { }
        }
        if (batReceiver != null) {
            try { unregisterReceiver(batReceiver); } catch (Exception ignored) { }
        }
        if (wm != null) {
            if (panelAdded) {
                try { wm.removeView(panel); } catch (Exception ignored) { }
            }
            if (recentsAdded) {
                try { wm.removeView(recents); } catch (Exception ignored) { }
            }
            if (statusAdded) {
                try { wm.removeView(statusBar); } catch (Exception ignored) { }
            }
            if (launcherAdded) {
                try { wm.removeView(launcher); } catch (Exception ignored) { }
            }
            if (navAdded) {
                try { wm.removeView(nav); } catch (Exception ignored) { }
            }
            if (navEdgeAdded) {
                try { wm.removeView(navEdge); } catch (Exception ignored) { }
            }
        }
        launcherAdded = navAdded = navEdgeAdded = false;
        statusAdded = panelAdded = recentsAdded = false;
        launcher = null;
        nav = null;
        navEdge = null;
        statusBar = null;
        panel = null;
        recents = null;
        wm = null;
        coverCtx = null;
        appMode = false;
    }

    @Override
    public void onDestroy() {
        cleanup();
        super.onDestroy();
    }
}
