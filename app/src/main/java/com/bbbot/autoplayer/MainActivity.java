package com.bbbot.autoplayer;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;

import com.bbbot.autoplayer.service.BotAccessibilityService;
import com.bbbot.autoplayer.service.FloatingService;
import com.bbbot.autoplayer.util.CalibrationData;
import com.bbbot.autoplayer.util.RootShell;

public class MainActivity extends AppCompatActivity {

    private TextView tvStatus, tvRootStatus, tvAccessStatus, tvCalibStatus, tvLog;
    private ScrollView svLog;
    private Button btnStart, btnStop, btnTest, btnVisualCalib;
    private Button btnAccessibility, btnOverlayPerm, btnResetCalib, btnClearLog;

    private CalibrationData cal = new CalibrationData();
    private StringBuilder logBuffer = new StringBuilder();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvStatus         = findViewById(R.id.tvStatus);
        tvRootStatus     = findViewById(R.id.tvRootStatus);
        tvAccessStatus   = findViewById(R.id.tvAccessStatus);
        tvCalibStatus    = findViewById(R.id.tvCalibStatus);
        tvLog            = findViewById(R.id.tvLog);
        svLog            = findViewById(R.id.svLog);

        btnStart         = findViewById(R.id.btnStart);
        btnStop          = findViewById(R.id.btnStop);
        btnTest          = findViewById(R.id.btnTest);
        btnVisualCalib   = findViewById(R.id.btnVisualCalib);
        btnAccessibility = findViewById(R.id.btnAccessibility);
        btnOverlayPerm   = findViewById(R.id.btnOverlayPerm);
        btnResetCalib    = findViewById(R.id.btnResetCalib);
        btnClearLog      = findViewById(R.id.btnClearLog);

        // Проверка калибровки
        if (cal.load(this)) {
            tvCalibStatus.setText("Калибровка: ЕСТЬ (grid " + cal.gridX + "," + cal.gridY +
                                  " cell=" + cal.cellSize + ")");
            tvCalibStatus.setTextColor(0xFF3FB950);
            appendLog("[CALIB] Загружена: " + cal);
        } else {
            tvCalibStatus.setText("Калибровка: НЕТ - нажмите ВИЗУАЛЬНАЯ КАЛИБРОВКА");
            tvCalibStatus.setTextColor(0xFFFF7B72);
        }

        // Проверка root
        new Thread(() -> {
            boolean root = RootShell.checkRoot();
            runOnUiThread(() -> {
                tvRootStatus.setText("Root: " + (root ? "ЕСТЬ" : "НЕТ!!!"));
                tvRootStatus.setTextColor(root ? 0xFF3FB950 : 0xFFFF7B72);
                if (root) {
                    appendLog("[ROOT] OK");
                    RootShell.init();
                } else {
                    appendLog("[ROOT] НЕ НАЙДЕН! Бот не будет работать!");
                    btnStart.setEnabled(false);
                }
            });
        }).start();

        // ============= КНОПКИ =============

        // ГЛАВНАЯ КНОПКА - визуальная калибровка
        btnVisualCalib.setOnClickListener(v -> {
            appendLog("[CALIB] Открываю визуальную калибровку...");
            Intent i = new Intent(this, CalibrationOverlayActivity.class);
            startActivity(i);
        });

        // Тестирование
        btnTest.setOnClickListener(v -> {
            if (!cal.load(this)) {
                Toast.makeText(this, "Сначала сделайте калибровку!", Toast.LENGTH_LONG).show();
                return;
            }
            startActivity(new Intent(this, TestActivity.class));
        });

        // Запуск бота
        btnStart.setOnClickListener(v -> startBot());
        btnStop.setOnClickListener(v -> stopBot());

        // Accessibility
        btnAccessibility.setOnClickListener(v -> {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            appendLog("[A11Y] Включите BB Bot в списке");
        });

        // Overlay permission
        btnOverlayPerm.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            }
        });

        // Сброс калибровки
        btnResetCalib.setOnClickListener(v -> {
            getSharedPreferences("bbbot_calibration", MODE_PRIVATE).edit().clear().apply();
            cal = new CalibrationData();
            tvCalibStatus.setText("Калибровка: СБРОШЕНА");
            tvCalibStatus.setTextColor(0xFFFF7B72);
            appendLog("[CALIB] Сброшена");
            Toast.makeText(this, "Калибровка сброшена", Toast.LENGTH_SHORT).show();
        });

        // Очистить лог
        btnClearLog.setOnClickListener(v -> {
            logBuffer.setLength(0);
            tvLog.setText("");
        });

        appendLog("=== BB Bot запущен ===");
        appendLog("Инструкция:");
        appendLog("1. Откройте Block Blast");
        appendLog("2. Вернитесь и нажмите КАЛИБРОВКА");
        appendLog("3. Тапайте по углам поля и фигурам");
        appendLog("4. Сохраните -> Тестирование");
        appendLog("5. Если всё ок -> ЗАПУСТИТЬ БОТА");
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Обновляем калибровку
        if (cal.load(this)) {
            tvCalibStatus.setText("Калибровка: ЕСТЬ (grid " + cal.gridX + "," + cal.gridY +
                                  " cell=" + cal.cellSize + ")");
            tvCalibStatus.setTextColor(0xFF3FB950);
        }

        // Accessibility
        boolean a11y = BotAccessibilityService.getInstance() != null;
        tvAccessStatus.setText("Accessibility: " + (a11y ? "ВКЛ" : "ВЫКЛ"));
        tvAccessStatus.setTextColor(a11y ? 0xFF3FB950 : 0xFFFF7B72);
    }

    private void startBot() {
        // Проверка калибровки
        if (!cal.load(this)) {
            Toast.makeText(this, "Сначала сделайте калибровку!", Toast.LENGTH_LONG).show();
            return;
        }

        // Проверка overlay
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Разрешите оверлей!", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())));
            return;
        }

        appendLog("[START] Запуск сервиса...");

        Intent si = new Intent(this, FloatingService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(si);
        } else {
            startService(si);
        }

        btnStart.setEnabled(false);
        btnStop.setEnabled(true);
        tvStatus.setText("АКТИВЕН - плавашка запущена");
        tvStatus.setTextColor(0xFF3FB950);

        appendLog("[INFO] Перейдите в Block Blast");
        appendLog("[INFO] В плавашке жмите ▶ или Vol+");

        Toast.makeText(this, "Бот запущен! Перейдите в Block Blast",
                       Toast.LENGTH_LONG).show();
    }

    private void stopBot() {
        stopService(new Intent(this, FloatingService.class));
        btnStart.setEnabled(true);
        btnStop.setEnabled(false);
        tvStatus.setText("Остановлен");
        tvStatus.setTextColor(0xFFFF7B72);
        appendLog("[STOP] Остановлен");
    }

    private void appendLog(String msg) {
        logBuffer.append(msg).append("\n");
        String[] lines = logBuffer.toString().split("\n");
        if (lines.length > 100) {
            logBuffer.setLength(0);
            for (int i = lines.length - 60; i < lines.length; i++)
                logBuffer.append(lines[i]).append("\n");
        }
        tvLog.setText(logBuffer.toString());
        svLog.post(() -> svLog.fullScroll(ScrollView.FOCUS_DOWN));
    }
}