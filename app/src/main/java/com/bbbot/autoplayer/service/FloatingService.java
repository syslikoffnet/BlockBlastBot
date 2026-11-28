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
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import com.google.android.material.button.MaterialButton;

import com.bbbot.autoplayer.MainActivity;
import com.bbbot.autoplayer.R;
import com.bbbot.autoplayer.core.BoardGeometry;
import com.bbbot.autoplayer.core.BoardGeometryDetector;
import com.bbbot.autoplayer.core.BotEngine;
import com.bbbot.autoplayer.core.ScreenAnalyzer;
import com.bbbot.autoplayer.util.CalibrationData;
import com.bbbot.autoplayer.util.GameIntegration;
import com.bbbot.autoplayer.util.OverlayPlacementPlanner;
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
    private static final String KEY_PANEL_SIZE_LEVEL = "panel_size_level";
    private static final String KEY_QUICK_DOCK_ENABLED = "quick_dock_enabled";
    private static final int OVERLAY_MARGIN_DP = 8;
    private static final int GAME_REGION_CLEARANCE_DP = 12;
    private static final int[] PANEL_WIDTH_DP = {210, 240, 286, 326};
    private static final int[] BUBBLE_SIZE_DP = {48, 54, 62, 70};
    // Touch targets stay ≥40dp at every panel size (accessibility guideline
    // is 48dp; the compact levels trade a little size for screen coverage).
    private static final int[] QUICK_BUTTON_SIZE_DP = {40, 44, 46, 50};
    private static final int[] QUICK_HANDLE_WIDTH_DP = {24, 26, 28, 30};
    private static final String[] PANEL_SIZE_LABELS = {
            "Мини · 70%", "Компакт · 85%", "Обычный · 100%", "Крупный · 115%"
    };

    private WindowManager windowManager;
    private WindowManager.LayoutParams overlayParams;
    private View rootView;
    private View collapsed;
    private View quickDock;
    private View quickDragHandle;
    private View expanded;
    private View dragHandle;
    private View statusCard;
    private View subtitle;
    private TextView tvStatus;
    private TextView tvMoves;
    private TextView tvLog;
    private TextView tvConfidence;
    private TextView tvCollapsedStatus;
    private TextView tvCollapsedMoves;
    private TextView tvPanelSize;
    private ProgressBar confidenceProgress;
    private Button btnPlay;
    private Button btnPause;
    private Button btnScan;
    private Button btnCalibrate;
    private Button btnPanelSmaller;
    private Button btnPanelLarger;
    private Button btnQuickDockToggle;
    private MaterialButton btnQuickPlay;
    private MaterialButton btnQuickStop;
    private MaterialButton btnQuickScan;
    private MaterialButton btnQuickCalibrate;
    private MaterialButton btnQuickMenu;
    private Vibrator vibrator;

    private BotEngine engine;
    private CalibrationData calibration;
    private boolean calibrationLoaded;
    private int panelSizeLevel;
    private boolean quickDockEnabled;
    private boolean foregroundCheckInProgress;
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
        main.post(this::toggleAutomation);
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
            calibrationLoaded = updated.load(this);
            if (calibrationLoaded) {
                calibration = updated;
                engine.updateCalibration(calibration);
                dockCompactAwayFromGame(false);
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
        vibrator = resolveVibrator();
        clearLastOverlayError(this);
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification("Запуск плавающей панели…"));

        if (!GameIntegration.canDrawOverlay(this)) {
            failOverlayStartup("Android не выдал разрешение «Поверх других приложений»", null);
            return;
        }

        calibration = new CalibrationData();
        calibrationLoaded = calibration.load(this);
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
            toggleAutomation();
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
        panelSizeLevel = Math.max(0, Math.min(PANEL_WIDTH_DP.length - 1,
                prefs.getInt(KEY_PANEL_SIZE_LEVEL, 0)));
        quickDockEnabled = prefs.getBoolean(KEY_QUICK_DOCK_ENABLED, true);
        overlayParams.x = prefs.getInt("x", dp(10));
        overlayParams.y = prefs.getInt("y", dp(240));
        overlayParams.alpha = 1f;
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int margin = dp(OVERLAY_MARGIN_DP);
        int initialSize = dp(BUBBLE_SIZE_DP[panelSizeLevel]);
        overlayParams.x = Math.max(margin, Math.min(
                Math.max(margin, metrics.widthPixels - initialSize - margin), overlayParams.x));
        overlayParams.y = Math.max(margin, Math.min(
                Math.max(margin, metrics.heightPixels - initialSize - margin), overlayParams.y));
        windowManager.addView(rootView, overlayParams);
        overlayAttached = true;

        collapsed = rootView.findViewById(R.id.viewCollapsed);
        quickDock = rootView.findViewById(R.id.viewQuickDock);
        quickDragHandle = rootView.findViewById(R.id.quickDragHandle);
        expanded = rootView.findViewById(R.id.viewExpanded);
        dragHandle = rootView.findViewById(R.id.dragHandle);
        statusCard = rootView.findViewById(R.id.viewFloatStatusCard);
        subtitle = rootView.findViewById(R.id.tvFloatSubtitle);
        tvStatus = rootView.findViewById(R.id.tvFloatStatus);
        tvMoves = rootView.findViewById(R.id.tvFloatMoves);
        tvLog = rootView.findViewById(R.id.tvFloatLog);
        tvConfidence = rootView.findViewById(R.id.tvFloatConfidence);
        tvCollapsedStatus = rootView.findViewById(R.id.tvCollapsedStatus);
        tvCollapsedMoves = rootView.findViewById(R.id.tvCollapsedMoves);
        tvPanelSize = rootView.findViewById(R.id.tvFloatSize);
        confidenceProgress = rootView.findViewById(R.id.progressFloatConfidence);
        btnPlay = rootView.findViewById(R.id.btnFloatPlay);
        btnPause = rootView.findViewById(R.id.btnFloatPause);
        btnScan = rootView.findViewById(R.id.btnFloatScan);
        btnCalibrate = rootView.findViewById(R.id.btnFloatCalib);
        btnPanelSmaller = rootView.findViewById(R.id.btnFloatSmaller);
        btnPanelLarger = rootView.findViewById(R.id.btnFloatLarger);
        btnQuickDockToggle = rootView.findViewById(R.id.btnQuickDockToggle);
        btnQuickPlay = rootView.findViewById(R.id.btnQuickPlay);
        btnQuickStop = rootView.findViewById(R.id.btnQuickStop);
        btnQuickScan = rootView.findViewById(R.id.btnQuickScan);
        btnQuickCalibrate = rootView.findViewById(R.id.btnQuickCalib);
        btnQuickMenu = rootView.findViewById(R.id.btnQuickMenu);

        setupDrag(collapsed, this::expand);
        setupDrag(quickDragHandle, null);
        setupDrag(dragHandle, null);
        btnPlay.setOnClickListener(view -> {
            hapticTick();
            startAutomation();
        });
        btnPause.setOnClickListener(view -> {
            hapticTick();
            if (engine.isRunning() && !engine.isPaused()) engine.togglePause();
            else addMiniLog("Автоигра уже на паузе");
        });
        btnScan.setOnClickListener(view -> runSingleScan());
        btnCalibrate.setOnClickListener(view -> doQuickCalibration());
        btnPanelSmaller.setOnClickListener(view -> changePanelSize(-1));
        btnPanelLarger.setOnClickListener(view -> changePanelSize(1));
        btnQuickDockToggle.setOnClickListener(view -> toggleQuickDock());
        btnQuickPlay.setOnClickListener(view -> toggleAutomation());
        btnQuickStop.setOnClickListener(view -> stopAutomationOnly());
        btnQuickScan.setOnClickListener(view -> runSingleScan());
        btnQuickCalibrate.setOnClickListener(view -> doQuickCalibration());
        btnQuickMenu.setOnClickListener(view -> expand());
        rootView.findViewById(R.id.btnFloatClose).setOnClickListener(view -> collapse());
        rootView.findViewById(R.id.btnFloatStop).setOnClickListener(view -> {
            hapticTick();
            if (engine.isRunning()) engine.stop();
            stopSelf();
        });
        applyPanelSize();
        rootView.post(() -> collapseToSafeController(false));
        updateControls();
    }

    private void toggleAutomation() {
        hapticTick();
        if (engine == null) return;
        if (!engine.isRunning() || engine.isPaused()) {
            startAutomation();
        } else {
            engine.togglePause();
        }
    }

    private void startAutomation() {
        verifyGameForegroundAsync(this::startAutomationAfterForegroundConfirmed);
    }

    private void verifyGameForegroundAsync(Runnable confirmedAction) {
        if (foregroundCheckInProgress) {
            showCompactToast("Проверка активного окна уже выполняется");
            return;
        }
        foregroundCheckInProgress = true;
        setActionsEnabled(false);
        setPanelStatus("Проверяем активное окно…", R.color.accent);
        new Thread(() -> {
            boolean gameForeground = GameIntegration.isGameForeground();
            main.post(() -> {
                foregroundCheckInProgress = false;
                if (!overlayAttached || engine == null) return;
                setActionsEnabled(true);
                updateControls();
                if (!gameForeground) {
                    reportForegroundFailure();
                    return;
                }
                confirmedAction.run();
            });
        }, "ForegroundCheck").start();
    }

    private void startAutomationAfterForegroundConfirmed() {
        calibrationLoaded = calibration.load(this);
        if (!calibrationLoaded || !"classic-8x8".equals(calibration.layoutProfile)) {
            setPanelStatus("Нужна калибровка", R.color.status_error);
            addMiniLog("Сначала выполните калибровку");
            showCompactToast("Сначала выполните калибровку");
            return;
        }

        // The adjustable menu must never remain over the board while playing.
        // Collapse to either the quick-action dock or the tiny fallback bubble;
        // critical captures/drags hide the selected controller completely.
        collapseToSafeController(true);
        engine.updateCalibration(calibration);
        if (!engine.isRunning()) engine.start();
        else if (engine.isPaused()) engine.togglePause();
        updateControls();
    }

    private void runSingleScan() {
        hapticTick();
        if (engine.isRunning() && !engine.isPaused()) {
            addMiniLog("Сканирование уже выполняется автоматически");
            showCompactToast("Автосканирование уже работает");
            return;
        }
        verifyGameForegroundAsync(this::runSingleScanAfterForegroundConfirmed);
    }

    private void runSingleScanAfterForegroundConfirmed() {
        if (engine.isRunning() && !engine.isPaused()) return;
        setActionsEnabled(false);
        setPanelStatus("Сканируем 3 кадра…", R.color.accent);
        if (!onAutomationVisibilityChanged(true)) {
            setActionsEnabled(true);
            setPanelStatus("Не удалось скрыть панель", R.color.status_error);
            addMiniLog("Сканирование отменено: overlay остался на экране");
            return;
        }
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
        hapticTick();
        if (engine.isRunning() && !engine.isPaused()) {
            addMiniLog("Поставьте автоигру на паузу перед калибровкой");
            showCompactToast("Сначала поставьте автоигру на паузу");
            return;
        }
        verifyGameForegroundAsync(this::doQuickCalibrationAfterForegroundConfirmed);
    }

    private void doQuickCalibrationAfterForegroundConfirmed() {
        if (engine.isRunning() && !engine.isPaused()) return;
        setActionsEnabled(false);
        setPanelStatus("Ищем поле 8×8…", R.color.accent);
        if (!onAutomationVisibilityChanged(true)) {
            setActionsEnabled(true);
            setPanelStatus("Не удалось скрыть панель", R.color.status_error);
            addMiniLog("Калибровка отменена: overlay остался на экране");
            return;
        }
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
                calibrationLoaded = true;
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
                            finishOverlayDrag();
                        } else if (clickAction != null) {
                            touched.performClick();
                            clickAction.run();
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        finishOverlayDrag();
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void expand() {
        hapticTick();
        // Opening any full menu while a move loop is active is an atomic
        // pause-and-open operation, including the detached quick-menu button.
        if (engine != null && engine.isRunning() && !engine.isPaused()) {
            engine.togglePause();
            addMiniLog("Автоигра поставлена на паузу перед открытием меню");
        }
        applyPanelSize();
        overlayParams.width = WindowManager.LayoutParams.WRAP_CONTENT;
        overlayParams.height = WindowManager.LayoutParams.WRAP_CONTENT;
        collapsed.setVisibility(View.GONE);
        quickDock.setVisibility(View.GONE);
        boolean opening = expanded.getVisibility() != View.VISIBLE;
        expanded.setVisibility(View.VISIBLE);
        if (opening) {
            // Short settle-in so the panel feels attached to the tap instead
            // of popping; scale is render-only and never affects clamping.
            expanded.setAlpha(0f);
            expanded.setScaleX(0.94f);
            expanded.setScaleY(0.94f);
            expanded.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(150)
                    .setInterpolator(new OvershootInterpolator(1.06f))
                    .start();
        }
        rootView.requestLayout();
        safeUpdateLayout();
        expanded.post(() -> {
            clampPosition(false);
            safeUpdateLayout();
        });
    }

    private void collapse() {
        hapticTick();
        collapseToSafeController(false);
    }

    private void changePanelSize(int delta) {
        hapticTick();
        int next = Math.max(0, Math.min(PANEL_WIDTH_DP.length - 1, panelSizeLevel + delta));
        if (next == panelSizeLevel) return;
        panelSizeLevel = next;
        getSharedPreferences(OVERLAY_PREFS, MODE_PRIVATE).edit()
                .putInt(KEY_PANEL_SIZE_LEVEL, panelSizeLevel)
                .apply();
        applyPanelSize();
        updateControls();
        addMiniLog("Размер панели: " + PANEL_SIZE_LABELS[panelSizeLevel]);
        if (expanded != null && expanded.getVisibility() == View.VISIBLE) {
            overlayParams.width = WindowManager.LayoutParams.WRAP_CONTENT;
            overlayParams.height = WindowManager.LayoutParams.WRAP_CONTENT;
            rootView.requestLayout();
            safeUpdateLayout();
            expanded.post(() -> {
                clampPosition(false);
                safeUpdateLayout();
            });
        } else {
            collapseToSafeController(false);
        }
    }

    private void toggleQuickDock() {
        hapticTick();
        quickDockEnabled = !quickDockEnabled;
        getSharedPreferences(OVERLAY_PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_QUICK_DOCK_ENABLED, quickDockEnabled)
                .apply();
        updateControls();
        addMiniLog(quickDockEnabled
                ? "Старт, стоп, скан и калибровка вынесены в быстрый dock"
                : "Быстрый dock отключён · используется маленький bubble");
    }

    private void stopAutomationOnly() {
        hapticTick();
        if (engine == null || !engine.isRunning()) {
            addMiniLog("Автоигра уже остановлена");
            showCompactToast("Автоигра уже остановлена");
            return;
        }
        engine.stop();
        setPanelStatus("⏹ Остановлен", R.color.status_warn);
        addMiniLog("Автоигра остановлена · панель остаётся доступной");
        showCompactToast("Автоигра остановлена");
        updateControls();
    }

    /** Applies one of four persisted sizes without scaling screen coordinates. */
    private void applyPanelSize() {
        if (expanded == null) return;
        ViewGroup.LayoutParams panelParams = expanded.getLayoutParams();
        panelParams.width = dp(PANEL_WIDTH_DP[panelSizeLevel]);
        panelParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        expanded.setLayoutParams(panelParams);

        ViewGroup.LayoutParams bubbleParams = collapsed.getLayoutParams();
        int bubbleSize = dp(BUBBLE_SIZE_DP[panelSizeLevel]);
        bubbleParams.width = bubbleSize;
        bubbleParams.height = bubbleSize;
        collapsed.setLayoutParams(bubbleParams);

        int quickButtonSize = dp(QUICK_BUTTON_SIZE_DP[panelSizeLevel]);
        resizeQuickButton(btnQuickPlay, quickButtonSize);
        resizeQuickButton(btnQuickStop, quickButtonSize);
        resizeQuickButton(btnQuickScan, quickButtonSize);
        resizeQuickButton(btnQuickCalibrate, quickButtonSize);
        resizeQuickButton(btnQuickMenu, quickButtonSize);
        ViewGroup.LayoutParams handleParams = quickDragHandle.getLayoutParams();
        handleParams.width = dp(QUICK_HANDLE_WIDTH_DP[panelSizeLevel]);
        handleParams.height = quickButtonSize;
        quickDragHandle.setLayoutParams(handleParams);

        boolean minimum = panelSizeLevel == 0;
        boolean showLog = panelSizeLevel >= 2;
        subtitle.setVisibility(minimum ? View.GONE : View.VISIBLE);
        confidenceProgress.setVisibility(minimum ? View.GONE : View.VISIBLE);
        tvMoves.setVisibility(minimum ? View.GONE : View.VISIBLE);
        tvLog.setVisibility(showLog ? View.VISIBLE : View.GONE);
        statusCard.setVisibility(View.VISIBLE);
        tvPanelSize.setText(PANEL_SIZE_LABELS[panelSizeLevel]);
        btnPanelSmaller.setEnabled(panelSizeLevel > 0);
        btnPanelLarger.setEnabled(panelSizeLevel < PANEL_WIDTH_DP.length - 1);
        rootView.requestLayout();
    }

    private void resizeQuickButton(MaterialButton button, int size) {
        ViewGroup.LayoutParams params = button.getLayoutParams();
        params.width = size;
        params.height = size;
        button.setLayoutParams(params);
    }

    private int compactControllerWidth() {
        if (!quickDockEnabled) return dp(BUBBLE_SIZE_DP[panelSizeLevel]);
        int widthDp = 8 + QUICK_HANDLE_WIDTH_DP[panelSizeLevel]
                + 5 * (QUICK_BUTTON_SIZE_DP[panelSizeLevel] + 2);
        return dp(widthDp);
    }

    private int compactControllerHeight() {
        return quickDockEnabled
                ? dp(QUICK_BUTTON_SIZE_DP[panelSizeLevel] + 8)
                : dp(BUBBLE_SIZE_DP[panelSizeLevel]);
    }

    private boolean isCompactControllerVisible() {
        return (collapsed != null && collapsed.getVisibility() == View.VISIBLE)
                || (quickDock != null && quickDock.getVisibility() == View.VISIBLE);
    }

    /** Shows either detached quick actions or the tiny fallback bubble. */
    private void collapseToSafeController(boolean announce) {
        if (rootView == null || collapsed == null || quickDock == null
                || expanded == null || overlayParams == null) return;
        applyPanelSize();
        expanded.setVisibility(View.GONE);
        View appearing = quickDockEnabled ? quickDock : collapsed;
        boolean opening = appearing.getVisibility() != View.VISIBLE;
        collapsed.setVisibility(quickDockEnabled ? View.GONE : View.VISIBLE);
        quickDock.setVisibility(quickDockEnabled ? View.VISIBLE : View.GONE);
        if (opening) {
            // Fade the compact controller in only on a real state change;
            // repeated collapses (e.g. before every capture) stay flicker-free.
            appearing.setAlpha(0f);
            appearing.animate().alpha(1f).setDuration(120).start();
        }
        overlayParams.width = compactControllerWidth();
        overlayParams.height = compactControllerHeight();
        rootView.requestLayout();
        dockCompactAwayFromGame(announce);
    }

    private void finishOverlayDrag() {
        if (isCompactControllerVisible()
                && engine != null && engine.isRunning() && !engine.isPaused()) {
            dockCompactAwayFromGame(false);
        } else {
            clampAndSnap();
        }
    }

    /**
     * Finds an edge position with minimum intersection against calibrated board
     * and tray rectangles. It works for different resolutions and themes because
     * only saved geometry is used, never hard-coded game coordinates.
     */
    private void dockCompactAwayFromGame(boolean announce) {
        if (rootView == null || overlayParams == null || !isCompactControllerVisible()) return;
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int controllerWidth = compactControllerWidth();
        int controllerHeight = compactControllerHeight();
        overlayParams.width = controllerWidth;
        overlayParams.height = controllerHeight;
        OverlayPlacementPlanner.Position position = OverlayPlacementPlanner.choose(
                metrics.widthPixels, metrics.heightPixels,
                controllerWidth, controllerHeight,
                dp(OVERLAY_MARGIN_DP), dp(GAME_REGION_CLEARANCE_DP),
                overlayParams.x, overlayParams.y,
                protectedGameRegions(metrics.widthPixels, metrics.heightPixels));
        overlayParams.x = position.x;
        overlayParams.y = position.y;
        safeUpdateLayout();
        persistOverlayPosition();
        if (announce) {
            addMiniLog(position.overlapArea == 0L
                    ? (quickDockEnabled
                    ? "Быстрые кнопки вынесены за пределы игрового поля"
                    : "Bubble автоматически убран с игрового поля")
                    : "Контроллер свёрнут в наименее мешающую позицию");
        }
    }

    private OverlayPlacementPlanner.Box[] protectedGameRegions(int screenWidth, int screenHeight) {
        if (!calibrationLoaded || calibration == null) return new OverlayPlacementPlanner.Box[0];
        float scaleX = (float) screenWidth / Math.max(1, calibration.screenW);
        float scaleY = (float) screenHeight / Math.max(1, calibration.screenH);
        BoardGeometry board = calibration.toBoardGeometry();
        OverlayPlacementPlanner.Box boardBox = new OverlayPlacementPlanner.Box(
                Math.round(board.minX() * scaleX),
                Math.round(board.minY() * scaleY),
                Math.round(board.maxX() * scaleX),
                Math.round(board.maxY() * scaleY));

        int minimumPieceX = Math.min(calibration.piece1X,
                Math.min(calibration.piece2X, calibration.piece3X));
        int maximumPieceX = Math.max(calibration.piece1X,
                Math.max(calibration.piece2X, calibration.piece3X));
        float halfAreaWidth = Math.max(1, calibration.pieceAreaW) * 0.5f;
        float halfAreaHeight = Math.max(1, calibration.pieceAreaH) * 0.5f;
        OverlayPlacementPlanner.Box trayBox = new OverlayPlacementPlanner.Box(
                Math.round((minimumPieceX - halfAreaWidth) * scaleX),
                Math.round((calibration.piecesY - halfAreaHeight) * scaleY),
                Math.round((maximumPieceX + halfAreaWidth) * scaleX),
                Math.round((calibration.piecesY + halfAreaHeight) * scaleY));
        return new OverlayPlacementPlanner.Box[]{boardBox, trayBox};
    }

    private void clampAndSnap() {
        clampPosition(true);
        safeUpdateLayout();
        persistOverlayPosition();
    }

    private void persistOverlayPosition() {
        getSharedPreferences(OVERLAY_PREFS, MODE_PRIVATE).edit()
                .putInt("x", overlayParams.x)
                .putInt("y", overlayParams.y)
                .apply();
    }

    private void clampPosition(boolean snapToEdge) {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int fallbackWidth = isCompactControllerVisible()
                ? compactControllerWidth() : dp(PANEL_WIDTH_DP[panelSizeLevel]);
        int fallbackHeight = isCompactControllerVisible()
                ? compactControllerHeight() : dp(BUBBLE_SIZE_DP[panelSizeLevel]);
        int width = rootView.getWidth() > 0 ? rootView.getWidth() : fallbackWidth;
        int height = rootView.getHeight() > 0 ? rootView.getHeight() : fallbackHeight;
        int margin = dp(OVERLAY_MARGIN_DP);
        int maxX = Math.max(margin, metrics.widthPixels - width - margin);
        int maxY = Math.max(margin, metrics.heightPixels - height - margin);
        overlayParams.x = Math.max(margin, Math.min(maxX, overlayParams.x));
        overlayParams.y = Math.max(margin, Math.min(maxY, overlayParams.y));
        if (snapToEdge) {
            overlayParams.x = overlayParams.x + width / 2 < metrics.widthPixels / 2 ? margin : maxX;
        }
    }

    private boolean safeUpdateLayout() {
        if (rootView == null || windowManager == null || overlayParams == null) return false;
        try {
            windowManager.updateViewLayout(rootView, overlayParams);
            return rootView.isAttachedToWindow();
        } catch (Exception error) {
            Log.w(TAG, "Overlay update failed", error);
            return false;
        }
    }

    private void setActionsEnabled(boolean enabled) {
        btnPlay.setEnabled(enabled);
        btnPause.setEnabled(enabled && engine != null && engine.isRunning() && !engine.isPaused());
        btnScan.setEnabled(enabled);
        btnCalibrate.setEnabled(enabled);
        btnQuickPlay.setEnabled(enabled);
        btnQuickStop.setEnabled(enabled && engine != null && engine.isRunning());
        btnQuickScan.setEnabled(enabled);
        btnQuickCalibrate.setEnabled(enabled);
        btnQuickMenu.setEnabled(enabled);
        btnPanelSmaller.setEnabled(enabled && panelSizeLevel > 0);
        btnPanelLarger.setEnabled(enabled && panelSizeLevel < PANEL_WIDTH_DP.length - 1);
        btnQuickDockToggle.setEnabled(enabled);
    }

    private void reportForegroundFailure() {
        String diagnostic = GameIntegration.getLastForegroundDiagnostic();
        String shortMessage;
        if (diagnostic.startsWith("Accessibility: ")) {
            int separator = diagnostic.indexOf(" · ");
            String packageName = separator > 0
                    ? diagnostic.substring("Accessibility: ".length(), separator)
                    : diagnostic.substring("Accessibility: ".length());
            shortMessage = "Android видит: " + packageName;
        } else if (diagnostic.contains("OTHER_APP")) {
            shortMessage = "Android видит другое активное окно";
        } else {
            shortMessage = "Root не определил активное окно";
        }
        setPanelStatus(shortMessage, R.color.status_warn);
        addMiniLog("Фокус: " + diagnostic);
        showCompactToast(shortMessage);
    }

    private void showCompactToast(String message) {
        if (isCompactControllerVisible()) {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        }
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
        if (engine == null || btnPlay == null) return;
        boolean running = engine.isRunning();
        boolean active = running && !engine.isPaused();
        boolean minimum = panelSizeLevel == 0;
        if (!running) {
            btnPlay.setText(minimum ? "Пуск" : "Старт");
            btnPlay.setEnabled(true);
            btnPause.setEnabled(false);
        } else if (engine.isPaused()) {
            btnPlay.setText(minimum ? "Дальше" : "Продолжить");
            btnPlay.setEnabled(true);
            btnPause.setEnabled(false);
        } else {
            btnPlay.setText(minimum ? "Идёт" : "Работает");
            btnPlay.setEnabled(false);
            btnPause.setEnabled(true);
        }

        btnQuickPlay.setIconResource(active ? R.drawable.ic_pause : R.drawable.ic_play);
        btnQuickPlay.setContentDescription(active
                ? "Поставить автоигру на паузу" : "Запустить или продолжить автоигру");
        btnQuickStop.setEnabled(running);
        btnQuickDockToggle.setText(quickDockEnabled
                ? "Вынесенные кнопки: ВКЛ" : "Вынесенные кнопки: ВЫКЛ");
        collapsed.setContentDescription(active
                ? "Поставить BB Bot на паузу и открыть меню"
                : "Открыть меню BB Bot");
    }

    @Override
    public void onStatus(String status) {
        String normalized = status.toLowerCase();
        int color = normalized.contains("ошиб") || normalized.contains("защит")
                ? R.color.status_error
                : (normalized.contains("пауза") || normalized.contains("откройте")
                || normalized.contains("фокус") || normalized.contains("не подтверж")
                || normalized.contains("останов")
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
    public boolean onAutomationVisibilityChanged(boolean hidden) {
        if (rootView == null || overlayParams == null || windowManager == null
                || !rootView.isAttachedToWindow()) return false;
        if (hidden) {
            // Use three independent mechanisms. Some vendor compositors apply a
            // window alpha one frame late; INVISIBLE prevents the view tree from
            // drawing, while NOT_TOUCHABLE guarantees the drag reaches the game.
            overlayParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            overlayParams.alpha = 0f;
            rootView.setAlpha(0f);
            rootView.setVisibility(View.INVISIBLE);
        } else {
            overlayParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            overlayParams.alpha = 1f;
            rootView.setVisibility(View.VISIBLE);
            rootView.setAlpha(1f);
        }
        return safeUpdateLayout();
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
                .setSmallIcon(R.drawable.ic_grid_bot)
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

    /** Light tick for every explicit panel action (same language as calibration). */
    private void hapticTick() {
        if (vibrator == null) return;
        try {
            vibrator.vibrate(VibrationEffect.createOneShot(15,
                    VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private Vibrator resolveVibrator() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager manager =
                        (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                return manager == null ? null : manager.getDefaultVibrator();
            }
            return (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        } catch (Exception error) {
            return null;
        }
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
