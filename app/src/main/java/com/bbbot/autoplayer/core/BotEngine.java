package com.bbbot.autoplayer.core;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;

import com.bbbot.autoplayer.util.CalibrationData;
import com.bbbot.autoplayer.util.GameIntegration;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Fail-safe automation loop: detect -> solve -> drag -> visually verify. */
public class BotEngine {
    private static final String TAG = "BotEngine";

    public interface Listener {
        void onStatus(String status);
        void onLog(String message);
        void onMoveCount(int moves, int lines);
        void onError(String error);

        /**
         * The overlay must be non-rendering and non-touchable while capturing or
         * dragging. Returns true only after the WindowManager update succeeded.
         */
        default boolean onAutomationVisibilityChanged(boolean hidden) { return false; }

        /** Called after visual feedback learned a better drag offset. */
        default void onCalibrationAdjusted(CalibrationData calibration) {}
    }

    private final Listener listener;
    private final ScreenAnalyzer analyzer;
    private final GameSolver solver;
    private final MoveExecutor executor;
    private CalibrationData cal;

    private HandlerThread thread;
    private Handler worker;
    private final Handler main;

    private volatile boolean running;
    private volatile boolean paused = true;
    private int moveCount;
    private int totalLines;
    /**
     * Pause between verified cycles. Verification already proved the previous
     * move landed and the board settled, so 900 ms (previously) mostly waited
     * on nothing; 500 ms keeps a safety margin for the tray refill animation
     * without visibly slowing the bot. Fail-safes (uncertain-frame counter,
     * safe stop) reject any frame captured too early.
     */
    private int loopDelay = 500;
    private int maxCaptureFails = 5;

    public BotEngine(CalibrationData cal, Listener listener) {
        this.cal = cal;
        this.listener = listener;
        analyzer = new ScreenAnalyzer(cal);
        solver = new GameSolver();
        executor = new MoveExecutor(cal);
        main = new Handler(Looper.getMainLooper());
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

    public synchronized void start() {
        if (running) return;
        running = true;
        paused = false;
        moveCount = 0;
        totalLines = 0;
        thread = new HandlerThread("BotWorker");
        thread.start();
        worker = new Handler(thread.getLooper());
        emit("▶ Бот запущен");
        log("[START] Захват из 3 кадров + обязательная проверка каждого хода");
        worker.post(this::loop);
    }

    public synchronized void stop() {
        running = false;
        paused = false;
        setAutomationHidden(false);
        if (thread != null) {
            thread.quitSafely();
            thread = null;
            worker = null;
        }
        emit("⏹ Остановлен");
        log("[STOP] Ходов: " + moveCount + " Линий: " + totalLines);
    }

    public synchronized void togglePause() {
        paused = !paused;
        if (paused) {
            setAutomationHidden(false);
            emit("⏸ Пауза");
            log("[PAUSE]");
        } else {
            emit("▶ Продолжение");
            log("[RESUME]");
            if (running && worker != null) worker.post(this::loop);
        }
    }

    private void loop() {
        int captureFails = 0;
        int uncertainFrames = 0;
        boolean firstCycle = true;

        while (running && !paused) {
            if (!firstCycle) sleep(loopDelay);
            firstCycle = false;
            boolean overlayHidden = false;
            try {
                log("\n━━━ ЦИКЛ #" + (moveCount + 1) + " ━━━");
                if (!GameIntegration.isGameForeground()) {
                    emit("Фокус Block Blast не подтверждён");
                    log("[WAIT] Фокус: " + GameIntegration.getLastForegroundDiagnostic());
                    continue;
                }
                overlayHidden = setAutomationHidden(true);
                if (!overlayHidden) {
                    pauseWithError("Плавающая панель не подтвердила скрытие. Захват отменён.");
                    continue;
                }
                sleep(90);

                log("[📸] Три кадра, медианная фильтрация...");
                if (!analyzer.captureAndAnalyze()) {
                    captureFails++;
                    log("[❌] Захват не удался (" + captureFails + '/' + maxCaptureFails + ")");
                    if (captureFails >= maxCaptureFails) {
                        pauseWithError("Скриншот недоступен. Проверены root и файл screencap?");
                    }
                    continue;
                }
                captureFails = 0;
                log(analyzer.getAnalysisLog());

                if (!analyzer.isReliable()) {
                    uncertainFrames++;
                    log("[⏸] Кадр отвергнут: " + analyzer.getReliabilityReason());
                    if (uncertainFrames >= 12) {
                        pauseWithError("12 неоднозначных кадров подряд. Бот не будет угадывать; проверьте калибровку.");
                    }
                    continue;
                }
                uncertainFrames = 0;
                if (overlayHidden) {
                    setAutomationHidden(false);
                    overlayHidden = false;
                }
                if (!running || paused) continue;

                Piece[] pieces = copyPieces();
                boolean hasPieces = false;
                for (Piece piece : pieces) hasPieces |= piece.exists;
                if (!hasPieces) {
                    log("[⏳] Все слоты пусты — ждём новую тройку");
                    continue;
                }

                BoardState before = analyzer.getBoard().copy();
                log("[🧠] Поиск по всем порядкам фигур и лучшим состояниям…");
                GameSolver.Solution solution = solver.solve(before, pieces);
                log(solver.getSolveLog());
                if (solution == null || solution.moves.isEmpty()) {
                    log("[⚠] Нет легальных ходов (возможен Game Over)");
                    continue;
                }

                GameSolver.Move move = solution.moves.get(0);
                Piece piece = pieces[move.pieceIndex];
                if (!before.canPlace(piece, move.row, move.col)) {
                    pauseWithError("Solver вернул ход, который не проходит повторную валидацию");
                    continue;
                }
                log("[🤖] " + move + " | anchor=" + piece.anchorRow + ',' + piece.anchorCol);
                if (!running || paused) continue;
                if (!GameIntegration.isGameForeground()) {
                    pauseWithError("Фокус ушёл из Block Blast перед жестом. Ход отменён. "
                            + GameIntegration.getLastForegroundDiagnostic());
                    continue;
                }
                overlayHidden = setAutomationHidden(true);
                if (!overlayHidden) {
                    pauseWithError("Не удалось сделать панель нетактивной перед жестом.");
                    continue;
                }
                sleep(90);
                if (!running || paused || !GameIntegration.isGameForeground()) continue;

                boolean injected = executor.execute(move, piece);
                if (!injected) {
                    pauseWithError("Android не подтвердил жест ни через Accessibility, ни через root");
                    continue;
                }

                MoveVerifier.Result verification = captureAndVerify(before, pieces, piece, move);
                if (verification.status == MoveVerifier.Status.NOT_MOVED) {
                    log("[↻] Первый жест не изменил поле; один безопасный медленный повтор");
                    if (!running || paused) continue;
                    if (!GameIntegration.isGameForeground()) {
                        pauseWithError("Фокус ушёл из игры перед повторным жестом. "
                                + GameIntegration.getLastForegroundDiagnostic());
                        continue;
                    }
                    if (!executor.execute(move, piece, 250)) {
                        pauseWithError("Повторный жест не был принят Android");
                        continue;
                    }
                    verification = captureAndVerify(before, pieces, piece, move);
                }

                handleVerification(verification);
            } catch (Exception error) {
                Log.e(TAG, "Loop error", error);
                pauseWithError("Внутренняя ошибка: "
                        + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage()));
            } finally {
                if (overlayHidden) setAutomationHidden(false);
            }
        }
        setAutomationHidden(false);
    }

    private MoveVerifier.Result captureAndVerify(BoardState before, Piece[] beforePieces,
                                                  Piece movedPiece, GameSolver.Move move) {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (attempt > 0) sleep(320);
            if (!analyzer.captureAndAnalyze()) continue;
            log("[🔎] Проверка " + (attempt + 1) + ": " + analyzer.getReliabilityReason());
            if (!analyzer.isReliable()) continue;
            Piece postSlot = analyzer.getPiece(move.pieceIndex);
            boolean sourceStillPresent = postSlot != null && postSlot.sameShape(beforePieces[move.pieceIndex]);
            MoveVerifier.Result result = MoveVerifier.verify(before, analyzer.getBoard(),
                    movedPiece, move, sourceStillPresent);
            log("[🔎] " + result.status + ": " + result.message);
            return result;
        }
        MoveVerifier.Result result = new MoveVerifier.Result();
        result.status = MoveVerifier.Status.UNKNOWN;
        result.message = "После жеста не получен ни один надёжный стабильный кадр";
        return result;
    }

    private void handleVerification(MoveVerifier.Result verification) {
        switch (verification.status) {
            case VERIFIED:
                moveCount++;
                totalLines += verification.linesCleared;
                log("[✅] Ход визуально подтверждён. Линий: " + verification.linesCleared);
                emitMoves(moveCount, totalLines);
                break;

            case SHIFTED:
                moveCount++;
                totalLines += verification.linesCleared;
                int rowDelta = verification.actualRow - verification.intendedRow;
                int colDelta = verification.actualCol - verification.intendedCol;
                cal.compensateObservedPlacement(rowDelta, colDelta);
                log("[⚠] " + verification.message);
                log("[🎯] Автокоррекция dragOffset -> (" + cal.dragOffsetX + ',' + cal.dragOffsetY + ')');
                if (listener != null) main.post(() -> listener.onCalibrationAdjusted(cal));
                emitMoves(moveCount, totalLines);
                break;

            case NOT_MOVED:
                pauseWithError("Фигура не сдвинулась после двух подтверждённых жестов. Проверьте точки слотов.");
                break;

            case UNKNOWN:
            default:
                pauseWithError("Результат жеста нельзя доказать: " + verification.message
                        + ". Продолжение остановлено, чтобы не накапливать ошибки.");
                break;
        }
    }

    private Piece[] copyPieces() {
        Piece[] copy = new Piece[3];
        for (int index = 0; index < copy.length; index++) copy[index] = analyzer.getPiece(index).copy();
        return copy;
    }

    /** Returns true only when WindowManager acknowledged the listener update. */
    private boolean setAutomationHidden(boolean hidden) {
        if (listener == null) return false;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return listener.onAutomationVisibilityChanged(hidden);
        }
        CountDownLatch applied = new CountDownLatch(1);
        AtomicBoolean succeeded = new AtomicBoolean(false);
        main.post(() -> {
            try {
                succeeded.set(listener.onAutomationVisibilityChanged(hidden));
            } finally {
                applied.countDown();
            }
        });
        try {
            return applied.await(1500, TimeUnit.MILLISECONDS) && succeeded.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void pauseWithError(String message) {
        paused = true;
        setAutomationHidden(false);
        emit("⏸ Защитная остановка");
        log("[SAFE STOP] " + message);
        error(message);
    }

    private void sleep(int milliseconds) {
        try {
            Thread.sleep(milliseconds);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void emit(String status) {
        if (listener != null) main.post(() -> listener.onStatus(status));
    }

    private void log(String message) {
        Log.d(TAG, message);
        if (listener != null) main.post(() -> listener.onLog(message));
    }

    private void error(String message) {
        if (listener != null) main.post(() -> listener.onError(message));
    }

    private void emitMoves(int moves, int lines) {
        if (listener != null) main.post(() -> listener.onMoveCount(moves, lines));
    }
}
