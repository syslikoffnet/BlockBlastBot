package com.bbbot.autoplayer.service;

import android.app.*;
import android.content.*;
import android.graphics.PixelFormat;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;
import androidx.core.app.NotificationCompat;
import com.bbbot.autoplayer.R;
import com.bbbot.autoplayer.core.BotEngine;
import com.bbbot.autoplayer.util.*;

public class FloatingService extends Service implements BotEngine.Listener {
    private static final String TAG = "FloatService";
    private static final String CHANNEL = "bbbot_ch";
    private static final int NOTIF_ID = 1001;

    private WindowManager wm;
    private View rootView;
    private View collapsed, expanded;
    private TextView tvStatus, tvMoves, tvLog;
    private BotEngine engine;
    private CalibrationData cal;
    private StringBuilder miniLog = new StringBuilder();

    private static FloatingService instance;
    public static FloatingService getInstance() { return instance; }
    public BotEngine getEngine() { return engine; }

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;

        createChannel();
        startForeground(NOTIF_ID, buildNotification());

        RootShell.init();

        cal = new CalibrationData();
        cal.load(this);

        engine = new BotEngine(cal, this);

        setupFloating();
        Log.i(TAG, "FloatingService created");
    }

    private void setupFloating() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        rootView = LayoutInflater.from(this).inflate(R.layout.layout_floating, null);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 0;
        params.y = 300;

        wm.addView(rootView, params);

        collapsed = rootView.findViewById(R.id.viewCollapsed);
        expanded = rootView.findViewById(R.id.viewExpanded);
        tvStatus = rootView.findViewById(R.id.tvFloatStatus);
        tvMoves = rootView.findViewById(R.id.tvFloatMoves);
        tvLog = rootView.findViewById(R.id.tvFloatLog);

        // Toggle expand/collapse
        collapsed.setOnClickListener(v -> {
            collapsed.setVisibility(View.GONE);
            expanded.setVisibility(View.VISIBLE);
        });

        // Play
        rootView.findViewById(R.id.btnFloatPlay).setOnClickListener(v -> {
            if (!engine.isRunning()) {
                engine.start();
            } else if (engine.isPaused()) {
                engine.togglePause();
            }
        });

        // Pause
        rootView.findViewById(R.id.btnFloatPause).setOnClickListener(v -> {
            if (engine.isRunning()) engine.togglePause();
        });

        // Calibrate from game
        rootView.findViewById(R.id.btnFloatCalib).setOnClickListener(v -> {
            doQuickCalibrate();
        });

        // Close
        rootView.findViewById(R.id.btnFloatClose).setOnClickListener(v -> {
            expanded.setVisibility(View.GONE);
            collapsed.setVisibility(View.VISIBLE);
        });

        // Drag
        setupDrag(rootView, params);
    }

    /**
     * Быстрая калибровка — делает скриншот и пытается автоматически
     * найти сетку (по цвету)
     */
    private void doQuickCalibrate() {
        addMiniLog("📸 Калибровка...");
        new Thread(() -> {
            android.graphics.Bitmap bmp = ScreenCapture.capture();
            if (bmp != null) {
                // Обновляем размеры экрана
                cal.screenW = bmp.getWidth();
                cal.screenH = bmp.getHeight();
                cal.save(FloatingService.this);

                new Handler(Looper.getMainLooper()).post(() -> {
                    addMiniLog("✅ Screen: " + cal.screenW + "x" + cal.screenH);
                    addMiniLog("Калибровка: " + cal);
                    engine.updateCalibration(cal);
                });
                bmp.recycle();
            } else {
                new Handler(Looper.getMainLooper()).post(() ->
                    addMiniLog("❌ Скриншот не удался"));
            }
        }).start();
    }

    private void setupDrag(View view, WindowManager.LayoutParams params) {
        view.setOnTouchListener(new View.OnTouchListener() {
            int ix, iy;
            float itx, ity;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        ix = params.x; iy = params.y;
                        itx = e.getRawX(); ity = e.getRawY();
                        moved = false;
                        return false;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - itx, dy = e.getRawY() - ity;
                        if (Math.abs(dx) > 5 || Math.abs(dy) > 5) {
                            moved = true;
                            params.x = ix + (int)dx;
                            params.y = iy + (int)dy;
                            wm.updateViewLayout(rootView, params);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        return moved;
                }
                return false;
            }
        });
    }

    private void addMiniLog(String msg) {
        miniLog.append(msg).append("\n");
        String[] lines = miniLog.toString().split("\n");
        if (lines.length > 8) {
            miniLog.setLength(0);
            for (int i = lines.length - 6; i < lines.length; i++)
                miniLog.append(lines[i]).append("\n");
        }
        if (tvLog != null) tvLog.setText(miniLog.toString());
    }

    // BotEngine.Listener
    @Override
    public void onStatus(String s) {
        if (tvStatus != null) tvStatus.setText(s);
    }

    @Override
    public void onLog(String msg) {
        // Только короткие сообщения в мини-лог
        if (msg.startsWith("[") || msg.startsWith("━")) {
            addMiniLog(msg);
        }
    }

    @Override
    public void onMoveCount(int moves, int lines) {
        if (tvMoves != null)
            tvMoves.setText("Ходов: " + moves + " | Линий: " + lines);
    }

    @Override
    public void onError(String e) {
        addMiniLog("❌ " + e);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "BB Bot", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        return new NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("BB Bot Active")
            .setContentText("Бот работает")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build();
    }

    @Override
    public void onDestroy() {
        if (engine != null && engine.isRunning()) engine.stop();
        if (rootView != null) wm.removeView(rootView);
        RootShell.destroy();
        instance = null;
        super.onDestroy();
    }
}