package com.studytracker.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Floating timer overlay.
 * [ 12:34 ] [pause/play] [stop] [-]
 * - Tap the time: opens the app.
 * - Pause/play and stop work from the overlay; the app picks up the change when you open it.
 * - "-" collapses it into a small circle; tap the circle to expand.
 * - Drag the time area to move it.
 */
public class FloatingTimerService extends Service {
    static final String ACTION_SHOW = "show";
    private static final String CHANNEL = "floating_timer";
    private static final int NOTIF_ID = 1001;

    static volatile FloatingTimerService instance;

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private LinearLayout root;
    private TextView timeView, pauseBtn, stopBtn, minBtn;

    private long baseMs, syncedAt, syncEpoch;
    private boolean running, collapsed, appInForeground = true, attached;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refresh();
            h.postDelayed(this, 500);
        }
    };

    // ---------- static helpers used by the plugin ----------
    static void setForeground(final boolean fg) {
        final FloatingTimerService s = instance;
        if (s != null) s.h.post(new Runnable() { public void run() { s.onAppForeground(fg); } });
    }

    static void requestStop() {
        final FloatingTimerService s = instance;
        if (s != null) s.h.post(new Runnable() { public void run() { s.shutdown(); } });
    }

    // ---------- lifecycle ----------
    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        createChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, n);
        }
        if (intent != null) {
            baseMs = intent.getLongExtra("elapsedMs", 0L);
            running = intent.getBooleanExtra("running", false);
            syncedAt = SystemClock.elapsedRealtime();
            syncEpoch = System.currentTimeMillis();
        }
        h.removeCallbacks(ticker);
        h.post(ticker);
        updateVisibility();
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onDestroy() {
        h.removeCallbacks(ticker);
        detach();
        instance = null;
        super.onDestroy();
    }

    private void shutdown() {
        h.removeCallbacks(ticker);
        detach();
        stopForeground(true);
        stopSelf();
    }

    private void onAppForeground(boolean fg) {
        appInForeground = fg;
        updateVisibility();
    }

    // ---------- actions from the overlay ----------
    private void togglePause() {
        long now = currentMs();
        baseMs = now;
        syncedAt = SystemClock.elapsedRealtime();
        syncEpoch = System.currentTimeMillis();
        running = !running;
        savePending(false);
        refresh();
    }

    private void stopFromOverlay() {
        baseMs = currentMs();
        running = false;
        syncEpoch = System.currentTimeMillis();
        savePending(true);
        shutdown();
    }

    // Remember what happened in the overlay so the app can pick it up when it opens.
    private void savePending(boolean stopped) {
        getSharedPreferences("ft", MODE_PRIVATE).edit()
                .putBoolean("changed", true)
                .putBoolean("stopped", stopped)
                .putLong("baseMs", baseMs)
                .putBoolean("running", running)
                .putLong("syncEpoch", syncEpoch)
                .apply();
    }

    private void openApp() {
        Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            try { startActivity(i); } catch (Exception ignored) {}
        }
    }

    // ---------- overlay ----------
    private void updateVisibility() {
        boolean want = !appInForeground;
        if (want && !attached) attach();
        else if (!want && attached) detach();
    }

    private void attach() {
        if (root == null) buildView();
        if (lp == null) {
            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = dp(16);
            lp.y = dp(120);
        }
        try {
            wm.addView(root, lp);
            attached = true;
            refresh();
        } catch (Exception e) {
            attached = false; // overlay permission missing or revoked
        }
    }

    private void detach() {
        if (attached && root != null) {
            try { wm.removeView(root); } catch (Exception ignored) {}
        }
        attached = false;
    }

    private TextView makeButton(String text, View.OnClickListener l) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(15);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x33FFFFFF);
        tv.setBackground(bg);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(36), dp(36));
        p.leftMargin = dp(8);
        tv.setLayoutParams(p);
        tv.setOnClickListener(l);
        return tv;
    }

    private void buildView() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE60F1220);
        bg.setCornerRadius(dp(26));
        bg.setStroke(dp(1), 0x6622D3EE);
        root.setBackground(bg);

        timeView = new TextView(this);
        timeView.setTextColor(Color.WHITE);
        timeView.setTextSize(17);
        timeView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);

        pauseBtn = makeButton("\u23F8", new View.OnClickListener() {
            @Override public void onClick(View v) { togglePause(); }
        });
        stopBtn = makeButton("\u25A0", new View.OnClickListener() {
            @Override public void onClick(View v) { stopFromOverlay(); }
        });
        minBtn = makeButton("\u2013", new View.OnClickListener() {
            @Override public void onClick(View v) { collapsed = true; refresh(); }
        });

        root.addView(timeView);
        root.addView(pauseBtn);
        root.addView(stopBtn);
        root.addView(minBtn);

        root.setOnTouchListener(new View.OnTouchListener() {
            int sx, sy; float tx, ty; boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: {
                        sx = lp.x; sy = lp.y; tx = e.getRawX(); ty = e.getRawY(); moved = false;
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - tx, dy = e.getRawY() - ty;
                        if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moved = true;
                        if (moved) {
                            lp.x = sx + (int) dx;
                            lp.y = sy + (int) dy;
                            try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP: {
                        if (!moved) {
                            if (collapsed) { collapsed = false; refresh(); }
                            else openApp();
                        }
                        return true;
                    }
                }
                return false;
            }
        });
    }

    private void refresh() {
        if (!attached || timeView == null) return;
        if (collapsed) {
            timeView.setText("\u23F1");
            pauseBtn.setVisibility(View.GONE);
            stopBtn.setVisibility(View.GONE);
            minBtn.setVisibility(View.GONE);
            root.setPadding(dp(14), dp(10), dp(14), dp(10));
        } else {
            timeView.setText(format(currentMs()));
            timeView.setAlpha(running ? 1f : 0.6f);
            pauseBtn.setText(running ? "\u23F8" : "\u25B6");
            pauseBtn.setVisibility(View.VISIBLE);
            stopBtn.setVisibility(View.VISIBLE);
            minBtn.setVisibility(View.VISIBLE);
            root.setPadding(dp(16), dp(8), dp(10), dp(8));
        }
    }

    private long currentMs() {
        return baseMs + (running ? SystemClock.elapsedRealtime() - syncedAt : 0L);
    }

    private static String format(long ms) {
        long s = Math.max(0, ms / 1000);
        long hh = s / 3600, mm = (s % 3600) / 60, ss = s % 60;
        return hh > 0 ? String.format("%d:%02d:%02d", hh, mm, ss)
                      : String.format("%02d:%02d", mm, ss);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ---------- notification ----------
    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL, "Floating timer", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return b.setSmallIcon(getApplicationInfo().icon)
                .setContentTitle("Study timer is running")
                .setContentText("Tap to open")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
