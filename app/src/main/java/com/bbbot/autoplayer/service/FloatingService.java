package com.bbbot.autoplayer.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import com.bbbot.autoplayer.MainActivity;
import com.bbbot.autoplayer.R;
import com.bbbot.autoplayer.core.BoardGeometry;
import com.bbbot.autoplayer.core.BoardGeometryDetector;
import com.bbbot.autoplayer.core.BotEngine;
import com.bbbot.autoplayer.core.ScreenAnalyzer;
import com.bbbot.autoplayer.util.CalibrationData;
import com.bbbot.autoplayer.util.GameIntegration;
import com.bbbot.autoplayer.util.RootShell;
import com.bbbot.autoplayer.util.ScreenCapture;

/** Small, edge-snapping control surface shown only while Block Blast is open. */
public class FloatingService extends Service implements BotEngine.Listener {
    public static final String ACTION_STOP = "com.bbbot.autoplayer.STOP";
    public static final String ACTION_TOGGLE = "com.bbbot.autoplayer.TOGGLE";

    private static final String TAG = "FloatService";
    private static final String CHANNEL = "bbbot_control";
    private static final int NOTIFICATION_ID = 1001;
    private static final String OVERLAY_PREFS = "bbbot_overlay";
    private static final String KEY_LAST_OVERLAY_ERROR = "last_overlay_error";

    private WindowManager windowManager;
    private WindowManager.LayoutParams overlayParams;
    private View rootView;
    private View collapsed;
    private View expanded;
    private View dragHandle;
    private TextView tvStatus;
    private TextView tvMoves;
    private TextView tvLog;
    private TextView tvConfidence;
    private TextView tvCollapsedStatus;
    private TextView tvCollapsedMoves;
    private ProgressBar confidenceProgress;
    private Button btnPlay;
    private Button btnPause;
    private Button btnScan;
    private Button btnCalibrate;

    private BotEngine engine;
    private CalibrationData calibration;
    private final StringBuilder miniLog = new StringBuilder();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean overlayAttached;

    private static FloatingService instance;

    public static FloatingService getInstance() { return instance; }
    public BotEngine getEngine() { return engine; }

    public boolean isOverlayAttached() {
        return overlayAttached && rootView != null && rootView.isAttachedToWindow();
    }

    public static String getLastOverlayError(Context context) {
        return context.getSharedPreferences(OVERLAY_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LAST_OVERLAY_ERROR, "");
    }

    public static void clearLastOverlayError(Context context) {
        context.getSharedPreferences(OVERLAY_PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY_LAST_OVERLAY_ERROR).apply();
    }

    public void toggleAutomationFromShortcut() {
        main.post(() -> {
            if (engine == null) return;
            if (!engine.isRunning()) startAutomation();
            else engine.togglePause();
        });
    }

    public void emergencyPause() {
        main.post(() -> {
            if (engine != null && engine.isRunning() && !engine.isPaused()) engine.togglePause();
        });
    }

    public void reloadCalibrationFromStorage() {
        main.post(() -> {
            if (engine == null) return;
            if (engine.isRunning() && !engine.isPaused()) engine.togglePause();
            CalibrationData updated = new CalibrationData();
            if (updated.load(this)) {
                calibration = updated;
                engine.updateCalibration(calibration);
                addMiniLog("Калибровка обновлена · автоигра на паузе");
            }
        });
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        overlayAttached = false;
        clearLastOverlayError(this);
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification("Запуск плавающей панели…"));

        if (!GameIntegration.canDrawOverlay(this)) {
            failOverlayStartup("Android не выдал разрешение «Поверх других приложений»", null);
            return;
        }

        calibration = new CalibrationData();
        calibration.load(this);
        engine = new BotEngine(calibration, this);
        try {
            setupFloatingWindow();
        } catch (Exception error) {
            failOverlayStartup("Не удалось добавить плавающее окно: "
                    + describeThrowable(error), error);
            return;
        }
        new Thread(RootShell::init, "OverlayRootInit").start();
        addMiniLog("Classic 8×8 · безопасная проверка включена");
        updateNotification("Плавающая панель отображается");
    }

    private static String describeThrowable(Throwable error) {
        if (error == null) return "неизвестная ошибка";
        Throwable deepest = error;
        while (deepest.getCause() != null && deepest.getCause() != deepest) {
            deepest = deepest.getCause();
        }
        String detail = deepest.getMessage();
        return deepest.getClass().getSimpleName()
                + (detail == null || detail.trim().isEmpty() ? "" : ": " + detail);
    }

    private void failOverlayStartup(String message, Throwable error) {
        overlayAttached = false;
        getSharedPreferences(OVERLAY_PREFS, MODE_PRIVATE).edit()
                .putString(KEY_LAST_OVERLAY_ERROR, message)
                .apply();
        if (error == null) Log.e(TAG, message);
        else Log.e(TAG, message, error);
        updateNotification("Ошибка панели: " + message);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        stopSelf();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            if (engine != null && engine.isRunning()) engine.stop();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_TOGGLE.equals(intent.getAction()) && engine != null) {
            if (!engine.isRunning()) startAutomation();
            else engine.togglePause();
        }
        return START_STICKY;
    }

    private void setupFloatingWindow() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (windowManager == null) throw new IllegalStateException("WindowManager недоступен");
        // A Service context does not reliably carry MaterialComponents theme attributes.
        // Inflate through an explicit themed wrapper or the first MaterialButton fails.
        ContextThemeWrapper themedContext = new ContextThemeWrapper(this, R.style.Theme_BBBot);
        rootView = LayoutInflater.from(themedContext).inflate(R.layout.layout_floating, null);
        if (rootView == null) throw new IllegalStateException("Разметка панели не загружена");
        overlayParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        overlayParams.gravity = Gravity.TOP | Gravity.START;
        overlayParams.setTitle("BB Bot controls");
        SharedPreferences prefs = getSharedPreferences(OVERLAY_PREFS, MODE_PRIVATE);
        overlayParams.x = prefs.getInt("x", dp(10));
        overlayParams.y = prefs.getInt("y", dp(240));
        overlayParams.alpha = 1f;
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int margin = dp(8);
        overlayParams.x = Math.max(margin, Math.min(
                Math.max(margin, metrics.widthPixels - dp(70)), overlayParams.x));
        overlayParams.y = Math.max(margin, Math.min(
                Math.max(margin, metrics.heightPixels - dp(70)), overlayParams.y));
        windowManager.addView(rootView, overlayParams);
        overlayAttached = true;

        collapsed = rootView.findViewById(R.id.viewCollapsed);
        expanded = rootView.findViewById(R.id.viewExpanded);
        dragHandle = rootView.findViewById(R.id.dragHandle);
        tvStatus = rootView.findViewById(R.id.tvFloatStatus);
        tvMoves = rootView.findViewById(R.id.tvFloatMoves);
        tvLog = rootView.findViewById(R.id.tvFloatLog);
        tvConfidence = rootView.findViewById(R.id.tvFloatConfidence);
        tvCollapsedStatus = rootView.findViewById(R.id.tvCollapsedStatus);
        tvCollapsedMoves = rootView.findViewById(R.id.tvCollapsedMoves);
        confidenceProgress = rootView.findViewById(R.id.progressFloatConfidence);
        btnPlay = rootView.findViewById(R.id.btnFloatPlay);
        btnPause = rootView.findViewById(R.id.btnFloatPause);
        btnScan = rootView.findViewById(R.id.btnFloatScan);
        btnCalibrate = rootView.findViewById(R.id.btnFloatCalib);

        setupDrag(collapsed, this::expand);
        setupDrag(dragHandle, null);
        btnPlay.setOnClickListener(view -> startAutomation());
        btnPause.setOnClickListener(view -> {
            if (engine.isRunning() && !engine.isPaused()) engine.togglePause();
            else addMiniLog("Автоигра уже на паузе");
        });
        btnScan.setOnClickListener(view -> runSingleScan());
        btnCalibrate.setOnClickListener(view -> doQuickCalibration());
        rootView.findViewById(R.id.btnFloatClose).setOnClickListener(view -> collapse());
        rootView.findViewById(R.id.btnFloatStop).setOnClickListener(view -> {
            if (engine.isRunning()) engine.stop();
            stopSelf();
        });
        rootView.post(this::clampAndSnap);
        updateControls();
    }

    private void startAutomation() {
        if (!GameIntegration.isGameForeground()) {
            setPanelStatus("Откройте Block Blast · Classic", R.color.status_warn);
            addMiniLog("Старт заблокирован: игра не на переднем плане");
            return;
        }
        if (!calibration.load(this) || !"classic-8x8".equals(calibration.layoutProfile)) {
            setPanelStatus("Нужна калибровка", R.color.status_error);
            addMiniLog("Сначала выполните калибровку");
            return;
        }
        engine.updateCalibration(calibration);
        if (!engine.isRunning()) engine.start();
        else if (engine.isPaused()) engine.togglePause();
        updateControls();
    }

    private void runSingleScan() {
        if (engine.isRunning() && !engine.isPaused()) {
            addMiniLog("Сканирование уже выполняется автоматически");
            return;
        }
        if (!GameIntegration.isGameForeground()) {
            setPanelStatus("Игра не на переднем плане", R.color.status_warn);
            return;
        }
        setActionsEnabled(false);
        setPanelStatus("Сканируем 3 кадра…", R.color.accent);
        onAutomationVisibilityChanged(true);
        new Thread(() -> {
            boolean captured = false;
            try {
                Thread.sleep(90);
                captured = engine.getAnalyzer().captureAndAnalyze();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                boolean result = captured;
                main.post(() -> {
                    onAutomationVisibilityChanged(false);
                    setActionsEnabled(true);
                    updateControls();
                    ScreenAnalyzer analyzer = engine.getAnalyzer();
                    if (!result) {
                        setPanelStatus("Снимок не получен", R.color.status_error);
                        addMiniLog("Проверьте root-доступ");
                    } else {
                        updateConfidence(analyzer.getAnalysisConfidence(), analyzer.isReliable());
                        setPanelStatus(analyzer.isReliable() ? "Кадр подтверждён" : "Ход запрещён",
                                analyzer.isReliable() ? R.color.status_ok : R.color.status_warn);
                        addMiniLog(analyzer.getReliabilityReason());
                    }
                });
            }
        }, "SingleScan").start();
    }

    /** Fast in-game calibration, accepted only when the resulting board and all slots validate. */
    private void doQuickCalibration() {
        if (engine.isRunning() && !engine.isPaused()) {
            addMiniLog("Поставьте автоигру на паузу перед калибровкой");
            return;
        }
        if (!GameIntegration.isGameForeground()) {
            setPanelStatus("Откройте Classic 8×8", R.color.status_warn);
            return;
        }
        setActionsEnabled(false);
        setPanelStatus("Ищем поле 8×8…", R.color.accent);
        onAutomationVisibilityChanged(true);
        new Thread(() -> {
            Bitmap bitmap = null;
            ScreenAnalyzer validator = null;
            try {
                Thread.sleep(100);
                bitmap = ScreenCapture.capture();
                if (bitmap == null) throw new IllegalStateException("Снимок не получен");
                int width = bitmap.getWidth();
                int height = bitmap.getHeight();
                int[] pixels = new int[width * height];
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
                BoardGeometryDetector.Detection detection =
                        BoardGeometryDetector.detect(pixels, width, height);
                if (!detection.isUsable()) throw new IllegalStateException(detection.reason);

                CalibrationData candidate = createCalibrationCandidate(detection.geometry, width, height);
                validator = new ScreenAnalyzer(candidate);
                if (!validator.captureAndAnalyze()) {
                    throw new IllegalStateException("Не удалось получить проверочные кадры");
                }
                int pieces = 0;
                for (int index = 0; index < 3; index++) if (validator.getPiece(index).exists) pieces++;
                if (!validator.isReliable() || pieces != 3) {
                    throw new IllegalStateException("Нужна новая тройка фигур: "
                            + validator.getReliabilityReason());
                }
                candidate.markValidated(validator.getAnalysisConfidence());
                candidate.save(this);
                calibration = candidate;
                engine.updateCalibration(calibration);
                float confidence = validator.getAnalysisConfidence();
                main.post(() -> {
                    updateConfidence(confidence, true);
                    setPanelStatus("Калибровка сохранена", R.color.status_ok);
                    addMiniLog("Поле и 3 фигуры подтверждены");
                });
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (Exception error) {
                main.post(() -> {
                    setPanelStatus("Калибровка отклонена", R.color.status_warn);
                    addMiniLog(error.getMessage());
                });
            } finally {
                if (validator != null) validator.release();
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
                main.post(() -> {
                    onAutomationVisibilityChanged(false);
                    setActionsEnabled(true);
                    updateControls();
                });
            }
        }, "QuickCalibration").start();
    }

    private CalibrationData createCalibrationCandidate(BoardGeometry geometry, int width, int height) {
        CalibrationData candidate = new CalibrationData();
        candidate.screenW = width;
        candidate.screenH = height;
        candidate.setBoardCorners(geometry.topLeftX, geometry.topLeftY,
                geometry.topRightX, geometry.topRightY,
                geometry.bottomLeftX, geometry.bottomLeftY,
                geometry.bottomRightX, geometry.bottomRightY);
        float side = geometry.averageCellSize() * 8f;
        candidate.piece1X = Math.round(geometry.mapX(4f, 4f / 3f));
        candidate.piece2X = Math.round(geometry.mapX(4f, 4f));
        candidate.piece3X = Math.round(geometry.mapX(4f, 20f / 3f));
        candidate.piecesY = Math.min(height - Math.round(side * 0.10f),
                Math.round(geometry.maxY() + side * 0.30f));
        candidate.pieceAreaW = Math.round(side / 3f * 0.94f);
        candidate.pieceAreaH = candidate.pieceAreaW;
        candidate.pieceCellSize = Math.round(geometry.averageCellSize() * 0.48f);
        candidate.dragOffsetX = 0;
        candidate.dragOffsetY = -Math.round(geometry.averageCellHeight() * 3f);
        candidate.dragDurationMs = 650;
        return candidate;
    }

    private void setupDrag(View view, Runnable clickAction) {
        view.setOnTouchListener(new View.OnTouchListener() {
            int initialX;
            int initialY;
            float initialTouchX;
            float initialTouchY;
            boolean moved;

            @Override
            public boolean onTouch(View touched, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = overlayParams.x;
                        initialY = overlayParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - initialTouchX;
                        float dy = event.getRawY() - initialTouchY;
                        if (Math.abs(dx) > dp(5) || Math.abs(dy) > dp(5)) moved = true;
                        if (moved) {
                            overlayParams.x = initialX + Math.round(dx);
                            overlayParams.y = initialY + Math.round(dy);
                            clampPosition(false);
                            safeUpdateLayout();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            clampAndSnap();
                        } else if (clickAction != null) {
                            touched.performClick();
                            clickAction.run();
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        clampAndSnap();
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void expand() {
        collapsed.setVisibility(View.GONE);
        expanded.setVisibility(View.VISIBLE);
        expanded.post(() -> {
            clampPosition(false);
            safeUpdateLayout();
        });
    }

    private void collapse() {
        expanded.setVisibility(View.GONE);
        collapsed.setVisibility(View.VISIBLE);
        collapsed.post(this::clampAndSnap);
    }

    private void clampAndSnap() {
        clampPosition(true);
        safeUpdateLayout();
        getSharedPreferences(OVERLAY_PREFS, MODE_PRIVATE).edit()
                .putInt("x", overlayParams.x)
                .putInt("y", overlayParams.y)
                .apply();
    }

    private void clampPosition(boolean snapToEdge) {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int width = rootView.getWidth() > 0 ? rootView.getWidth() : dp(62);
        int height = rootView.getHeight() > 0 ? rootView.getHeight() : dp(62);
        int margin = dp(8);
        int maxX = Math.max(margin, metrics.widthPixels - width - margin);
        int maxY = Math.max(margin, metrics.heightPixels - height - margin);
        overlayParams.x = Math.max(margin, Math.min(maxX, overlayParams.x));
        overlayParams.y = Math.max(margin, Math.min(maxY, overlayParams.y));
        if (snapToEdge) {
            overlayParams.x = overlayParams.x + width / 2 < metrics.widthPixels / 2 ? margin : maxX;
        }
    }

    private void safeUpdateLayout() {
        if (rootView == null || windowManager == null) return;
        try {
            windowManager.updateViewLayout(rootView, overlayParams);
        } catch (Exception error) {
            Log.w(TAG, "Overlay update failed", error);
        }
    }

    private void setActionsEnabled(boolean enabled) {
        btnPlay.setEnabled(enabled);
        btnPause.setEnabled(enabled);
        btnScan.setEnabled(enabled);
        btnCalibrate.setEnabled(enabled);
    }

    private void addMiniLog(String message) {
        if (message == null || message.trim().isEmpty()) return;
        miniLog.append(message.trim()).append('\n');
        String[] lines = miniLog.toString().split("\n");
        if (lines.length > 10) {
            miniLog.setLength(0);
            for (int index = lines.length - 6; index < lines.length; index++) {
                miniLog.append(lines[index]).append('\n');
            }
        }
        if (tvLog != null) tvLog.setText(miniLog.toString());
    }

    private void setPanelStatus(String status, int colorResource) {
        if (tvStatus != null) {
            tvStatus.setText(status);
            tvStatus.setTextColor(getResources().getColor(colorResource, getTheme()));
        }
        if (tvCollapsedStatus != null) {
            tvCollapsedStatus.setTextColor(getResources().getColor(colorResource, getTheme()));
        }
        updateNotification(status);
    }

    private void updateConfidence(float confidence, boolean reliable) {
        int percent = Math.max(0, Math.min(100, Math.round(confidence * 100f)));
        confidenceProgress.setProgress(percent);
        tvConfidence.setText(percent + "%");
        int color = getResources().getColor(reliable ? R.color.status_ok : R.color.status_warn, getTheme());
        tvConfidence.setTextColor(color);
        confidenceProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(color));
    }

    private void updateControls() {
        if (engine == null) return;
        if (!engine.isRunning()) {
            btnPlay.setText("Старт");
            btnPlay.setEnabled(true);
            btnPause.setEnabled(false);
        } else if (engine.isPaused()) {
            btnPlay.setText("Продолжить");
            btnPlay.setEnabled(true);
            btnPause.setEnabled(false);
        } else {
            btnPlay.setText("Работает");
            btnPlay.setEnabled(false);
            btnPause.setEnabled(true);
        }
    }

    @Override
    public void onStatus(String status) {
        String normalized = status.toLowerCase();
        int color = normalized.contains("останов") || normalized.contains("ошиб")
                ? R.color.status_error
                : (normalized.contains("пауза") || normalized.contains("откройте")
                ? R.color.status_warn : R.color.status_ok);
        setPanelStatus(status, color);
        updateControls();
    }

    @Override
    public void onLog(String message) {
        if (message.startsWith("[") || message.startsWith("━")) addMiniLog(message);
        ScreenAnalyzer analyzer = engine.getAnalyzer();
        if (analyzer.getAnalysisConfidence() > 0) {
            updateConfidence(analyzer.getAnalysisConfidence(), analyzer.isReliable());
        }
    }

    @Override
    public void onMoveCount(int moves, int lines) {
        tvMoves.setText(moves + " ходов · " + lines + " линий");
        tvCollapsedMoves.setText(String.valueOf(moves));
    }

    @Override
    public void onError(String error) {
        setPanelStatus("Защитная остановка", R.color.status_error);
        addMiniLog(error);
        updateControls();
    }

    @Override
    public void onCalibrationAdjusted(CalibrationData adjusted) {
        adjusted.save(this);
        addMiniLog("Поправка жеста обучена и сохранена");
    }

    @Override
    public void onAutomationVisibilityChanged(boolean hidden) {
        if (rootView == null || overlayParams == null || windowManager == null) return;
        if (hidden) {
            overlayParams.alpha = 0f;
            overlayParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            overlayParams.alpha = 1f;
            overlayParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        safeUpdateLayout();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL,
                    "Управление BB Bot", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Состояние безопасной автоигры");
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String state) {
        PendingIntent open = PendingIntent.getActivity(this, 1,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                pendingFlags());
        PendingIntent toggle = PendingIntent.getService(this, 2,
                new Intent(this, FloatingService.class).setAction(ACTION_TOGGLE), pendingFlags());
        PendingIntent stop = PendingIntent.getService(this, 3,
                new Intent(this, FloatingService.class).setAction(ACTION_STOP), pendingFlags());
        return new NotificationCompat.Builder(this, CHANNEL)
                .setContentTitle("BB Bot · Classic 8×8")
                .setContentText(state)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(android.R.drawable.ic_media_play, "Старт / пауза", toggle)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Остановить", stop)
                .build();
    }

    private int pendingFlags() {
        return PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    }

    private void updateNotification(String state) {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification(state));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroy() {
        overlayAttached = false;
        if (engine != null && engine.isRunning()) engine.stop();
        if (rootView != null && windowManager != null) {
            try {
                windowManager.removeView(rootView);
            } catch (Exception ignored) {}
        }
        RootShell.destroy();
        instance = null;
        super.onDestroy();
    }
}
