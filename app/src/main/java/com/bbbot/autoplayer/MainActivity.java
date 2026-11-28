package com.bbbot.autoplayer;

import android.Manifest;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.bbbot.autoplayer.service.BotAccessibilityService;
import com.bbbot.autoplayer.service.FloatingService;
import com.bbbot.autoplayer.util.CalibrationData;
import com.bbbot.autoplayer.util.GameIntegration;
import com.bbbot.autoplayer.util.RootShell;
import com.google.android.material.card.MaterialCardView;

import java.text.DateFormat;
import java.util.Date;

/** Guided dashboard: readiness first, dangerous actions only when prerequisites pass. */
public class MainActivity extends AppCompatActivity {
    private TextView tvStatus;
    private TextView tvReadinessIcon;
    private TextView tvReadinessDetail;
    private TextView tvRootStatus;
    private TextView tvOverlayStatus;
    private TextView tvAccessStatus;
    private TextView tvGameStatus;
    private TextView tvCalibStatus;
    private TextView tvCalibrationSummary;
    private TextView tvLog;
    private ScrollView svLog;
    private MaterialCardView cardReadiness;

    private Button btnStart;
    private Button btnStop;
    private Button btnSetupNext;
    private Button btnTest;
    private Button btnVisualCalib;
    private Button btnAccessibility;
    private Button btnOverlayPerm;
    private Button btnResetCalib;
    private Button btnClearLog;
    private Button btnToggleLog;
    private Button btnOpenGame;
    private Button btnOpenGameSmall;
    private Button btnTune;
    private Button btnHelp;
    private Button btnRootCheck;

    private CalibrationData cal = new CalibrationData();
    private final StringBuilder logBuffer = new StringBuilder();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile boolean rootChecked;
    private volatile boolean rootAvailable;
    private boolean calibrated;
    private boolean overlayAllowed;
    private boolean accessibilityEnabled;
    private boolean gameInstalled;
    private int overlayStartGeneration;
    private Runnable pendingOverlayReadyAction;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        bindViews();
        bindActions();
        appendLog("[APP] BB Bot 3.6 · безопасный режим");
        appendLog("[INFO] Поддерживаемый профиль: Block Blast Classic 8×8");
        checkRootAsync();
    }

    private void bindViews() {
        tvStatus = findViewById(R.id.tvStatus);
        tvReadinessIcon = findViewById(R.id.tvReadinessIcon);
        tvReadinessDetail = findViewById(R.id.tvReadinessDetail);
        tvRootStatus = findViewById(R.id.tvRootStatus);
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus);
        tvAccessStatus = findViewById(R.id.tvAccessStatus);
        tvGameStatus = findViewById(R.id.tvGameStatus);
        tvCalibStatus = findViewById(R.id.tvCalibStatus);
        tvCalibrationSummary = findViewById(R.id.tvCalibrationSummary);
        tvLog = findViewById(R.id.tvLog);
        svLog = findViewById(R.id.svLog);
        cardReadiness = findViewById(R.id.cardReadiness);

        btnStart = findViewById(R.id.btnStart);
        btnStop = findViewById(R.id.btnStop);
        btnSetupNext = findViewById(R.id.btnSetupNext);
        btnTest = findViewById(R.id.btnTest);
        btnVisualCalib = findViewById(R.id.btnVisualCalib);
        btnAccessibility = findViewById(R.id.btnAccessibility);
        btnOverlayPerm = findViewById(R.id.btnOverlayPerm);
        btnResetCalib = findViewById(R.id.btnResetCalib);
        btnClearLog = findViewById(R.id.btnClearLog);
        btnToggleLog = findViewById(R.id.btnToggleLog);
        btnOpenGame = findViewById(R.id.btnOpenGame);
        btnOpenGameSmall = findViewById(R.id.btnOpenGameSmall);
        btnTune = findViewById(R.id.btnTune);
        btnHelp = findViewById(R.id.btnHelp);
        btnRootCheck = findViewById(R.id.btnRootCheck);
    }

    private void bindActions() {
        btnRootCheck.setOnClickListener(view -> checkRootAsync());
        btnSetupNext.setOnClickListener(view -> runNextSetupStep());
        btnOverlayPerm.setOnClickListener(view -> requestOverlayPermission());
        btnAccessibility.setOnClickListener(view -> {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            appendLog("[SETUP] Открыты настройки Accessibility");
        });
        btnVisualCalib.setOnClickListener(view -> showCalibrationChoices());
        btnTest.setOnClickListener(view -> {
            if (!calibrated) {
                toast("Сначала сохраните калибровку");
                return;
            }
            startActivity(new Intent(this, TestActivity.class));
        });
        View.OnClickListener openGame = view -> openGame();
        btnOpenGame.setOnClickListener(openGame);
        btnOpenGameSmall.setOnClickListener(openGame);
        btnStart.setOnClickListener(view -> startBotPanel());
        btnStop.setOnClickListener(view -> stopBotPanel());
        btnTune.setOnClickListener(view -> showPrecisionDialog());
        btnHelp.setOnClickListener(view -> showHelp());
        btnResetCalib.setOnClickListener(view -> confirmResetCalibration());
        btnClearLog.setOnClickListener(view -> {
            logBuffer.setLength(0);
            tvLog.setText("");
        });
        btnToggleLog.setOnClickListener(view -> {
            boolean show = svLog.getVisibility() != View.VISIBLE;
            svLog.setVisibility(show ? View.VISIBLE : View.GONE);
            btnToggleLog.setText(show ? "Скрыть" : "Показать");
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        FloatingService service = FloatingService.getInstance();
        if (service != null) service.reloadCalibrationFromStorage();
        refreshReadiness();
    }

    private void refreshReadiness() {
        calibrated = cal.load(this) && "classic-8x8".equals(cal.layoutProfile);
        overlayAllowed = GameIntegration.canDrawOverlay(this);
        accessibilityEnabled = isAccessibilityEnabled();
        gameInstalled = GameIntegration.isInstalled(this);
        FloatingService runningService = FloatingService.getInstance();
        boolean serviceRunning = runningService != null && runningService.isOverlayAttached();

        setStatusLine(tvRootStatus, rootChecked, rootAvailable,
                "Root *", rootChecked ? "не найден" : "проверка…",
                getColorCompat(R.color.status_error));
        setStatusLine(tvOverlayStatus, true, overlayAllowed,
                "Окно поверх игры *", "нет разрешения",
                getColorCompat(R.color.status_error));
        setStatusLine(tvAccessStatus, true, accessibilityEnabled,
                "Accessibility", "не включено · root fallback доступен",
                getColorCompat(R.color.status_warn));
        setStatusLine(tvGameStatus, true, gameInstalled,
                "Block Blast", "официальное приложение не найдено",
                getColorCompat(R.color.status_error));
        setStatusLine(tvCalibStatus, true, calibrated,
                "Калибровка Classic 8×8 *", "не выполнена",
                getColorCompat(R.color.status_error));

        if (calibrated) {
            float cell = cal.toBoardGeometry().averageCellSize();
            float lift = cell > 0 ? -cal.dragOffsetY / cell : 0f;
            String date = cal.calibratedAt > 0
                    ? DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(new Date(cal.calibratedAt)) : "дата неизвестна";
            String confidence = cal.validationConfidence > 0
                    ? Math.round(cal.validationConfidence * 100f) + "%" : "не проверена";
            tvCalibrationSummary.setText("Поле " + cal.screenW + "×" + cal.screenH
                    + " · клетка ≈" + Math.round(cell) + " px\n"
                    + "Подъём " + String.format("%.1f", lift) + " клетки · жест "
                    + cal.dragDurationMs + " мс · confidence " + confidence + "\n" + date);
        } else {
            tvCalibrationSummary.setText("Точная геометрия ещё не сохранена. "
                    + "Для первого запуска используйте скриншот с новой тройкой фигур.");
        }

        boolean ready = rootChecked && rootAvailable && overlayAllowed && calibrated && gameInstalled;
        btnStart.setEnabled(ready);
        btnTest.setEnabled(calibrated);
        btnTune.setEnabled(calibrated);
        btnStop.setEnabled(serviceRunning);
        btnStart.setText(serviceRunning
                ? "Панель запущена · открыть игру" : "Запустить панель и открыть игру");

        if (serviceRunning) {
            setReadiness("Панель помощника активна",
                    "Откройте Classic 8×8 и нажмите Старт в плавающей панели.",
                    getColorCompat(R.color.status_ok), "●", "Открыть");
        } else if (ready) {
            setReadiness("Всё готово к безопасному запуску",
                    accessibilityEnabled
                            ? "Все проверки пройдены."
                            : "Accessibility выключен — будет использован root-жест.",
                    getColorCompat(R.color.status_ok), "✓", "Готово");
        } else if (!rootChecked) {
            setReadiness("Проверяем root", "Подтвердите запрос суперпользователя.",
                    getColorCompat(R.color.status_warn), "…", "Проверить");
        } else {
            int missing = (rootAvailable ? 0 : 1) + (overlayAllowed ? 0 : 1)
                    + (calibrated ? 0 : 1) + (gameInstalled ? 0 : 1);
            setReadiness("Нужно завершить настройку",
                    "Обязательных пунктов осталось: " + missing,
                    getColorCompat(R.color.status_warn), "!", "Исправить");
        }
    }

    private void setStatusLine(TextView view, boolean checked, boolean ok,
                               String title, String failure, int failColor) {
        if (!checked) {
            view.setText("○ " + title + " — проверка…");
            view.setTextColor(getColorCompat(R.color.status_idle));
        } else if (ok) {
            view.setText("● " + title + " — готово");
            view.setTextColor(getColorCompat(R.color.status_ok));
        } else {
            // Required failures read as errors; optional items stay warnings.
            view.setText("● " + title + " — " + failure);
            view.setTextColor(failColor);
        }
    }

    private void setReadiness(String title, String detail, int color,
                              String icon, String action) {
        tvStatus.setText(title);
        tvReadinessDetail.setText(detail);
        tvReadinessIcon.setText(icon);
        tvReadinessIcon.setTextColor(color);
        btnSetupNext.setText(action);
        cardReadiness.setStrokeColor(color);
    }

    private void runNextSetupStep() {
        if (!rootChecked || !rootAvailable) {
            checkRootAsync();
            if (rootChecked && !rootAvailable) {
                new AlertDialog.Builder(this)
                        .setTitle("Root обязателен для снимков")
                        .setMessage("BB Bot получает точные кадры через системную команду screencap. "
                                + "Выдайте приложению постоянный доступ в менеджере root и повторите проверку.")
                        .setPositiveButton("Проверить", (dialog, which) -> checkRootAsync())
                        .setNegativeButton("Закрыть", null)
                        .show();
            }
            return;
        }
        if (!overlayAllowed) {
            requestOverlayPermission();
            return;
        }
        if (!gameInstalled) {
            GameIntegration.launch(this);
            return;
        }
        if (!calibrated) {
            showCalibrationChoices();
            return;
        }
        FloatingService service = FloatingService.getInstance();
        if (service != null && service.isOverlayAttached()) openGame();
        else startBotPanel();
    }

    private void checkRootAsync() {
        rootChecked = false;
        btnRootCheck.setEnabled(false);
        refreshReadiness();
        new Thread(() -> {
            boolean result = RootShell.checkRoot();
            if (result) RootShell.init();
            rootAvailable = result;
            rootChecked = true;
            runOnUiThread(() -> {
                btnRootCheck.setEnabled(true);
                appendLog(result ? "[ROOT] Доступ подтверждён" : "[ROOT] Доступ не получен");
                refreshReadiness();
            });
        }, "RootCheck").start();
    }

    private boolean isAccessibilityEnabled() {
        if (BotAccessibilityService.getInstance() != null) return true;
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(enabled)) return false;
        ComponentName component = new ComponentName(this, BotAccessibilityService.class);
        return enabled.toLowerCase().contains(component.flattenToString().toLowerCase());
    }

    private void requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            appendLog("[SETUP] Запрошено разрешение плавающей панели");
        }
    }

    private void showCalibrationChoices() {
        new AlertDialog.Builder(this)
                .setTitle("Калибровка")
                .setItems(new String[]{
                        "Точная — по скриншоту (рекомендуется)",
                        "Быстрая — прямо поверх игры",
                        "Что должно быть на экране"
                }, (dialog, which) -> {
                    if (which == 0) {
                        startActivity(new Intent(this, CalibrationOverlayActivity.class));
                    } else if (which == 1) {
                        if (!overlayAllowed) {
                            requestOverlayPermission();
                            return;
                        }
                        startFloatingServiceAndWait(() -> {
                            openGame();
                            toast("Откройте Classic, разверните панель и нажмите «Калибровка»");
                        });
                    } else {
                        showCalibrationInstructions();
                    }
                })
                .show();
    }

    private void showCalibrationInstructions() {
        new AlertDialog.Builder(this)
                .setTitle("Идеальный кадр")
                .setMessage("1. Откройте режим Classic 8×8.\n"
                        + "2. Дождитесь новой тройки — все 3 фигуры должны быть видны.\n"
                        + "3. Закройте рекламу, паузу, Game Over и системные панели.\n"
                        + "4. Поле и фигуры не должны двигаться или вспыхивать.\n"
                        + "5. В калибровке используйте захват с задержкой либо загрузите PNG.\n\n"
                        + "Игра поднимает фигуру выше пальца, поэтому отдельно настраивается "
                        + "вертикальный lift offset. Стандартное начальное значение — 3 клетки.")
                .setPositiveButton("Понятно", null)
                .show();
    }

    private void startBotPanel() {
        refreshReadiness();
        if (!(rootChecked && rootAvailable && overlayAllowed && calibrated && gameInstalled)) {
            runNextSetupStep();
            return;
        }
        requestNotificationPermissionIfNeeded();
        startFloatingServiceAndWait(this::openGame);
    }

    private void startFloatingServiceAndWait(Runnable onReady) {
        pendingOverlayReadyAction = onReady;
        FloatingService existing = FloatingService.getInstance();
        if (existing != null && existing.isOverlayAttached()) {
            appendLog("[SERVICE] Плавающая панель уже отображается");
            pendingOverlayReadyAction = null;
            if (onReady != null) onReady.run();
            refreshReadiness();
            return;
        }

        overlayStartGeneration++;
        int generation = overlayStartGeneration;
        FloatingService.clearLastOverlayError(this);
        btnStart.setEnabled(false);
        tvStatus.setText("Запускаем плавающую панель…");
        tvReadinessDetail.setText("Проверяем, что Android действительно добавил окно поверх игры.");
        try {
            if (existing != null) stopService(new Intent(this, FloatingService.class));
            Intent serviceIntent = new Intent(this, FloatingService.class);
            startForegroundService(serviceIntent);
            waitForFloatingOverlay(generation, 0, onReady);
        } catch (Exception error) {
            showOverlayStartError("Не удалось запустить foreground service: " + error.getMessage());
        }
    }

    private void waitForFloatingOverlay(int generation, int attempt, Runnable onReady) {
        if (generation != overlayStartGeneration || isFinishing()) return;
        FloatingService service = FloatingService.getInstance();
        if (service != null && service.isOverlayAttached()) {
            appendLog("[SERVICE] Плавающее окно подтверждено Android");
            pendingOverlayReadyAction = null;
            refreshReadiness();
            if (onReady != null) onReady.run();
            return;
        }
        String error = FloatingService.getLastOverlayError(this);
        if (!TextUtils.isEmpty(error)) {
            showOverlayStartError(error);
            return;
        }
        if (attempt >= 50) {
            showOverlayStartError("Android не подтвердил создание окна за 5 секунд. "
                    + "Проверьте разрешение «Поверх других приложений» и ограничения фоновой работы.");
            return;
        }
        mainHandler.postDelayed(() -> waitForFloatingOverlay(
                generation, attempt + 1, onReady), 100);
    }

    private void showOverlayStartError(String message) {
        appendLog("[OVERLAY] " + message);
        refreshReadiness();
        new AlertDialog.Builder(this)
                .setTitle("Плавающая панель не запущена")
                .setMessage(message)
                .setPositiveButton("Разрешение overlay", (dialog, which) -> requestOverlayPermission())
                .setNeutralButton("Повторить", (dialog, which) ->
                        startFloatingServiceAndWait(pendingOverlayReadyAction))
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void stopBotPanel() {
        overlayStartGeneration++;
        pendingOverlayReadyAction = null;
        stopService(new Intent(this, FloatingService.class));
        appendLog("[SERVICE] Панель и автоигра остановлены");
        mainHandler.postDelayed(this::refreshReadiness, 150);
    }

    private void openGame() {
        if (!GameIntegration.launch(this)) toast("Не удалось открыть Block Blast");
    }

    private void showPrecisionDialog() {
        if (!cal.load(this)) {
            toast("Сначала выполните калибровку");
            return;
        }
        float cell = Math.max(1f, cal.toBoardGeometry().averageCellSize());
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(20);
        content.setPadding(padding, dp(8), padding, 0);

        TextView liftLabel = dialogLabel();
        SeekBar lift = new SeekBar(this);
        lift.setMax(45);
        lift.setProgress(clamp(Math.round((-cal.dragOffsetY / cell - 1f) * 10f), 0, 45));

        TextView horizontalLabel = dialogLabel();
        SeekBar horizontal = new SeekBar(this);
        horizontal.setMax(40);
        horizontal.setProgress(clamp(Math.round(cal.dragOffsetX / cell * 10f) + 20, 0, 40));

        TextView durationLabel = dialogLabel();
        SeekBar duration = new SeekBar(this);
        duration.setMax(850);
        duration.setProgress(clamp(cal.dragDurationMs - 350, 0, 850));

        content.addView(liftLabel);
        content.addView(lift);
        content.addView(horizontalLabel);
        content.addView(horizontal);
        content.addView(durationLabel);
        content.addView(duration);

        Runnable update = () -> {
            liftLabel.setText("Подъём фигуры: " + String.format("%.1f", 1f + lift.getProgress() / 10f)
                    + " клетки");
            horizontalLabel.setText("Горизонтальная поправка: "
                    + String.format("%+.1f", (horizontal.getProgress() - 20) / 10f) + " клетки");
            durationLabel.setText("Длительность жеста: " + (350 + duration.getProgress()) + " мс");
        };
        SeekBar.OnSeekBarChangeListener listener = new SimpleSeekListener(update);
        lift.setOnSeekBarChangeListener(listener);
        horizontal.setOnSeekBarChangeListener(listener);
        duration.setOnSeekBarChangeListener(listener);
        update.run();

        new AlertDialog.Builder(this)
                .setTitle("Точность жеста")
                .setMessage("Меняйте только после проверенного смещения. Бот сам обучает и сохраняет поправку, "
                        + "если распознаёт фактическую соседнюю клетку.")
                .setView(content)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    float liftCells = 1f + lift.getProgress() / 10f;
                    float horizontalCells = (horizontal.getProgress() - 20) / 10f;
                    cal.dragOffsetY = -Math.round(cell * liftCells);
                    cal.dragOffsetX = Math.round(cell * horizontalCells);
                    cal.dragDurationMs = 350 + duration.getProgress();
                    cal.calibratedAt = System.currentTimeMillis();
                    cal.save(this);
                    FloatingService service = FloatingService.getInstance();
                    if (service != null) service.reloadCalibrationFromStorage();
                    appendLog("[CALIB] Настройки жеста обновлены");
                    refreshReadiness();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private TextView dialogLabel() {
        TextView view = new TextView(this);
        view.setTextColor(getColorCompat(R.color.text_primary));
        view.setTextSize(13f);
        view.setPadding(0, dp(12), 0, dp(2));
        return view;
    }

    private void showHelp() {
        new AlertDialog.Builder(this)
                .setTitle("Как работает безопасная автоигра")
                .setMessage("Block Blast Classic использует поле 8×8 и показывает 3 фигуры. "
                        + "Фигуры не вращаются; заполненные строки и столбцы очищаются одновременно.\n\n"
                        + "Порядок работы:\n"
                        + "1. Завершите обязательные проверки.\n"
                        + "2. Сделайте точную калибровку на новой тройке фигур.\n"
                        + "3. Запустите панель и откройте Classic.\n"
                        + "4. Сначала нажмите «Сканировать». Если confidence высокий — «Старт».\n"
                        + "5. Размер меню меняется кнопками −/+ в его верхней части.\n"
                        + "6. Включите «Вынесенные кнопки», чтобы управлять без большого меню.\n"
                        + "7. После старта меню само сменится быстрым dock и уйдёт с поля.\n"
                        + "8. Открытие полного меню сначала поставит автоигру на паузу.\n"
                        + "9. Не переключайте приложение во время жеста.\n\n"
                        + "Помощник никогда не вращает фигуры и не продолжает после недоказанного результата. "
                        + "Adventure, Bonus Game и рекламные мини-игры не поддерживаются.")
                .setPositiveButton("Готово", null)
                .show();
    }

    private void confirmResetCalibration() {
        if (!calibrated) {
            toast("Калибровка уже отсутствует");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Сбросить калибровку?")
                .setMessage("Будут удалены четыре угла поля, точки фигур и обученные поправки жеста.")
                .setPositiveButton("Сбросить", (dialog, which) -> {
                    stopService(new Intent(this, FloatingService.class));
                    getSharedPreferences("bbbot_calibration", MODE_PRIVATE).edit().clear().apply();
                    cal = new CalibrationData();
                    appendLog("[CALIB] Калибровка сброшена");
                    refreshReadiness();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 200);
        }
    }

    private void appendLog(String message) {
        logBuffer.append(DateFormat.getTimeInstance(DateFormat.MEDIUM).format(new Date()))
                .append(' ').append(message).append('\n');
        String[] lines = logBuffer.toString().split("\n");
        if (lines.length > 160) {
            logBuffer.setLength(0);
            for (int index = lines.length - 100; index < lines.length; index++) {
                logBuffer.append(lines[index]).append('\n');
            }
        }
        tvLog.setText(logBuffer.toString());
        if (svLog.getVisibility() == View.VISIBLE) {
            svLog.post(() -> svLog.fullScroll(ScrollView.FOCUS_DOWN));
        }
    }

    private int getColorCompat(int id) {
        return getResources().getColor(id, getTheme());
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static final class SimpleSeekListener implements SeekBar.OnSeekBarChangeListener {
        private final Runnable callback;

        SimpleSeekListener(Runnable callback) {
            this.callback = callback;
        }

        @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            callback.run();
        }
        @Override public void onStartTrackingTouch(SeekBar seekBar) {}
        @Override public void onStopTrackingTouch(SeekBar seekBar) {}
    }
}
