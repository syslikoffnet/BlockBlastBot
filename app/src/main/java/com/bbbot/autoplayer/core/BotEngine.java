package com.bbbot.autoplayer.core;

import android.os.*;
import android.util.Log;
import com.bbbot.autoplayer.util.CalibrationData;

public class BotEngine {
    private static final String TAG = "BotEngine";

    public interface Listener {
        void onStatus(String status);
        void onLog(String msg);
        void onMoveCount(int moves, int lines);
        void onError(String error);
    }

    private Listener listener;
    private ScreenAnalyzer analyzer;
    private GameSolver solver;
    private MoveExecutor executor;
    private CalibrationData cal;

    private HandlerThread thread;
    private Handler worker;
    private Handler main;

    private volatile boolean running = false;
    private volatile boolean paused = true;
    private int moveCount = 0;
    private int totalLines = 0;

    private int loopDelay = 1200;
    private int maxFails = 5;

    public BotEngine(CalibrationData cal, Listener listener) {
        this.cal = cal;
        this.listener = listener;
        this.analyzer = new ScreenAnalyzer(cal);
        this.solver = new GameSolver();
        this.executor = new MoveExecutor(cal);
        this.main = new Handler(Looper.getMainLooper());
    }

    public ScreenAnalyzer getAnalyzer() { return analyzer; }
    public GameSolver getSolver() { return solver; }
    public MoveExecutor getExecutor() { return executor; }
    public boolean isRunning() { return running; }
    public boolean isPaused() { return paused; }
    public int getMoveCount() { return moveCount; }

    public void updateCalibration(CalibrationData cal) {
        this.cal = cal;
        analyzer.updateCalibration(cal);
        executor.updateCalibration(cal);
    }

    public void start() {
        if (running) return;
        running = true;
        paused = false;
        moveCount = 0;
        totalLines = 0;

        thread = new HandlerThread("BotWorker");
        thread.start();
        worker = new Handler(thread.getLooper());

        emit("▶ Бот запущен");
        log("[START] Запуск бота");

        worker.post(this::loop);
    }

    public void stop() {
        running = false;
        paused = false;
        if (thread != null) {
            thread.quitSafely();
            thread = null;
        }
        emit("⏹ Остановлен");
        log("[STOP] Бот остановлен. Ходов: " + moveCount + " Линий: " + totalLines);
    }

    public void togglePause() {
        paused = !paused;
        if (paused) {
            emit("⏸ Пауза");
            log("[PAUSE]");
        } else {
            emit("▶ Продолжение");
            log("[RESUME]");
            if (running && worker != null) {
                worker.post(this::loop);
            }
        }
    }

    private void loop() {
        int fails = 0;

        while (running && !paused) {
            try {
                log("\n━━━ ЦИКЛ #" + (moveCount + 1) + " ━━━");

                // 1. Скриншот + анализ
                log("[📸] Захват экрана...");
                boolean ok = analyzer.captureAndAnalyze();

                if (!ok) {
                    fails++;
                    log("[❌] Анализ не удался (" + fails + "/" + maxFails + ")");
                    if (fails >= maxFails) {
                        error("Слишком много ошибок. Бот остановлен.");
                        stop();
                        return;
                    }
                    sleep(2000);
                    continue;
                }
                fails = 0;

                // Отправляем лог анализа
                log(analyzer.getAnalysisLog());

                // 2. Проверяем есть ли фигуры
                boolean hasPieces = false;
                for (int i = 0; i < 3; i++) {
                    if (analyzer.getPiece(i).exists) hasPieces = true;
                }

                if (!hasPieces) {
                    log("[⏳] Нет фигур — ожидание...");
                    sleep(800);
                    continue;
                }

                // 3. AI решает
                log("[🧠] Решение...");
                Piece[] pieces = new Piece[3];
                for (int i = 0; i < 3; i++) pieces[i] = analyzer.getPiece(i);

                GameSolver.Solution solution = solver.solve(analyzer.getBoard(), pieces);
                log(solver.getSolveLog());

                if (solution == null || solution.moves.isEmpty()) {
                    log("[⚠] Нет доступных ходов! Возможно, Game Over.");
                    sleep(3000);
                    continue;
                }

                log("[✅] Решение: " + solution);

                // 4. Выполняем ПЕРВЫЙ ход из последовательности
                GameSolver.Move move = solution.moves.get(0);
                Piece piece = pieces[move.pieceIndex];

                log("[🤖] Выполняю: " + move);
                boolean success = executor.execute(move, piece);

                if (success) {
                    moveCount++;
                    totalLines += solution.totalLinesCleared;
                    log("[✅] Ход #" + moveCount + " выполнен!");
                    emitMoves(moveCount, totalLines);
                } else {
                    log("[❌] Ход не выполнен!");
                }

                // 5. Пауза
                sleep(loopDelay);

            } catch (Exception e) {
                log("[ERROR] " + e.getMessage());
                Log.e(TAG, "Loop error", e);
                sleep(2000);
            }
        }
    }

    private void sleep(int ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) {}
    }

    private void emit(String status) {
        if (listener != null)
            main.post(() -> listener.onStatus(status));
    }

    private void log(String msg) {
        Log.d(TAG, msg);
        if (listener != null)
            main.post(() -> listener.onLog(msg));
    }

    private void error(String msg) {
        if (listener != null)
            main.post(() -> listener.onError(msg));
    }

    private void emitMoves(int m, int l) {
        if (listener != null)
            main.post(() -> listener.onMoveCount(m, l));
    }
}