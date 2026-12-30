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
import android.content.pm.ApplicationInfo;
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
import android.util.Log;
import android.util.TypedValue;
import android.view.Display;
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
    private static final int COLS = 3;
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
    private String lastComponent;
    private LinearLayout headerView;
    private ScrollView launcherScroll;
    private boolean recentsEmpty;
    private FrameLayout drawer;
    private TextView drawerTitle;
    private LinearLayout dock;
    private boolean appsDirty = true;

    private final Runnable hideNavRunnable = new Runnable() {
        @Override
        public void run() {
            hideNavButtons();
        }
    };

    private LinearLayout statusBar;
    private WindowManager.LayoutParams statusLp;
    private boolean statusAdded = false;
    private TextView clockView;
    private TextView headerClock;
    private TextView headerDate;
    private TextView headerBattery;
    private TextView tvBattery;
    private boolean torchOn;
    private TextView notifView;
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
    public void onAccessibilityEvent(AccessibilityEvent event) { }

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
        wm = (WindowManager) coverCtx.getSystemService(Context.WINDOW_SERVICE);
        density = coverCtx.getResources().getDisplayMetrics().density;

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
                int state = d.getState();
                if (state == Display.STATE_ON && lastDisplayState != Display.STATE_ON) {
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
                handler.post(() -> {
                    if (launcherAdded) populateGrid();
                    else refreshApps();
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

        if (lastDisplayState == Display.STATE_ON) {
            runRoot("wm dismiss-keyguard", false);
        }
        updateClock();
        handler.post(tick);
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
                        if (downY < dp(48) && dy > dp(14)) {
                            opened = true;
                            if (drawer != null
                                    && drawer.getVisibility() == View.VISIBLE) {
                                hideDrawer();
                            } else {
                                showPanel();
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
                case MotionEvent.ACTION_MOVE:
                    if (downY < dp(52)
                            && downY - ev.getY() > dp(14)
                            && Math.abs(ev.getY() - downY) > Math.abs(ev.getX() - downX)) {
                        hidePanel();
                        hideRecents();
                        return true;
                    }
                    break;
            }
            return super.dispatchTouchEvent(ev);
        }
    }

    private void buildLauncher() {
        launcher = new SwipeFrameLayout(coverCtx);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0B1220, 0xFF111827, 0xFF1E1B4B});
        launcher.setBackground(bg);

        headerView = new LinearLayout(coverCtx);
        LinearLayout header = headerView;
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(34), dp(14), dp(4));
        LinearLayout clockBox = new LinearLayout(coverCtx);
        clockBox.setOrientation(LinearLayout.VERTICAL);
        headerClock = new TextView(coverCtx);
        headerClock.setTextColor(Color.WHITE);
        headerClock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        headerClock.setTypeface(Typeface.DEFAULT_BOLD);
        headerClock.setIncludeFontPadding(false);
        clockBox.addView(headerClock);
        headerDate = new TextView(coverCtx);
        headerDate.setTextColor(0xFF93C5FD);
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
        pill.setColor(0xFF14532D);
        headerBattery.setBackground(pill);
        header.addView(headerBattery);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        hlp.gravity = Gravity.TOP;
        launcher.addView(header, hlp);

        TextView hint = new TextView(coverCtx);
        hint.setText("Swipe munggah: kabeh app   \u00b7   "
                + "Swipe mudhun: panel cepat");
        hint.setTextColor(0xFF94A3B8);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        hintLp.gravity = Gravity.CENTER;
        hintLp.bottomMargin = dp(28);
        launcher.addView(hint, hintLp);

        // Dock favorit nang ngisor, kaya launcher utama.
        dock = new LinearLayout(coverCtx);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable dockBg = new GradientDrawable();
        dockBg.setCornerRadius(dp(22));
        dockBg.setColor(0xCC1E293B);
        dockBg.setStroke(dp(1), 0x33475569);
        dock.setBackground(dockBg);
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        dockLp.gravity = Gravity.BOTTOM;
        dockLp.setMargins(dp(14), 0, dp(14), dp(8));
        launcher.addView(dock, dockLp);

        // App drawer: overlay sak layar, didhelikake nganti swipe munggah.
        drawer = new FrameLayout(coverCtx);
        GradientDrawable drawerBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0B1220, 0xFF111827, 0xFF1E1B4B});
        drawer.setBackground(drawerBg);
        drawer.setVisibility(View.GONE);

        LinearLayout drawerHead = new LinearLayout(coverCtx);
        drawerHead.setOrientation(LinearLayout.HORIZONTAL);
        drawerHead.setGravity(Gravity.CENTER_VERTICAL);
        drawerHead.setPadding(dp(14), dp(30), dp(8), dp(2));
        drawerTitle = new TextView(coverCtx);
        drawerTitle.setText("Kabeh App");
        drawerTitle.setTextColor(Color.WHITE);
        drawerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        drawerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        drawerTitle.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        drawerHead.addView(drawerTitle);
        TextView drawerClose = new TextView(coverCtx);
        drawerClose.setText("Tutup");
        drawerClose.setTextColor(Color.WHITE);
        drawerClose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        drawerClose.setGravity(Gravity.CENTER);
        drawerClose.setPadding(dp(18), dp(10), dp(18), dp(10));
        drawerClose.setMinHeight(dp(48));
        drawerClose.setMinWidth(dp(110));
        GradientDrawable cbg = new GradientDrawable();
        cbg.setCornerRadius(dp(12));
        cbg.setColor(0xFF334155);
        drawerClose.setBackground(cbg);
        drawerClose.setOnClickListener(v -> hideDrawer());
        drawerHead.addView(drawerClose);
        FrameLayout.LayoutParams dhLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        dhLp.gravity = Gravity.TOP;
        drawer.addView(drawerHead, dhLp);

        ScrollView sv = new ScrollView(coverCtx);
        launcherScroll = sv;
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        grid = new LinearLayout(coverCtx);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(6), dp(86), dp(6), dp(10));
        sv.addView(grid, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        drawer.addView(sv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        launcher.addView(drawer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void showDrawer() {
        if (drawer == null) return;
        populateGrid();
        drawer.setVisibility(View.VISIBLE);
        if (launcherScroll != null) {
            launcherScroll.post(() -> launcherScroll.scrollTo(0, 0));
        }
    }

    private void hideDrawer() {
        if (drawer != null) drawer.setVisibility(View.GONE);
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

    private void buildNav() {
        nav = new SwipeDownNavLayout(coverCtx);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER);
        nav.setBackgroundColor(0x990D1117);
        nav.setPadding(dp(6), dp(2), dp(6), dp(2));

        TextView home = makeButton("\u2302");
        home.setContentDescription("Home");
        home.setOnClickListener(v -> showLauncher());

        TextView recent = makeButton("|||");
        recent.setContentDescription("Recent");
        recent.setOnClickListener(v -> {
            resetNavTimer();
            // Recents bawaan Samsung ora tampil nang display cover,
            // dadi nganggo panel recent dhewe nang overlay.
            showRecents();
        });

        TextView back = makeButton("\u2039");
        back.setContentDescription("Back");
        back.setOnClickListener(v -> {
            resetNavTimer();
            runRoot("input -d " + displayId + " keyevent KEYCODE_BACK", false);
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
        if (!appMode || nav == null) return;
        hideNavEdge();
        if (!navAdded) {
            try {
                wm.addView(nav, navLp);
                navAdded = true;
            } catch (Exception e) {
                Log.e(TAG, "add nav failed", e);
            }
        }
        resetNavTimer();
    }

    private void hideNavButtons() {
        handler.removeCallbacks(hideNavRunnable);
        if (navAdded) {
            try { wm.removeView(nav); } catch (Exception ignored) { }
            navAdded = false;
        }
        if (appMode && navEdge != null && !navEdgeAdded && wm != null) {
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
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, text.startsWith("|") ? 13 : 22);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        GradientDrawable nbg = new GradientDrawable();
        nbg.setCornerRadius(dp(14));
        nbg.setColor(0x55334155);
        b.setBackground(nbg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(84), dp(42));
        lp.setMargins(dp(8), 0, dp(8), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void buildStatusBar() {
        statusBar = new LinearLayout(coverCtx);
        statusBar.setOrientation(LinearLayout.HORIZONTAL);
        statusBar.setGravity(Gravity.CENTER_VERTICAL);
        statusBar.setBackgroundColor(0xCC0D1117);
        statusBar.setPadding(dp(8), dp(2), dp(6), dp(2));
        statusBar.setOnTouchListener(new View.OnTouchListener() {
            float y0;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    y0 = ev.getY();
                    return true;
                }
                if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
                    if (ev.getY() - y0 > -dp(20)) showPanel();
                    return true;
                }
                return true;
            }
        });

        clockView = new TextView(coverCtx);
        clockView.setTextColor(Color.WHITE);
        clockView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        clockView.setIncludeFontPadding(false);
        statusBar.addView(clockView);

        View spacer1 = new View(coverCtx);
        spacer1.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        statusBar.addView(spacer1);

        notifView = new TextView(coverCtx);
        notifView.setText("Notif");
        notifView.setTextColor(Color.WHITE);
        notifView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        notifView.setIncludeFontPadding(false);
        notifView.setPadding(dp(6), dp(2), dp(6), dp(2));
        GradientDrawable nbg = new GradientDrawable();
        nbg.setCornerRadius(dp(10));
        nbg.setColor(0x553B82F6);
        notifView.setBackground(nbg);
        statusBar.addView(notifView);

        View spacer2 = new View(coverCtx);
        spacer2.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        statusBar.addView(spacer2);

        tvBattery = makeStatusIcon("--%");
        tvBattery.setTextColor(0xFF4ADE80);
        statusBar.addView(tvBattery);
        tvWifi = makeStatusIcon("WiFi");
        tvData = makeStatusIcon("Data");
        tvAir = makeStatusIcon("Pswt");
        tvBt = makeStatusIcon("BT");
        statusBar.addView(tvWifi);
        statusBar.addView(tvData);
        statusBar.addView(tvAir);
        statusBar.addView(tvBt);
    }

    private TextView makeStatusIcon(String text) {
        TextView t = new TextView(coverCtx);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        t.setIncludeFontPadding(false);
        t.setPadding(dp(3), 0, dp(3), 0);
        t.setTextColor(0xFF64748B);
        return t;
    }

    private void updateClock() {
        Date now = new Date();
        String hm = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(now);
        if (clockView != null) clockView.setText(hm);
        if (headerClock != null) headerClock.setText(hm);
        if (headerDate != null) headerDate.setText(
                new SimpleDateFormat("EEEE, d MMM", new Locale("id", "ID")).format(now));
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
            String txt = (charging ? "\u26A1 " : "") + pct + "%";
            if (headerBattery != null) headerBattery.setText(txt);
            if (tvBattery != null) tvBattery.setText(txt);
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
                    + " | grep -c LOWER_UP)");
            boolean w = out.contains("W=1");
            boolean a = out.contains("A=1");
            boolean d = out.contains("D=1");
            boolean b = out.contains("B=1");
            boolean h = out.contains("H=1");
            statusBusy = false;
            handler.post(() -> {
                wifiOn = w;
                airOn = a;
                dataOn = d;
                btOn = b;
                hotspotOn = h;
                applyStatus();
            });
        }).start();
    }

    private void applyStatus() {
        if (tvWifi != null) {
            tvWifi.setTextColor(wifiOn ? 0xFF4ADE80 : 0xFF64748B);
            tvData.setTextColor(dataOn ? 0xFF4ADE80 : 0xFF64748B);
            tvAir.setTextColor(airOn ? 0xFFF87171 : 0xFF64748B);
            tvBt.setTextColor(btOn ? 0xFF4ADE80 : 0xFF64748B);
            notifView.setText(notifCount > 0 ? "Notif " + notifCount : "Notif");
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
        }
    }

    private void buildPanel() {
        panel = new SwipeUpFrameLayout(coverCtx);
        panel.setBackgroundColor(0xFF0D1117);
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

        TextView title = new TextView(coverCtx);
        title.setText("Panel Cepat");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(title);

        TextView close = new TextView(coverCtx);
        close.setText("Tutup");
        close.setTextColor(Color.WHITE);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        close.setGravity(Gravity.CENTER);
        close.setPadding(dp(18), dp(10), dp(18), dp(10));
        close.setMinHeight(dp(48));
        close.setMinWidth(dp(110));
        GradientDrawable cbg = new GradientDrawable();
        cbg.setCornerRadius(dp(12));
        cbg.setColor(0xFF334155);
        close.setBackground(cbg);
        close.setOnClickListener(v -> hidePanel());
        head.addView(close);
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
        styleToggle(btnHotspot, "Hotspot", hotspotOn);
        styleNeutral(btnRefresh);
        styleToggle(btnTorch, "Senter", torchOn);

        // Grid 2 kolom, tombol gedhe ben gampang dipencet driji.
        LinearLayout content = new LinearLayout(coverCtx);
        content.setOrientation(LinearLayout.VERTICAL);
        TextView[] toggles = {btnWifi, btnData, btnAir, btnBt, btnHotspot, btnTorch, btnRefresh};
        for (int i = 0; i < toggles.length; i += 2) {
            LinearLayout row = new LinearLayout(coverCtx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(toggles[i]);
            if (i + 1 < toggles.length) row.addView(toggles[i + 1]);
            content.addView(row);
        }

        TextView musicTitle = new TextView(coverCtx);
        musicTitle.setText("Musik");
        musicTitle.setTextColor(0xFF94A3B8);
        musicTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        musicTitle.setPadding(dp(4), dp(8), dp(4), dp(2));
        content.addView(musicTitle);
        LinearLayout musicRow = new LinearLayout(coverCtx);
        musicRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnPrev = makeToggle("\u23EE", () -> runRoot("input keyevent 88", false));
        TextView btnPlay = makeToggle("\u23EF", () -> runRoot("input keyevent 85", false));
        TextView btnNext = makeToggle("\u23ED", () -> runRoot("input keyevent 87", false));
        btnPrev.setContentDescription("Musik sadurunge");
        btnPlay.setContentDescription("Musik play pause");
        btnNext.setContentDescription("Musik sabanjure");
        styleNeutral(btnPrev);
        styleNeutral(btnPlay);
        styleNeutral(btnNext);
        musicRow.addView(btnPrev);
        musicRow.addView(btnPlay);
        musicRow.addView(btnNext);
        content.addView(musicRow);

        TextView notifTitle = new TextView(coverCtx);
        notifTitle.setText("Notifikasi");
        notifTitle.setTextColor(0xFF94A3B8);
        notifTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        notifTitle.setPadding(dp(4), dp(8), dp(4), dp(2));
        content.addView(notifTitle);

        notifList = new LinearLayout(coverCtx);
        notifList.setOrientation(LinearLayout.VERTICAL);
        content.addView(notifList);

        ScrollView nsv = new ScrollView(coverCtx);
        nsv.setVerticalScrollBarEnabled(false);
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
        b.setPadding(dp(6), dp(14), dp(6), dp(14));
        b.setMinHeight(dp(56));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void styleNeutral(TextView b) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(0xFF334155);
        b.setBackground(bg);
    }

    private void styleToggle(TextView b, String label, boolean on) {
        b.setText(label + (on ? " ON" : " OFF"));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(on ? 0xFF2563EB : 0xFF334155);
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

    private void showPanel() {
        if (panel == null) return;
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
        title.setText("Recent Apps");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(title);
        TextView clear = new TextView(coverCtx);
        clear.setText("Hapus kabeh");
        clear.setContentDescription("Hapus kabeh recent");
        clear.setTextColor(Color.WHITE);
        clear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        clear.setGravity(Gravity.CENTER);
        clear.setPadding(dp(14), dp(10), dp(14), dp(10));
        clear.setMinHeight(dp(48));
        clear.setMinWidth(dp(130));
        GradientDrawable hbg = new GradientDrawable();
        hbg.setCornerRadius(dp(12));
        hbg.setColor(0xFF991B1B);
        clear.setBackground(hbg);
        clear.setOnClickListener(v -> clearRecents());
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(0, 0, dp(6), 0);
        clear.setLayoutParams(hlp);
        head.addView(clear);
        TextView close = new TextView(coverCtx);
        close.setText("Tutup");
        close.setTextColor(Color.WHITE);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        close.setGravity(Gravity.CENTER);
        close.setPadding(dp(18), dp(10), dp(18), dp(10));
        close.setMinHeight(dp(48));
        close.setMinWidth(dp(110));
        GradientDrawable cbg = new GradientDrawable();
        cbg.setCornerRadius(dp(12));
        cbg.setColor(0xFF334155);
        close.setBackground(cbg);
        close.setOnClickListener(v -> {
            // Recent kosong: ora ana app sing dibaleni, tampilke launcher
            // tinimbang SubHome ireng.
            if (recentsEmpty) showLauncher();
            else hideRecents();
        });
        head.addView(close);
        box.addView(head);

        ScrollView rsv = new ScrollView(coverCtx);
        rsv.setVerticalScrollBarEnabled(false);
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
        loading.setText("Memuat recent apps...");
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
            if (entries.isEmpty()) refreshApps();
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
            empty.setText("Tidak ada recent apps");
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
            t.setText("Ngapus recent apps...");
            t.setTextColor(0xFF94A3B8);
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
        // 1) App launcher biasa + leanback (TV).
        addLauncherQuery(pm, byPkg, Intent.CATEGORY_LAUNCHER);
        addLauncherQuery(pm, byPkg, Intent.CATEGORY_LEANBACK_LAUNCHER);
        // 2) Kabeh app liyane sing nduwe UI (activity MAIN/DEFAULT),
        //    senajan ora ana ikon launcher. Siji entry saben package,
        //    milih activity sing paling masuk akal. App sistem tanpa
        //    activity MAIN ora mlebu (ora ana UI sing isa dibukak).
        Intent mainDefault = new Intent(Intent.ACTION_MAIN, null);
        mainDefault.addCategory(Intent.CATEGORY_DEFAULT);
        Map<String, ResolveInfo> best = new LinkedHashMap<>();
        Map<String, Integer> bestScore = new LinkedHashMap<>();
        for (ResolveInfo ri : pm.queryIntentActivities(mainDefault, 0)) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (byPkg.containsKey(pkg) || isExcludedPkg(pkg)) continue;
            if (!ri.activityInfo.exported) continue;
            int score = candidateScore(ri.activityInfo);
            Integer cur = bestScore.get(pkg);
            if (cur == null || score > cur) {
                best.put(pkg, ri);
                bestScore.put(pkg, score);
            }
        }
        for (Map.Entry<String, ResolveInfo> e : best.entrySet()) {
            ResolveInfo ri = e.getValue();
            Entry entry = new Entry();
            entry.ai = ri.activityInfo;
            entry.label = appLabel(pm, ri);
            try {
                entry.icon = ri.loadIcon(pm);
            } catch (Exception ex) {
                entry.icon = null;
            }
            byPkg.put(e.getKey(), entry);
        }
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

    private int candidateScore(ActivityInfo ai) {
        String name = ai.name == null ? "" : ai.name;
        int score = 0;
        if (name.contains("MainActivity")) score += 50;
        if (name.endsWith(".Main")) score += 40;
        if (name.toLowerCase(Locale.US).contains("settings")) score += 10;
        if (ai.labelRes != 0) score += 5;
        score -= name.length() / 10;
        return score;
    }

    private String appLabel(PackageManager pm, ResolveInfo ri) {
        try {
            ApplicationInfo appInfo = pm.getApplicationInfo(
                    ri.activityInfo.packageName, 0);
            CharSequence label = pm.getApplicationLabel(appInfo);
            if (label != null && label.length() > 0
                    && !label.toString().equals(ri.activityInfo.packageName)) {
                return label.toString();
            }
        } catch (Exception ignored) { }
        CharSequence cs = ri.loadLabel(pm);
        return cs == null ? ri.activityInfo.packageName : cs.toString();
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
        refreshApps();
        if (drawerTitle != null) {
            drawerTitle.setText("Kabeh App (" + entries.size() + ")");
        }
        populateDock();
        grid.removeAllViews();
        int count = entries.size();
        int iconSize = dp(56);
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
                    item.setPadding(dp(4), dp(8), dp(4), dp(8));
                    item.setMinimumHeight(dp(92));
                    GradientDrawable card = new GradientDrawable();
                    card.setCornerRadius(dp(16));
                    card.setColor(0x2E1E293B);
                    card.setStroke(dp(1), 0x33475569);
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
        if (statusBar == null) return;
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
        appMode = false;
        handler.removeCallbacks(hideNavRunnable);
        hidePanel();
        hideRecents();
        hideNavEdge();
        if (navAdded) {
            try { wm.removeView(nav); } catch (Exception ignored) { }
            navAdded = false;
        }
        if (launcherAdded) {
            try { wm.removeView(launcher); } catch (Exception ignored) { }
            launcherAdded = false;
        }
        populateGrid();
        hideDrawer();
        if (headerView != null) headerView.setVisibility(View.VISIBLE);
        try {
            wm.addView(launcher, launcherLp);
            launcherAdded = true;
        } catch (Exception e) {
            Log.e(TAG, "add launcher failed", e);
        }
        raiseStatus();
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
        hideLauncher();
        final String component = ai.packageName + "/" + ai.name;
        lastComponent = component;
        runRoot("am start --display " + displayId
                + " --user 0 -n '" + component + "'", true);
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
