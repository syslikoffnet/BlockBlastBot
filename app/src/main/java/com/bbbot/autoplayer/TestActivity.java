package com.bbbot.autoplayer;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.bbbot.autoplayer.core.GameSolver;
import com.bbbot.autoplayer.core.Piece;
import com.bbbot.autoplayer.core.ScreenAnalyzer;
import com.bbbot.autoplayer.util.CalibrationData;
import com.bbbot.autoplayer.util.GameIntegration;
import com.bbbot.autoplayer.util.RootShell;
import com.bbbot.autoplayer.util.ScreenCapture;
import com.bbbot.autoplayer.view.AnalysisBoardView;

import java.io.InputStream;

/** Read-only diagnostics. Physical gestures are intentionally available only from the game overlay. */
public class TestActivity extends AppCompatActivity {
    private final ActivityResultLauncher<String> imagePicker = registerForActivityResult(
            new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) loadImageFromUri(uri);
            });

    private ImageView ivPreview;
    private TextView tvQuality;
    private TextView tvSource;
    private TextView tvSolution;
    private ScrollView svSolution;
    private AnalysisBoardView boardView;
    private Button btnCapture;
    private Button btnLoad;
    private Button btnDiag;
    private Button btnSolve;
    private Button btnCopy;
    private Button btnBack;

    private final CalibrationData cal = new CalibrationData();
    private ScreenAnalyzer analyzer;
    private final GameSolver solver = new GameSolver();
    private GameSolver.Solution lastSolution;
    private Bitmap sourceBitmap;
    private Bitmap overlayBitmap;
    private Bitmap previewBitmap;
    private boolean detailsVisible;
    private String summaryReport = "";
    private String detailedReport = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Capture → analyse → solve flow takes a while; never let the screen
        // sleep in the middle of a diagnostic run.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_test);
        bindViews();
        if (!cal.load(this) || !"classic-8x8".equals(cal.layoutProfile)) {
            Toast.makeText(this, "Сначала сохраните калибровку Classic 8×8", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        analyzer = new ScreenAnalyzer(cal);
        new Thread(RootShell::init, "RootInit").start();
        bindActions();
    }

    private void bindViews() {
        ivPreview = findViewById(R.id.ivTestPreview);
        tvQuality = findViewById(R.id.tvTestQuality);
        tvSource = findViewById(R.id.tvTestSource);
        tvSolution = findViewById(R.id.tvTestSolution);
        svSolution = findViewById(R.id.svSolution);
        boardView = findViewById(R.id.analysisBoardView);
        btnCapture = findViewById(R.id.btnTestCapture);
        btnLoad = findViewById(R.id.btnTestLoad);
        btnDiag = findViewById(R.id.btnTestDiag);
        btnSolve = findViewById(R.id.btnTestSolve);
        btnCopy = findViewById(R.id.btnTestCopy);
        btnBack = findViewById(R.id.btnTestBack);
    }

    private void bindActions() {
        btnBack.setOnClickListener(view -> finish());
        btnLoad.setOnClickListener(view -> pickImage());
        btnCapture.setOnClickListener(view -> showCaptureDelay());
        btnSolve.setOnClickListener(view -> solve());
        btnDiag.setOnClickListener(view -> {
            detailsVisible = !detailsVisible;
            tvSolution.setText(detailsVisible ? detailedReport : summaryReport);
            btnDiag.setText(detailsVisible ? "Кратко" : "Подробности");
            scrollDown();
        });
        btnCopy.setOnClickListener(view -> copyReport());
        ivPreview.setOnClickListener(view -> showLargePreview());
    }

    private void pickImage() {
        imagePicker.launch("image/*");
    }

    private void showCaptureDelay() {
        new AlertDialog.Builder(this)
                .setTitle("Снимок из игры")
                .setMessage("Откроется Block Blast. Покажите неподвижный Classic 8×8 с тремя фигурами.")
                .setItems(new String[]{"Через 2 секунды", "Через 3 секунды", "Через 5 секунд"},
                        (dialog, which) -> captureFromGame(new int[]{2, 3, 5}[which]))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void captureFromGame(int delaySeconds) {
        if (!GameIntegration.launch(this)) {
            toast("Официальный Block Blast не найден");
            return;
        }
        btnCapture.setEnabled(false);
        tvSource.setText("Снимок через " + delaySeconds + " с · не двигайте экран");
        tvQuality.setText("Ожидание");
        new Thread(() -> {
            try {
                Thread.sleep(delaySeconds * 1000L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            Bitmap bitmap = ScreenCapture.capture();
            runOnUiThread(() -> {
                btnCapture.setEnabled(true);
                if (bitmap == null) {
                    tvQuality.setText("Ошибка");
                    tvSource.setText("Снимок не получен · проверьте root");
                    return;
                }
                analyzeBitmap(bitmap, "Захват из игры");
                toast("Снимок готов · вернитесь в BB Bot");
            });
        }, "DiagnosticCapture").start();
    }

    private void loadImageFromUri(Uri uri) {
        tvSource.setText("Загрузка файла…");
        new Thread(() -> {
            try (InputStream stream = getContentResolver().openInputStream(uri)) {
                if (stream == null) throw new IllegalStateException("Не удалось открыть изображение");
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap bitmap = BitmapFactory.decodeStream(stream, null, options);
                if (bitmap == null) throw new IllegalArgumentException("Формат не декодируется");
                runOnUiThread(() -> analyzeBitmap(bitmap, "Изображение из хранилища"));
            } catch (Exception error) {
                runOnUiThread(() -> tvSource.setText("Ошибка загрузки: " + error.getMessage()));
            }
        }, "ImageLoader").start();
    }

    private void analyzeBitmap(Bitmap bitmap, String sourceLabel) {
        recycleSourceBitmaps();
        sourceBitmap = bitmap;
        lastSolution = null;
        detailsVisible = false;
        btnSolve.setEnabled(false);
        btnCapture.setEnabled(false);
        btnLoad.setEnabled(false);
        tvQuality.setText("Анализ…");
        tvSource.setText(sourceLabel + " · " + bitmap.getWidth() + "×" + bitmap.getHeight());

        new Thread(() -> {
            boolean ok = analyzer.analyzeFromBitmap(bitmap);
            runOnUiThread(() -> {
                if (!ok) {
                    btnCapture.setEnabled(true);
                    btnLoad.setEnabled(true);
                    tvQuality.setText("Ошибка");
                    tvSolution.setText("Не удалось проанализировать изображение.");
                    return;
                }
                showResults();
            });
        }, "DiagnosticAnalysis").start();
    }

    private void showResults() {
        Piece[] pieces = copyPieces();
        boardView.setAnalysis(analyzer.getBoard(), pieces);
        setDiagnosticOverlay(ScreenCapture.drawCalibrationOverlay(sourceBitmap, cal));

        int pieceCount = 0;
        StringBuilder pieceSummary = new StringBuilder();
        for (int index = 0; index < pieces.length; index++) {
            Piece piece = pieces[index];
            if (piece.exists) pieceCount++;
            pieceSummary.append("P").append(index + 1).append(": ")
                    .append(piece.exists ? piece.signature() : "пусто")
                    .append(" · ").append(Math.round(piece.confidence * 100f)).append("%\n");
        }

        int confidence = Math.round(analyzer.getAnalysisConfidence() * 100f);
        boolean reliable = analyzer.isReliable();
        tvQuality.setText(reliable ? confidence + "% · надёжно" : confidence + "% · стоп");
        tvQuality.setTextColor(getResources().getColor(
                reliable ? R.color.status_ok : R.color.status_warn, getTheme()));
        btnSolve.setEnabled(reliable && pieceCount > 0);
        btnCapture.setEnabled(true);
        btnLoad.setEnabled(true);
        String temporalSummary = analyzer.getTemporalFrameCount() >= 2
                ? Math.round(analyzer.getTemporalStability() * 100f) + "% · "
                + analyzer.getTemporalFrameCount() + " кадра"
                : "не измерялась · загружен один статичный кадр";

        summaryReport = (reliable ? "АНАЛИЗ ПРИНЯТ\n" : "АНАЛИЗ ОТКЛОНЁН\n")
                + analyzer.getReliabilityReason() + "\n\n"
                + "Поле: " + analyzer.getBoard().filledCount() + "/64 · confidence "
                + Math.round(analyzer.getBoardConfidence() * 100f) + "%\n"
                + pieceSummary
                + "Временная стабильность: " + temporalSummary + "\n\n"
                + (pieceCount == 3 ? "Все три фигуры видны."
                : "Для проверки калибровки рекомендуется новая тройка фигур.");
        detailedReport = analyzer.getDiagnosticInfo(sourceBitmap);
        tvSolution.setText(summaryReport);
        btnDiag.setText("Подробности");
        scrollDown();
    }

    private void solve() {
        if (!analyzer.isReliable()) {
            toast("План запрещён: " + analyzer.getReliabilityReason());
            return;
        }
        Piece[] pieces = copyPieces();
        com.bbbot.autoplayer.core.BoardState boardSnapshot = analyzer.getBoard().copy();
        btnSolve.setEnabled(false);
        btnCapture.setEnabled(false);
        btnLoad.setEnabled(false);
        tvSolution.setText("Проверяем все порядки и лучшие позиции…");
        new Thread(() -> {
            lastSolution = solver.solve(boardSnapshot, pieces);
            runOnUiThread(() -> {
                btnSolve.setEnabled(true);
                btnCapture.setEnabled(true);
                btnLoad.setEnabled(true);
                if (lastSolution == null || lastSolution.moves.isEmpty()) {
                    tvSolution.setText("Нет легального хода. Возможен Game Over.\n\n"
                            + solver.getSolveLog());
                    return;
                }
                GameSolver.Move first = lastSolution.moves.get(0);
                Piece piece = pieces[first.pieceIndex];
                boardView.setPlannedMove(first);
                setDiagnosticOverlay(ScreenCapture.drawSolutionOverlay(sourceBitmap, cal,
                        boardSnapshot.cells, first.pieceIndex, first.row, first.col,
                        piece.shape, piece.rows, piece.cols));
                summaryReport = "ПЛАН НА ТЕКУЩУЮ ТРОЙКУ\n\n" + lastSolution
                        + "\nПервый ход подсвечен зелёным. Физическое выполнение доступно только "
                        + "из плавающей панели поверх игры — так исключается жест в чужом окне.";
                detailedReport = summaryReport + "\n\n" + solver.getSolveLog();
                detailsVisible = false;
                tvSolution.setText(summaryReport);
                scrollDown();
            });
        }, "SolverPreview").start();
    }

    private Piece[] copyPieces() {
        Piece[] pieces = new Piece[3];
        for (int index = 0; index < pieces.length; index++) pieces[index] = analyzer.getPiece(index).copy();
        return pieces;
    }

    private void copyReport() {
        String report = detailsVisible ? detailedReport : summaryReport;
        if (report.isEmpty()) report = "Диагностика ещё не выполнена";
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("BB Bot diagnostics", report));
            toast("Отчёт скопирован");
        }
    }

    private void setDiagnosticOverlay(Bitmap fullOverlay) {
        if (previewBitmap != null && !previewBitmap.isRecycled()) previewBitmap.recycle();
        if (overlayBitmap != null && overlayBitmap != fullOverlay && !overlayBitmap.isRecycled()) {
            overlayBitmap.recycle();
        }
        overlayBitmap = fullOverlay;
        previewBitmap = ScreenCapture.cropDiagnosticRegion(fullOverlay, cal);
        ivPreview.setImageBitmap(previewBitmap != null ? previewBitmap : overlayBitmap);
    }

    private void showLargePreview() {
        if (overlayBitmap == null || overlayBitmap.isRecycled()) return;
        ImageView image = new ImageView(this);
        image.setImageBitmap(overlayBitmap);
        image.setAdjustViewBounds(true);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        new AlertDialog.Builder(this)
                .setView(image)
                .setPositiveButton("Закрыть", null)
                .show();
    }

    private void scrollDown() {
        svSolution.post(() -> svSolution.fullScroll(ScrollView.FOCUS_DOWN));
    }

    private void recycleSourceBitmaps() {
        if (previewBitmap != null && previewBitmap != overlayBitmap && !previewBitmap.isRecycled()) {
            previewBitmap.recycle();
        }
        previewBitmap = null;
        if (overlayBitmap != null && !overlayBitmap.isRecycled()) overlayBitmap.recycle();
        overlayBitmap = null;
        if (sourceBitmap != null && !sourceBitmap.isRecycled()) sourceBitmap.recycle();
        sourceBitmap = null;
    }

    @Override
    protected void onDestroy() {
        if (analyzer != null) analyzer.release();
        recycleSourceBitmaps();
        super.onDestroy();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
