package com.bbbot.autoplayer;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;

import com.bbbot.autoplayer.core.GameSolver;
import com.bbbot.autoplayer.core.MoveExecutor;
import com.bbbot.autoplayer.core.Piece;
import com.bbbot.autoplayer.core.ScreenAnalyzer;
import com.bbbot.autoplayer.util.CalibrationData;
import com.bbbot.autoplayer.util.RootShell;
import com.bbbot.autoplayer.util.ScreenCapture;

import java.io.InputStream;

public class TestActivity extends AppCompatActivity {

    private static final int REQUEST_PICK_IMAGE = 42;

    private ImageView ivPreview;
    private TextView tvBoard, tvPieces, tvSolution;
    private ScrollView svSolution;
    private Button btnCapture, btnLoad, btnDiag, btnSolve, btnExecute, btnBack;

    private CalibrationData cal = new CalibrationData();
    private ScreenAnalyzer analyzer;
    private GameSolver solver;
    private MoveExecutor executor;
    private GameSolver.Solution lastSolution;
    private Bitmap loadedBitmap;  // Загруженный скриншот из галереи

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_test);

        ivPreview   = findViewById(R.id.ivTestPreview);
        tvBoard     = findViewById(R.id.tvTestBoard);
        tvPieces    = findViewById(R.id.tvTestPieces);
        tvSolution  = findViewById(R.id.tvTestSolution);
        svSolution  = findViewById(R.id.svSolution);
        btnCapture  = findViewById(R.id.btnTestCapture);
        btnLoad     = findViewById(R.id.btnTestLoad);
        btnDiag     = findViewById(R.id.btnTestDiag);
        btnSolve    = findViewById(R.id.btnTestSolve);
        btnExecute  = findViewById(R.id.btnTestExecute);
        btnBack     = findViewById(R.id.btnTestBack);

        cal.load(this);
        analyzer = new ScreenAnalyzer(cal);
        solver   = new GameSolver();
        executor = new MoveExecutor(cal);

        RootShell.init();

        // ─── ЗАХВАТ ────────────────────────────────────
        btnCapture.setOnClickListener(v -> {
            tvSolution.setText("Захватываю...");
            new Thread(() -> {
                boolean ok = analyzer.captureAndAnalyze();
                runOnUiThread(() -> {
                    if (!ok) {
                        tvSolution.setText("❌ Скриншот не удался!\n\n" +
                            "Проверьте что root работает и приложение имеет доступ.");
                        return;
                    }
                    showResults();
                });
            }).start();
        });

        // ─── ЗАГРУЗКА ИЗ ГАЛЕРЕИ ───────────────────────
        btnLoad.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_PICK,
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            intent.setType("image/*");
            try {
                startActivityForResult(
                    Intent.createChooser(intent, "Выберите скриншот"),
                    REQUEST_PICK_IMAGE);
            } catch (Exception e) {
                Toast.makeText(this, "Ошибка открытия галереи: " + e.getMessage(),
                              Toast.LENGTH_LONG).show();
            }
        });

        // ─── ДИАГНОСТИКА ПИКСЕЛЕЙ ──────────────────────
        btnDiag.setOnClickListener(v -> {
            tvSolution.setText("Диагностика...");
            new Thread(() -> {
                Bitmap bmp = analyzer.getLastBitmap();
                if (bmp == null) {
                    analyzer.captureAndAnalyze();
                    bmp = analyzer.getLastBitmap();
                }
                String diag = bmp != null
                    ? analyzer.getDiagnosticInfo(bmp)
                    : "❌ Нет скриншота. Захватите или загрузите!";
                final String result = diag;
                runOnUiThread(() -> {
                    tvSolution.setText(result);
                    scrollDown();
                });
            }).start();
        });

        // ─── РЕШИТЬ ────────────────────────────────────
        btnSolve.setOnClickListener(v -> {
            Piece[] pieces = new Piece[3];
            boolean has = false;
            for (int i = 0; i < 3; i++) {
                pieces[i] = analyzer.getPiece(i);
                if (pieces[i].exists) has = true;
            }
            if (!has) {
                tvSolution.setText("❌ Нет фигур!\nСначала Захватить/Загрузить.");
                return;
            }
            tvSolution.setText("🧠 Решаю...");
            new Thread(() -> {
                lastSolution = solver.solve(analyzer.getBoard(), pieces);
                runOnUiThread(() -> {
                    if (lastSolution != null && !lastSolution.moves.isEmpty()) {
                        StringBuilder sb = new StringBuilder();
                        sb.append("✅ РЕШЕНИЕ:\n\n").append(lastSolution).append("\n");
                        sb.append("━━━ Лог ━━━\n").append(solver.getSolveLog());
                        tvSolution.setText(sb.toString());

                        // Рисуем первый ход
                        GameSolver.Move m = lastSolution.moves.get(0);
                        Piece p = pieces[m.pieceIndex];
                        Bitmap bmp = analyzer.getLastBitmap();
                        if (bmp != null) {
                            Bitmap overlay = ScreenCapture.drawSolutionOverlay(
                                bmp, cal, analyzer.getBoard().cells,
                                m.pieceIndex, m.row, m.col,
                                p.shape, p.rows, p.cols);
                            ivPreview.setImageBitmap(overlay);
                        }
                    } else {
                        tvSolution.setText("❌ Нет ходов!\n\n" + solver.getSolveLog());
                    }
                    scrollDown();
                });
            }).start();
        });

        // ─── ВЫПОЛНИТЬ (только для реального скриншота!) ─
        btnExecute.setOnClickListener(v -> {
            if (loadedBitmap != null) {
                Toast.makeText(this, "Нельзя выполнить ход на загруженном скрине!\n" +
                             "Только на реальном захвате.", Toast.LENGTH_LONG).show();
                return;
            }
            if (lastSolution == null || lastSolution.moves.isEmpty()) {
                tvSolution.setText("❌ Сначала найдите решение!");
                return;
            }
            GameSolver.Move move = lastSolution.moves.get(0);
            Piece piece = analyzer.getPiece(move.pieceIndex);
            tvSolution.append("\n\n🤖 Выполняю: " + move + "...");
            new Thread(() -> {
                boolean ok = executor.execute(move, piece);
                runOnUiThread(() ->
                    tvSolution.append(ok ? "\n✅ Готово!" : "\n❌ Ошибка!"));
            }).start();
        });

        btnBack.setOnClickListener(v -> finish());
    }

    // ═════════════════════════════════════════════════
    //  ОБРАБОТКА ВЫБОРА КАРТИНКИ ИЗ ГАЛЕРЕИ
    // ═════════════════════════════════════════════════
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_PICK_IMAGE && resultCode == Activity.RESULT_OK
                && data != null && data.getData() != null) {
            Uri uri = data.getData();
            tvSolution.setText("📂 Загружаю: " + uri);

            new Thread(() -> {
                try {
                    InputStream stream = getContentResolver().openInputStream(uri);
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    Bitmap bmp = BitmapFactory.decodeStream(stream, null, opts);
                    if (stream != null) stream.close();

                    if (bmp == null) {
                        runOnUiThread(() -> tvSolution.setText("❌ Не удалось декодировать!"));
                        return;
                    }

                    // Сохраняем и анализируем
                    if (loadedBitmap != null && !loadedBitmap.isRecycled()) {
                        loadedBitmap.recycle();
                    }
                    loadedBitmap = bmp;

                    boolean ok = analyzer.analyzeFromBitmap(bmp);

                    runOnUiThread(() -> {
                        if (ok) {
                            Toast.makeText(TestActivity.this,
                                "✅ Загружено: " + bmp.getWidth() + "x" + bmp.getHeight(),
                                Toast.LENGTH_SHORT).show();
                            showResults();
                        } else {
                            tvSolution.setText("❌ Ошибка анализа");
                        }
                    });

                } catch (Exception e) {
                    runOnUiThread(() ->
                        tvSolution.setText("❌ Ошибка загрузки: " + e.getMessage()));
                }
            }).start();
        }
    }

    // ═════════════════════════════════════════════════
    //  ПОКАЗ РЕЗУЛЬТАТОВ
    // ═════════════════════════════════════════════════
    private void showResults() {
        Bitmap bmp = analyzer.getLastBitmap();
        if (bmp != null) {
            Bitmap overlay = ScreenCapture.drawCalibrationOverlay(bmp, cal);
            ivPreview.setImageBitmap(overlay);
        }

        tvBoard.setText(analyzer.getBoard().toAscii());

        StringBuilder pb = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            Piece p = analyzer.getPiece(i);
            pb.append("━ Фигура ").append(i + 1).append(" ━\n");
            if (p.exists) {
                pb.append(p.rows).append("x").append(p.cols)
                  .append(" | ").append(p.blockCount()).append(" блоков\n");
                pb.append(p.toAscii()).append("\n");
            } else {
                pb.append("ПУСТО\n\n");
            }
        }
        tvPieces.setText(pb.toString());

        String source = (loadedBitmap != null) ? "📂 ЗАГРУЖЕНО ИЗ ГАЛЕРЕИ\n\n" : "";
        tvSolution.setText(source + "📋 Лог анализа:\n\n" + analyzer.getAnalysisLog());
        scrollDown();
    }

    private void scrollDown() {
        if (svSolution != null)
            svSolution.post(() -> svSolution.fullScroll(ScrollView.FOCUS_DOWN));
    }

    @Override
    protected void onDestroy() {
        if (loadedBitmap != null && !loadedBitmap.isRecycled()) {
            loadedBitmap.recycle();
        }
        super.onDestroy();
    }
}