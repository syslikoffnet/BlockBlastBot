package com.bbbot.autoplayer;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.bbbot.autoplayer.core.BoardGeometry;
import com.bbbot.autoplayer.core.BoardGeometryDetector;
import com.bbbot.autoplayer.core.Piece;
import com.bbbot.autoplayer.core.ScreenAnalyzer;
import com.bbbot.autoplayer.util.CalibrationData;
import com.bbbot.autoplayer.util.GameIntegration;
import com.bbbot.autoplayer.util.RootShell;
import com.bbbot.autoplayer.util.ScreenCapture;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Deque;

public class CalibrationOverlayActivity extends AppCompatActivity {

    private static final int HISTORY_LIMIT = 30;
    private static final float MIN_SCALE = 1f, MAX_SCALE = 15f;

    private final ActivityResultLauncher<String> imagePicker = registerForActivityResult(
            new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) loadBitmapFromUri(uri);
            });

    // === UI ===
    private ImageView ivScreen;
    private TextView tvInstruction, tvInfo, tvStatus, tvProgress;
    private TextView tvPieceArea, tvDragLift, tvDragX, tvDragDuration;
    private Button btnCapture, btnLoad, btnReset, btnSave, btnCancel;
    private Button btnUp, btnDown, btnLeft, btnRight;
    private Button btnUndo, btnRedo, btnAutoDetect, btnMore;
    private Button btnValidate, btnToggleAdvanced, btnNudgeStep;
    private final Button[] pointButtons = new Button[7];
    private LinearLayout panelAdvanced;
    private SeekBar seekPieceArea, seekDragLift, seekDragX, seekDragDuration;

    // === Model ===
    private final CalibrationData cal = new CalibrationData();
    private Bitmap screenshot, displayed;

    // Точки: 4 угла поля + 3 центра фигур
    private PointF ptTopLeft, ptTopRight, ptBottomLeft, ptBottomRight;
    private PointF ptPiece1, ptPiece2, ptPiece3;

    private int activePointId = 1; // 1..7
    private PointF draggingPoint = null;
    private State dragStartState;
    private int nudgeStep = 1;
    private boolean lastValidationPassed;
    private float lastValidationConfidence;
    private float autoDetectionConfidence;

    // === Zoom / Pan ===
    private final Matrix imageMatrix = new Matrix();
    private ScaleGestureDetector scaleDetector;
    private float lastTouchX, lastTouchY;
    private float touchDownX, touchDownY;
    private int touchHitPoint;
    private boolean touchMoved;
    private boolean isPanning = false;
    private boolean isScaling = false;

    // === History ===
    private final Deque<State> undoStack = new ArrayDeque<>();
    private final Deque<State> redoStack = new ArrayDeque<>();

    private Vibrator vibrator;

    // ═══════════════════════════════════════════════════════════════
    //  LIFECYCLE
    // ═══════════════════════════════════════════════════════════════
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Marker placement is precise and starts with a countdown; the screen
        // must not time out mid-flow on any Android version.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_calibration_overlay);
        bindViews();
        cal.load(this);
        new Thread(RootShell::init, "CalibrationRootInit").start();
        vibrator = resolveVibrator();
        setupPrecisionControls();
        setupZoomPan();
        setupTouchHandler();
        setupButtons();
        if (savedInstanceState != null) restoreState(savedInstanceState);
        updateUI();
    }

    @Override
    protected void onDestroy() {
        if (screenshot != null && !screenshot.isRecycled()) screenshot.recycle();
        if (displayed != null && !displayed.isRecycled()) displayed.recycle();
        super.onDestroy();
    }

    private void bindViews() {
        ivScreen = findViewById(R.id.ivCalibScreen);
        tvInstruction = findViewById(R.id.tvCalibInstruction);
        tvInfo = findViewById(R.id.tvCalibInfo);
        tvStatus = findViewById(R.id.tvCalibStatus);
        tvProgress = findViewById(R.id.tvCalibProgress);
        tvPieceArea = findViewById(R.id.tvPieceArea);
        tvDragLift = findViewById(R.id.tvDragLift);
        tvDragX = findViewById(R.id.tvDragX);
        tvDragDuration = findViewById(R.id.tvDragDuration);

        btnCapture = findViewById(R.id.btnCalibCapture);
        btnLoad = findViewById(R.id.btnCalibLoad);
        btnReset = findViewById(R.id.btnCalibReset);
        btnSave = findViewById(R.id.btnCalibSave);
        btnCancel = findViewById(R.id.btnCalibCancel);
        btnUp = findViewById(R.id.btnFineUp);
        btnDown = findViewById(R.id.btnFineDown);
        btnLeft = findViewById(R.id.btnFineLeft);
        btnRight = findViewById(R.id.btnFineRight);
        btnUndo = findViewById(R.id.btnCalibUndo);
        btnRedo = findViewById(R.id.btnCalibRedo);
        btnAutoDetect = findViewById(R.id.btnCalibAutoDetect);
        btnMore = findViewById(R.id.btnCalibMore);
        btnValidate = findViewById(R.id.btnCalibValidate);
        btnToggleAdvanced = findViewById(R.id.btnToggleAdvanced);
        btnNudgeStep = findViewById(R.id.btnNudgeStep);
        panelAdvanced = findViewById(R.id.panelAdvanced);

        seekPieceArea = findViewById(R.id.seekPieceArea);
        seekDragLift = findViewById(R.id.seekDragLift);
        seekDragX = findViewById(R.id.seekDragX);
        seekDragDuration = findViewById(R.id.seekDragDuration);

        pointButtons[0] = findViewById(R.id.btnPoint1);
        pointButtons[1] = findViewById(R.id.btnPoint2);
        pointButtons[2] = findViewById(R.id.btnPoint3);
        pointButtons[3] = findViewById(R.id.btnPoint4);
        pointButtons[4] = findViewById(R.id.btnPoint5);
        pointButtons[5] = findViewById(R.id.btnPoint6);
        pointButtons[6] = findViewById(R.id.btnPoint7);
    }

    private void setupPrecisionControls() {
        float cell = Math.max(1f, cal.toBoardGeometry().averageCellSize());

        seekPieceArea.setMax(800);
        seekPieceArea.setProgress(clamp(Math.max(50, cal.pieceAreaW), 0, 800));

        seekDragLift.setMax(45); // 1.0 .. 5.5 cells
        seekDragLift.setProgress(clamp(Math.round((-cal.dragOffsetY / cell - 1f) * 10f), 0, 45));

        seekDragX.setMax(40); // -2.0 .. +2.0 cells
        seekDragX.setProgress(clamp(Math.round(cal.dragOffsetX / cell * 10f) + 20, 0, 40));

        seekDragDuration.setMax(850); // 350 .. 1200 ms
        seekDragDuration.setProgress(clamp(cal.dragDurationMs - 350, 0, 850));

        SeekBar.OnSeekBarChangeListener listener = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                applyPrecisionControls();
                if (fromUser) invalidateValidation();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { hapticTick(); }
        };
        seekPieceArea.setOnSeekBarChangeListener(listener);
        seekDragLift.setOnSeekBarChangeListener(listener);
        seekDragX.setOnSeekBarChangeListener(listener);
        seekDragDuration.setOnSeekBarChangeListener(listener);
        applyPrecisionControls();
    }

    private void syncPrecisionControlsFromCalibration() {
        float cell = Math.max(1f, cal.toBoardGeometry().averageCellSize());
        int area = clamp(Math.max(50, cal.pieceAreaW), 0, 800);
        int lift = clamp(Math.round((-cal.dragOffsetY / cell - 1f) * 10f), 0, 45);
        int horizontal = clamp(Math.round(cal.dragOffsetX / cell * 10f) + 20, 0, 40);
        int duration = clamp(cal.dragDurationMs - 350, 0, 850);
        seekPieceArea.setProgress(area);
        seekDragLift.setProgress(lift);
        seekDragX.setProgress(horizontal);
        seekDragDuration.setProgress(duration);
        applyPrecisionControls();
    }

    private void applyPrecisionControls() {
        int area = Math.max(50, seekPieceArea.getProgress());
        cal.pieceAreaW = area;
        cal.pieceAreaH = area;
        float cell = Math.max(1f, cal.toBoardGeometry().averageCellSize());
        cal.pieceCellSize = Math.max(8, Math.round(cell * 0.48f));
        float liftCells = 1f + seekDragLift.getProgress() / 10f;
        float xCells = (seekDragX.getProgress() - 20) / 10f;
        cal.dragOffsetY = -Math.round(cell * liftCells);
        cal.dragOffsetX = Math.round(cell * xCells);
        cal.dragDurationMs = 350 + seekDragDuration.getProgress();

        tvPieceArea.setText("Зона фигур: " + area + " px · шаг ≈" + cal.pieceCellSize + " px");
        tvDragLift.setText("Подъём над пальцем: " + String.format("%.1f", liftCells) + " клетки");
        tvDragX.setText("Горизонтальная поправка: " + String.format("%+.1f", xCells) + " клетки");
        tvDragDuration.setText("Длительность жеста: " + cal.dragDurationMs + " мс");
        redraw();
    }

    private void setupButtons() {
        btnCapture.setOnClickListener(v -> { hapticTick(); showCaptureDelayMenu(); });
        btnLoad.setOnClickListener(v -> { hapticTick(); showLoadMenu(); });
        btnReset.setOnClickListener(v -> { hapticTick(); confirmReset(); });
        btnSave.setOnClickListener(v -> { hapticTick(); saveCalibration(); });
        btnCancel.setOnClickListener(v -> { hapticTick(); confirmCancel(); });
        btnUp.setOnClickListener(v -> nudge(0, -nudgeStep));
        btnDown.setOnClickListener(v -> nudge(0, nudgeStep));
        btnLeft.setOnClickListener(v -> nudge(-nudgeStep, 0));
        btnRight.setOnClickListener(v -> nudge(nudgeStep, 0));
        btnUp.setOnLongClickListener(v -> { nudge(0, -nudgeStep * 10); return true; });
        btnDown.setOnLongClickListener(v -> { nudge(0, nudgeStep * 10); return true; });
        btnLeft.setOnLongClickListener(v -> { nudge(-nudgeStep * 10, 0); return true; });
        btnRight.setOnLongClickListener(v -> { nudge(nudgeStep * 10, 0); return true; });
        btnUndo.setOnClickListener(v -> { hapticTick(); undo(); invalidateValidation(); });
        btnRedo.setOnClickListener(v -> { hapticTick(); redo(); invalidateValidation(); });
        btnAutoDetect.setOnClickListener(v -> { hapticTick(); autoDetect(); });
        btnMore.setOnClickListener(v -> { hapticTick(); showMoreMenu(); });
        btnValidate.setOnClickListener(v -> { hapticTick(); validateCalibration(); });
        btnToggleAdvanced.setOnClickListener(v -> {
            boolean show = panelAdvanced.getVisibility() != View.VISIBLE;
            panelAdvanced.setVisibility(show ? View.VISIBLE : View.GONE);
            btnToggleAdvanced.setText(show ? "Скрыть" : "Точность");
        });
        btnNudgeStep.setOnClickListener(v -> {
            nudgeStep = nudgeStep == 1 ? 5 : (nudgeStep == 5 ? 10 : 1);
            btnNudgeStep.setText("Шаг " + nudgeStep + " px");
            hapticTick();
        });
        for (int index = 0; index < pointButtons.length; index++) {
            final int pointId = index + 1;
            pointButtons[index].setOnClickListener(v -> selectPoint(pointId));
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  ZOOM & PAN
    // ═══════════════════════════════════════════════════════════════
    private void setupZoomPan() {
        scaleDetector = new ScaleGestureDetector(this,
            new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScaleBegin(ScaleGestureDetector d) { isScaling = true; return true; }
                @Override public void onScaleEnd(ScaleGestureDetector d) { isScaling = false; }
                @Override public boolean onScale(ScaleGestureDetector d) {
                    float factor = d.getScaleFactor();
                    float curScale = getCurrentScale();
                    float newScale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, curScale * factor));
                    factor = newScale / curScale;
                    imageMatrix.postScale(factor, factor, d.getFocusX(), d.getFocusY());
                    clampMatrix();
                    ivScreen.setImageMatrix(imageMatrix);
                    return true;
                }
            });
        ivScreen.getViewTreeObserver().addOnGlobalLayoutListener(this::resetToFit);
    }

    private float getCurrentScale() {
        float[] v = new float[9]; imageMatrix.getValues(v); return v[Matrix.MSCALE_X];
    }

    private void resetToFit() {
        if (displayed == null || ivScreen.getWidth() == 0) return;
        imageMatrix.reset();
        float fit = Math.min((float) ivScreen.getWidth() / displayed.getWidth(),
                             (float) ivScreen.getHeight() / displayed.getHeight());
        imageMatrix.postScale(fit, fit);
        float tx = (ivScreen.getWidth() - displayed.getWidth() * fit) / 2f;
        float ty = (ivScreen.getHeight() - displayed.getHeight() * fit) / 2f;
        imageMatrix.postTranslate(tx, ty);
        ivScreen.setImageMatrix(imageMatrix);
        ivScreen.setScaleType(ImageView.ScaleType.MATRIX);
    }

    private void clampMatrix() {
        if (displayed == null) return;
        float[] v = new float[9]; imageMatrix.getValues(v);
        float scale = v[Matrix.MSCALE_X], tx = v[Matrix.MTRANS_X], ty = v[Matrix.MTRANS_Y];
        float imgW = displayed.getWidth() * scale, imgH = displayed.getHeight() * scale;
        float vw = ivScreen.getWidth(), vh = ivScreen.getHeight();
        float ntx = imgW <= vw ? (vw - imgW) / 2f : Math.max(vw - imgW, Math.min(0, tx));
        float nty = imgH <= vh ? (vh - imgH) / 2f : Math.max(vh - imgH, Math.min(0, ty));
        if (ntx != tx || nty != ty) imageMatrix.postTranslate(ntx - tx, nty - ty);
    }

    private float getFitScale() {
        if (displayed == null || ivScreen.getWidth() == 0) return 1f;
        return Math.min((float) ivScreen.getWidth() / displayed.getWidth(),
                        (float) ivScreen.getHeight() / displayed.getHeight());
    }

    // ═══════════════════════════════════════════════════════════════
    //  TOUCH
    // ═══════════════════════════════════════════════════════════════
    private void setupTouchHandler() {
        ivScreen.setOnTouchListener((v, event) -> {
            if (screenshot == null) return false;
            scaleDetector.onTouchEvent(event);
            if (event.getPointerCount() > 1 || isScaling) {
                draggingPoint = null;
                dragStartState = null;
                isPanning = false;
                return true;
            }
            PointF imagePoint = touchToImage(event.getX(), event.getY());
            switch (event.getAction() & MotionEvent.ACTION_MASK) {
                case MotionEvent.ACTION_DOWN:
                    lastTouchX = touchDownX = event.getX();
                    lastTouchY = touchDownY = event.getY();
                    touchMoved = false;
                    touchHitPoint = imagePoint == null ? 0 : hitTestPoint(imagePoint);
                    if (touchHitPoint > 0) {
                        selectPoint(touchHitPoint);
                        dragStartState = new State(this);
                        draggingPoint = new PointF(imagePoint.x, imagePoint.y);
                        isPanning = false;
                    } else {
                        draggingPoint = null;
                        dragStartState = null;
                        isPanning = getCurrentScale() > getFitScale() * 1.01f;
                    }
                    return true;

                case MotionEvent.ACTION_MOVE:
                    float totalDx = event.getX() - touchDownX;
                    float totalDy = event.getY() - touchDownY;
                    if (Math.abs(totalDx) > 6f || Math.abs(totalDy) > 6f) touchMoved = true;
                    if (draggingPoint != null && imagePoint != null && touchMoved) {
                        draggingPoint = imagePoint;
                        setPointById(activePointId, imagePoint);
                        recalcFromPoints();
                        invalidateValidation();
                        redraw();
                    } else if (isPanning && touchMoved) {
                        float dx = event.getX() - lastTouchX;
                        float dy = event.getY() - lastTouchY;
                        imageMatrix.postTranslate(dx, dy);
                        clampMatrix();
                        ivScreen.setImageMatrix(imageMatrix);
                        lastTouchX = event.getX();
                        lastTouchY = event.getY();
                    }
                    return true;

                case MotionEvent.ACTION_UP:
                    if (draggingPoint != null && touchMoved) {
                        pushHistory(dragStartState);
                        setPointById(activePointId, draggingPoint);
                        recalcFromPoints();
                        applyPrecisionControls();
                        invalidateValidation();
                        hapticSuccess();
                    } else if (!touchMoved && touchHitPoint == 0 && imagePoint != null) {
                        pushHistory();
                        setPointById(activePointId, imagePoint);
                        recalcFromPoints();
                        applyPrecisionControls();
                        invalidateValidation();
                        hapticSuccess();
                        selectNextMissingPoint();
                    }
                    draggingPoint = null;
                    dragStartState = null;
                    isPanning = false;
                    updateUI();
                    redraw();
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    if (dragStartState != null) dragStartState.apply(this);
                    draggingPoint = null;
                    dragStartState = null;
                    isPanning = false;
                    recalcFromPoints();
                    updateUI();
                    redraw();
                    return true;
            }
            return true;
        });
    }

    private int hitTestPoint(PointF click) {
        float tolerance = 50f / Math.max(1f, getCurrentScale() / getFitScale());
        int best = 0; float bestD = tolerance * tolerance;
        for (int s = 1; s <= 7; s++) {
            PointF pt = getPointById(s);
            if (pt == null) continue;
            float dx = pt.x - click.x, dy = pt.y - click.y;
            float d = dx * dx + dy * dy;
            if (d < bestD) { bestD = d; best = s; }
        }
        return best;
    }

    private PointF touchToImage(float touchX, float touchY) {
        if (displayed == null) return null;
        Matrix inv = new Matrix();
        if (!imageMatrix.invert(inv)) return null;
        float[] pts = {touchX, touchY};
        inv.mapPoints(pts);
        if (pts[0] < 0 || pts[1] < 0 || pts[0] >= displayed.getWidth() || pts[1] >= displayed.getHeight())
            return null;
        return new PointF(pts[0], pts[1]);
    }

    // ═══════════════════════════════════════════════════════════════
    //  ЗАГРУЗКА СКРИНА
    // ═══════════════════════════════════════════════════════════════
    private void showLoadMenu() {
        new AlertDialog.Builder(this).setTitle("Откуда загрузить?")
                .setItems(new String[]{"Выбрать изображение", "Вставить изображение из буфера"},
                    (dialog, which) -> {
                        if (which == 0) imagePicker.launch("image/*");
                        else pasteFromClipboard();
                    }).show();
    }

    private void pasteFromClipboard() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) { toast("Буфер пуст"); return; }
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) { toast("Буфер пуст"); return; }
            Uri uri = clip.getItemAt(0).getUri();
            if (uri == null) { toast("В буфере не картинка"); return; }
            loadBitmapFromUri(uri);
        } catch (Exception e) { toast("Ошибка: " + e.getMessage()); }
    }

    private void loadBitmapFromUri(Uri uri) {
        tvInstruction.setText("Загружаю...");
        new Thread(() -> {
            try (InputStream stream = getContentResolver().openInputStream(uri)) {
                if (stream == null) throw new IllegalStateException("Не удалось открыть изображение");
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap bmp = BitmapFactory.decodeStream(stream, null, opts);
                if (bmp == null) {
                    runOnUiThread(() -> toast("Изображение не декодируется"));
                    return;
                }
                runOnUiThread(() -> onBitmapReady(bmp));
            } catch (Exception e) {
                runOnUiThread(() -> tvInstruction.setText("Ошибка загрузки: " + e.getMessage()));
            }
        }, "CalibrationImageLoader").start();
    }

    private void showCaptureDelayMenu() {
        new AlertDialog.Builder(this)
                .setTitle("Захват из Block Blast")
                .setMessage("После выбора откроется игра. Перейдите в Classic 8×8 и не касайтесь экрана до снимка.")
                .setItems(new String[]{"Через 2 секунды", "Через 3 секунды", "Через 5 секунд"},
                        (dialog, which) -> captureFromGame(new int[]{2, 3, 5}[which]))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void captureFromGame(int delaySeconds) {
        if (!GameIntegration.launch(this)) {
            toast("Не удалось открыть официальное приложение Block Blast");
            return;
        }
        tvInstruction.setText("Ждём " + delaySeconds + " с · откройте Classic и не двигайте экран");
        btnCapture.setEnabled(false);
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
                    tvInstruction.setText("Снимок не получен · проверьте root или загрузите PNG");
                    return;
                }
                onBitmapReady(bitmap);
                toast("Снимок готов · вернитесь в BB Bot");
            });
        }, "DelayedGameCapture").start();
    }

    private void onBitmapReady(Bitmap bmp) {
        if (screenshot != null && !screenshot.isRecycled()) screenshot.recycle();
        screenshot = bmp;
        cal.screenW = bmp.getWidth();
        cal.screenH = bmp.getHeight();
        resetPointsOnly();
        undoStack.clear();
        redoStack.clear();
        lastValidationPassed = false;
        lastValidationConfidence = 0f;
        selectPoint(1);
        ivScreen.post(() -> { resetToFit(); redraw(); });
        updateUI();
        toast("✅ " + bmp.getWidth() + "×" + bmp.getHeight());
        ivScreen.postDelayed(this::autoDetect, 300);
    }

    // ═══════════════════════════════════════════════════════════════
    //  UNDO / REDO
    // ═══════════════════════════════════════════════════════════════
    private static class State {
        PointF tl, tr, bl, br, p1, p2, p3;
        State(CalibrationOverlayActivity a) {
            tl = cp(a.ptTopLeft); tr = cp(a.ptTopRight);
            bl = cp(a.ptBottomLeft); br = cp(a.ptBottomRight);
            p1 = cp(a.ptPiece1); p2 = cp(a.ptPiece2); p3 = cp(a.ptPiece3);
        }
        void apply(CalibrationOverlayActivity a) {
            a.ptTopLeft = cp(tl); a.ptTopRight = cp(tr);
            a.ptBottomLeft = cp(bl); a.ptBottomRight = cp(br);
            a.ptPiece1 = cp(p1); a.ptPiece2 = cp(p2); a.ptPiece3 = cp(p3);
        }
        private static PointF cp(PointF p) { return p == null ? null : new PointF(p.x, p.y); }
    }

    private void pushHistory() {
        pushHistory(new State(this));
    }

    private void pushHistory(State state) {
        if (state == null) return;
        undoStack.push(state);
        if (undoStack.size() > HISTORY_LIMIT) undoStack.removeLast();
        redoStack.clear();
        updateUI();
    }

    private void undo() {
        if (undoStack.isEmpty()) { toast("Нечего отменять"); return; }
        redoStack.push(new State(this));
        undoStack.pop().apply(this);
        recalcFromPoints();
        applyPrecisionControls();
        updateUI(); redraw();
    }

    private void redo() {
        if (redoStack.isEmpty()) { toast("Нечего повторять"); return; }
        undoStack.push(new State(this));
        redoStack.pop().apply(this);
        recalcFromPoints();
        applyPrecisionControls();
        updateUI(); redraw();
    }

    // ═══════════════════════════════════════════════════════════════
    //  🎯 РАБОЧАЯ АВТОКАЛИБРОВКА
    //
    //  Ищем арифметическую прогрессию из девяти вертикальных и девяти
    //  горизонтальных границ. Цвет/яркость темы в решении не участвуют.
    //  Кандидат проверяется на квадратность и поддержку обоих внешних краёв.
    // ═══════════════════════════════════════════════════════════════
    private void autoDetect() {
        if (screenshot == null) { toast("Загрузите скрин"); return; }
        setEditingEnabled(false);
        tvInstruction.setText("Ищем периодическую сетку 8×8…");
        final Bitmap bmp = screenshot;

        new Thread(() -> {
            try {
                Rect field = detectField(bmp);
                if (field == null) {
                    runOnUiThread(() -> {
                        setEditingEnabled(true);
                        tvInstruction.setText("Поле не найдено · укажите точки вручную");
                        toast("Автопоиск не прошёл проверку периодичности");
                        updateUI();
                    });
                    return;
                }

                // Позиции фигур — ниже поля, 3 равные части
                int fw = field.width();
                int py = field.bottom + (int)(fw * 0.30f);
                py = Math.min(py, bmp.getHeight() - fw / 10);
                final int pieceY = py;
                final int px1 = field.left + fw / 6;
                final int px2 = field.left + fw / 2;
                final int px3 = field.right - fw / 6;

                runOnUiThread(() -> {
                    setEditingEnabled(true);
                    pushHistory();
                    ptTopLeft     = new PointF(field.left,  field.top);
                    ptTopRight    = new PointF(field.right, field.top);
                    ptBottomLeft  = new PointF(field.left,  field.bottom);
                    ptBottomRight = new PointF(field.right, field.bottom);
                    ptPiece1 = new PointF(px1, pieceY);
                    ptPiece2 = new PointF(px2, pieceY);
                    ptPiece3 = new PointF(px3, pieceY);

                    // Слот занимает примерно треть ширины поля. Пять блоков
                    // должны целиком помещаться в область, иначе крайние клетки
                    // длинной фигуры раньше обрезались.
                    int pa = Math.max(90, Math.min(780, Math.round(fw / 3f * 0.94f)));
                    cal.pieceAreaW = pa;
                    cal.pieceAreaH = pa;
                    seekPieceArea.setProgress(pa);
                    cal.pieceCellSize = Math.max(10, Math.round(fw / 8f * 0.48f));

                    recalcFromPoints();
                    applyPrecisionControls();
                    invalidateValidation();
                    selectPoint(1);
                    updateUI();
                    redraw();
                    toast("Поле " + field.width() + "×" + field.height()
                            + " · confidence " + Math.round(autoDetectionConfidence * 100f) + "%");
                    hapticSuccess();
                });
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                runOnUiThread(() -> {
                    setEditingEnabled(true);
                    toast("Ошибка автопоиска: " + msg);
                    updateUI();
                });
            }
        }).start();
    }

    /**
     * Ищет девять периодических границ сетки по градиентам. Абсолютный цвет
     * фона здесь вообще не используется, поэтому светлая/тёмная тема и оттенок
     * блоков не требуют отдельных порогов.
     */
    private Rect detectField(Bitmap bmp) {
        int width = bmp.getWidth();
        int height = bmp.getHeight();
        int[] pixels = new int[width * height];
        bmp.getPixels(pixels, 0, width, 0, 0, width, height);
        BoardGeometryDetector.Detection detection =
                BoardGeometryDetector.detect(pixels, width, height);
        autoDetectionConfidence = detection.confidence;
        if (!detection.isUsable()) return null;
        BoardGeometry geometry = detection.geometry;
        return new Rect(Math.round(geometry.minX()), Math.round(geometry.minY()),
                Math.round(geometry.maxX()), Math.round(geometry.maxY()));
    }

    private void validateCalibration() {
        if (screenshot == null) {
            toast("Сначала загрузите или сделайте снимок");
            return;
        }
        if (!isFullyValid()) {
            toast("Расставьте все 7 точек");
            return;
        }
        recalcFromPoints();
        applyPrecisionControls();
        btnValidate.setEnabled(false);
        setEditingEnabled(false);
        tvInstruction.setText("Проверяем 64 клетки и три фигуры…");
        Bitmap bitmap = screenshot;
        CalibrationData validationCalibration = cal.copy();
        new Thread(() -> {
            try {
            ScreenAnalyzer analyzer = new ScreenAnalyzer(validationCalibration);
            boolean analyzed = analyzer.analyzeFromBitmap(bitmap);
            int existingPieces = 0;
            StringBuilder piecesReport = new StringBuilder();
            for (int index = 0; index < 3; index++) {
                Piece piece = analyzer.getPiece(index);
                if (piece.exists) existingPieces++;
                piecesReport.append("Фигура ").append(index + 1).append(": ")
                        .append(piece.exists ? piece.signature() : "не найдена")
                        .append(" · ").append(Math.round(piece.confidence * 100f)).append("%\n");
            }
            float confidence = analyzer.getAnalysisConfidence();
            boolean passed = analyzed && analyzer.isReliable() && existingPieces == 3;
            String temporalReport = analyzer.getTemporalFrameCount() >= 2
                    ? Math.round(analyzer.getTemporalStability() * 100f) + "% · "
                    + analyzer.getTemporalFrameCount() + " кадра"
                    : "не измерялась для статичного изображения";
            String report = "Поле: " + Math.round(analyzer.getBoardConfidence() * 100f) + "%\n"
                    + piecesReport
                    + "Стабильность: " + temporalReport + "\n\n"
                    + (passed ? "Все признаки согласованы."
                    : "Нужен кадр с новой тройкой фигур либо ручная проверка точек.\nПричина: "
                    + analyzer.getReliabilityReason());
            runOnUiThread(() -> {
                setEditingEnabled(true);
                btnValidate.setEnabled(true);
                lastValidationPassed = passed;
                lastValidationConfidence = confidence;
                if (passed) {
                    BoardGeometry validatedGeometry = validationCalibration.toBoardGeometry();
                    cal.setBoardCorners(validatedGeometry.topLeftX, validatedGeometry.topLeftY,
                            validatedGeometry.topRightX, validatedGeometry.topRightY,
                            validatedGeometry.bottomLeftX, validatedGeometry.bottomLeftY,
                            validatedGeometry.bottomRightX, validatedGeometry.bottomRightY);
                    cal.piece1X = validationCalibration.piece1X;
                    cal.piece2X = validationCalibration.piece2X;
                    cal.piece3X = validationCalibration.piece3X;
                    cal.piecesY = validationCalibration.piecesY;
                    cal.markValidated(confidence);
                    restoreDotsFromCal();
                    tvInstruction.setText("Проверка пройдена · можно сохранять");
                    hapticSuccess();
                } else {
                    tvInstruction.setText("Проверка не пройдена · исправьте точки или снимок");
                }
                updateUI();
                redraw();
                new AlertDialog.Builder(this)
                        .setTitle(passed ? "Калибровка подтверждена" : "Есть неоднозначность")
                        .setMessage(report)
                        .setPositiveButton("Закрыть", null)
                        .show();
            });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    setEditingEnabled(true);
                    updateUI();
                    new AlertDialog.Builder(this)
                            .setTitle("Ошибка проверки")
                            .setMessage(error.getMessage() == null
                                    ? error.getClass().getSimpleName() : error.getMessage())
                            .setPositiveButton("Закрыть", null)
                            .show();
                });
            }
        }, "CalibrationValidation").start();
    }

    private void invalidateValidation() {
        lastValidationPassed = false;
        lastValidationConfidence = 0f;
    }

    private void setEditingEnabled(boolean enabled) {
        ivScreen.setEnabled(enabled);
        btnCapture.setEnabled(enabled);
        btnLoad.setEnabled(enabled);
        btnAutoDetect.setEnabled(enabled && screenshot != null);
        btnReset.setEnabled(enabled);
        btnMore.setEnabled(enabled);
        btnUndo.setEnabled(enabled && !undoStack.isEmpty());
        btnRedo.setEnabled(enabled && !redoStack.isEmpty());
        btnToggleAdvanced.setEnabled(enabled);
        btnNudgeStep.setEnabled(enabled);
        seekPieceArea.setEnabled(enabled);
        seekDragLift.setEnabled(enabled);
        seekDragX.setEnabled(enabled);
        seekDragDuration.setEnabled(enabled);
        for (Button pointButton : pointButtons) pointButton.setEnabled(enabled);
        btnUp.setEnabled(enabled && getPointById(activePointId) != null);
        btnDown.setEnabled(enabled && getPointById(activePointId) != null);
        btnLeft.setEnabled(enabled && getPointById(activePointId) != null);
        btnRight.setEnabled(enabled && getPointById(activePointId) != null);
        btnSave.setEnabled(enabled && isFullyValid());
    }

    // ═══════════════════════════════════════════════════════════════
    //  МЕНЮ «ЕЩЁ»
    // ═══════════════════════════════════════════════════════════════
    private void showMoreMenu() {
        new AlertDialog.Builder(this).setTitle("Дополнительно")
                .setItems(new String[]{
                        "Экспорт JSON и копирование",
                        "Импорт JSON из буфера",
                        "Сбросить масштаб",
                        "Инструкция"},
                    (dialog, which) -> {
                        if (which == 0) exportCalibration();
                        else if (which == 1) importCalibration();
                        else if (which == 2) { resetToFit(); toast("Масштаб сброшен"); }
                        else showInfo();
                    }).show();
    }

    private void exportCalibration() {
        try {
            JSONObject j = new JSONObject();
            j.put("gridX", cal.gridX); j.put("gridY", cal.gridY);
            j.put("cellSize", cal.cellSize); j.put("cellGap", cal.cellGap);
            BoardGeometry geometry = cal.toBoardGeometry();
            j.put("boardTopLeftX", geometry.topLeftX); j.put("boardTopLeftY", geometry.topLeftY);
            j.put("boardTopRightX", geometry.topRightX); j.put("boardTopRightY", geometry.topRightY);
            j.put("boardBottomLeftX", geometry.bottomLeftX); j.put("boardBottomLeftY", geometry.bottomLeftY);
            j.put("boardBottomRightX", geometry.bottomRightX); j.put("boardBottomRightY", geometry.bottomRightY);
            j.put("piece1X", cal.piece1X); j.put("piece2X", cal.piece2X); j.put("piece3X", cal.piece3X);
            j.put("piecesY", cal.piecesY);
            j.put("screenW", cal.screenW); j.put("screenH", cal.screenH);
            j.put("pieceAreaW", cal.pieceAreaW); j.put("pieceAreaH", cal.pieceAreaH);
            j.put("pieceCellSize", cal.pieceCellSize);
            j.put("dragOffsetX", cal.dragOffsetX); j.put("dragOffsetY", cal.dragOffsetY);
            j.put("dragDurationMs", cal.dragDurationMs);
            j.put("validationConfidence", cal.validationConfidence);
            j.put("calibratedAt", cal.calibratedAt);
            j.put("layoutProfile", cal.layoutProfile);
            String jsonStr = j.toString(2);
            File dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
            if (dir == null) dir = getFilesDir();
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, "bbbot_calibration_" + System.currentTimeMillis() + ".json");
            FileOutputStream fos = new FileOutputStream(out);
            fos.write(jsonStr.getBytes());
            fos.close();
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("bbbot", jsonStr));
            new AlertDialog.Builder(this).setTitle("✅ Экспорт")
                    .setMessage(out.getAbsolutePath() + "\n\nСкопировано в буфер")
                    .setPositiveButton("OK", null).show();
        } catch (Exception e) { toast("Ошибка: " + e.getMessage()); }
    }

    private void importCalibration() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip()) { toast("Скопируйте JSON"); return; }
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) { toast("Буфер пуст"); return; }
        String text = clip.getItemAt(0).getText() == null ? "" : clip.getItemAt(0).getText().toString();
        try {
            JSONObject j = new JSONObject(text);
            pushHistory();
            cal.gridX = j.optInt("gridX", cal.gridX);
            cal.gridY = j.optInt("gridY", cal.gridY);
            cal.cellSize = j.optInt("cellSize", cal.cellSize);
            cal.cellGap = j.optInt("cellGap", cal.cellGap);
            if (j.has("boardTopLeftX") && j.has("boardBottomRightY")) {
                cal.setBoardCorners(
                        (float) j.optDouble("boardTopLeftX", cal.gridX),
                        (float) j.optDouble("boardTopLeftY", cal.gridY),
                        (float) j.optDouble("boardTopRightX", cal.gridX + 8f * cal.cellSize),
                        (float) j.optDouble("boardTopRightY", cal.gridY),
                        (float) j.optDouble("boardBottomLeftX", cal.gridX),
                        (float) j.optDouble("boardBottomLeftY", cal.gridY + 8f * cal.cellSize),
                        (float) j.optDouble("boardBottomRightX", cal.gridX + 8f * cal.cellSize),
                        (float) j.optDouble("boardBottomRightY", cal.gridY + 8f * cal.cellSize));
            } else {
                cal.boardCornersCalibrated = false;
            }
            cal.piece1X = j.optInt("piece1X", cal.piece1X);
            cal.piece2X = j.optInt("piece2X", cal.piece2X);
            cal.piece3X = j.optInt("piece3X", cal.piece3X);
            cal.piecesY = j.optInt("piecesY", cal.piecesY);
            cal.screenW = j.optInt("screenW", cal.screenW);
            cal.screenH = j.optInt("screenH", cal.screenH);
            cal.pieceAreaW = j.optInt("pieceAreaW", cal.pieceAreaW);
            cal.pieceAreaH = j.optInt("pieceAreaH", cal.pieceAreaH);
            cal.pieceCellSize = j.optInt("pieceCellSize", cal.pieceCellSize);
            cal.dragOffsetX = j.optInt("dragOffsetX", cal.dragOffsetX);
            cal.dragOffsetY = j.optInt("dragOffsetY", cal.dragOffsetY);
            cal.dragDurationMs = j.optInt("dragDurationMs", cal.dragDurationMs);
            cal.validationConfidence = (float) j.optDouble("validationConfidence", 0);
            cal.calibratedAt = j.optLong("calibratedAt", 0L);
            cal.layoutProfile = j.optString("layoutProfile", "classic-8x8");
            syncPrecisionControlsFromCalibration();
            restoreDotsFromCal();
            invalidateValidation();
            toast("✅ Импортировано");
            updateUI(); redraw();
        } catch (Exception e) { toast("Битый JSON: " + e.getMessage()); }
    }

    private void restoreDotsFromCal() {
        BoardGeometry g = cal.toBoardGeometry();
        ptTopLeft = new PointF(g.topLeftX, g.topLeftY);
        ptTopRight = new PointF(g.topRightX, g.topRightY);
        ptBottomLeft = new PointF(g.bottomLeftX, g.bottomLeftY);
        ptBottomRight = new PointF(g.bottomRightX, g.bottomRightY);
        ptPiece1 = new PointF(cal.piece1X, cal.piecesY);
        ptPiece2 = new PointF(cal.piece2X, cal.piecesY);
        ptPiece3 = new PointF(cal.piece3X, cal.piecesY);
    }

    private void showInfo() {
        new AlertDialog.Builder(this).setTitle("Точная калибровка")
                .setMessage("1. Используйте неподвижный кадр Classic 8×8 с новой тройкой фигур.\n"
                        + "2. «Найти 8×8» ставит все семь точек автоматически.\n"
                        + "3. Выберите точку в горизонтальном списке и коснитесь точного места.\n"
                        + "4. Перетаскивайте маркер либо используйте стрелки 1/5/10 px.\n"
                        + "5. Двумя пальцами меняется масштаб; пустое место перемещает увеличенный кадр.\n"
                        + "6. В разделе «Точность» настраиваются зона фигур, lift offset и длительность.\n"
                        + "7. Перед сохранением нажмите «Проверить».\n\n" + cal)
                .setPositiveButton("Понятно", null).show();
    }

    // ═══════════════════════════════════════════════════════════════
    //  ТОЧКИ
    // ═══════════════════════════════════════════════════════════════
    private void setPointById(int s, PointF p) {
        PointF c = p == null ? null : new PointF(p.x, p.y);
        switch (s) {
            case 1: ptTopLeft = c; break;
            case 2: ptTopRight = c; break;
            case 3: ptBottomLeft = c; break;
            case 4: ptBottomRight = c; break;
            case 5: ptPiece1 = c; break;
            case 6: ptPiece2 = c; break;
            case 7: ptPiece3 = c; break;
        }
    }

    private PointF getPointById(int s) {
        switch (s) {
            case 1: return ptTopLeft;
            case 2: return ptTopRight;
            case 3: return ptBottomLeft;
            case 4: return ptBottomRight;
            case 5: return ptPiece1;
            case 6: return ptPiece2;
            case 7: return ptPiece3;
        }
        return null;
    }

    private void selectPoint(int pointId) {
        activePointId = clamp(pointId, 1, 7);
        updatePointButtons();
        updateUI();
        redraw();
    }

    private void selectNextMissingPoint() {
        for (int offset = 1; offset <= 7; offset++) {
            int candidate = ((activePointId - 1 + offset) % 7) + 1;
            if (getPointById(candidate) == null) {
                activePointId = candidate;
                updatePointButtons();
                return;
            }
        }
    }

    private void updatePointButtons() {
        int activeColor = getResources().getColor(R.color.accent, getTheme());
        int completeColor = getResources().getColor(R.color.accent_green_soft, getTheme());
        int idleColor = getResources().getColor(R.color.bg_card_high, getTheme());
        int activeText = getResources().getColor(R.color.text_on_accent, getTheme());
        int normalText = getResources().getColor(R.color.text_primary, getTheme());
        for (int index = 0; index < pointButtons.length; index++) {
            boolean active = activePointId == index + 1;
            boolean complete = getPointById(index + 1) != null;
            pointButtons[index].setBackgroundTintList(ColorStateList.valueOf(
                    active ? activeColor : (complete ? completeColor : idleColor)));
            pointButtons[index].setTextColor(active ? activeText : normalText);
            pointButtons[index].setAlpha(complete || active ? 1f : 0.72f);
        }
    }

    private void nudge(int dx, int dy) {
        if (activePointId <= 0) { toast("Выберите точку"); return; }
        PointF point = getPointById(activePointId);
        if (point == null) {
            toast("Сначала коснитесь нужного места на снимке");
            return;
        }
        pushHistory();
        point.x += dx;
        point.y += dy;
        recalcFromPoints();
        applyPrecisionControls();
        invalidateValidation();
        redraw();
        updateUI();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this).setTitle("Сбросить все 7 точек?")
                .setMessage("Настройки точности жеста останутся без изменений.")
                .setPositiveButton("Сбросить", (d, w) -> {
                    pushHistory();
                    resetPointsOnly();
                    invalidateValidation();
                    updateUI();
                    redraw();
                })
                .setNegativeButton("Отмена", null).show();
    }

    private void confirmCancel() {
        if (undoStack.isEmpty()) { finish(); return; }
        new AlertDialog.Builder(this).setTitle("Выйти без сохранения?")
                .setPositiveButton("Выйти", (d, w) -> finish())
                .setNegativeButton("Остаться", null).show();
    }

    private void resetPointsOnly() {
        ptTopLeft = ptTopRight = ptBottomLeft = ptBottomRight = null;
        ptPiece1 = ptPiece2 = ptPiece3 = null;
        activePointId = 1;
    }

    private void recalcFromPoints() {
        if (ptTopLeft == null || ptTopRight == null
                || ptBottomLeft == null || ptBottomRight == null) return;

        // Не схлопываем четыре точки обратно в gridX/gridY/cellSize. Это теряло
        // растяжение и перспективу, а анализатор и свайп получали разные центры.
        cal.setBoardCorners(ptTopLeft.x, ptTopLeft.y,
                ptTopRight.x, ptTopRight.y,
                ptBottomLeft.x, ptBottomLeft.y,
                ptBottomRight.x, ptBottomRight.y);
        int cell = Math.round(cal.toBoardGeometry().averageCellSize());
        cal.pieceCellSize = Math.max(8, Math.round(cell * 0.48f));

        if (ptPiece1 != null) cal.piece1X = Math.round(ptPiece1.x);
        if (ptPiece2 != null) cal.piece2X = Math.round(ptPiece2.x);
        if (ptPiece3 != null) cal.piece3X = Math.round(ptPiece3.x);
        if (ptPiece2 != null) cal.piecesY = Math.round(ptPiece2.y);
        else if (ptPiece1 != null) cal.piecesY = Math.round(ptPiece1.y);
    }

    private void saveCalibration() {
        if (!isFullyValid()) {
            toast("Нужны 4 угла поля и центры всех 3 фигур");
            return;
        }
        recalcFromPoints();
        applyPrecisionControls();
        if (screenshot == null || !cal.toBoardGeometry().isValid(
                screenshot.getWidth(), screenshot.getHeight())) {
            toast("Геометрия поля выходит за границы снимка");
            return;
        }
        if (!lastValidationPassed) {
            new AlertDialog.Builder(this)
                    .setTitle("Калибровка ещё не подтверждена")
                    .setMessage("Рекомендуется распознать поле и все три фигуры до сохранения. "
                            + "Ручное сохранение оставлено для редких тем, но требует теста диагностики.")
                    .setPositiveButton("Проверить", (dialog, which) -> validateCalibration())
                    .setNeutralButton("Сохранить вручную", (dialog, which) -> commitCalibration())
                    .setNegativeButton("Отмена", null)
                    .show();
            return;
        }
        commitCalibration();
    }

    private void commitCalibration() {
        recalcFromPoints();
        applyPrecisionControls();
        cal.markValidated(lastValidationConfidence);
        cal.save(this);
        Toast.makeText(this, "Калибровка сохранена · confidence "
                + Math.round(lastValidationConfidence * 100f) + "%", Toast.LENGTH_LONG).show();
        setResult(Activity.RESULT_OK);
        finish();
    }

    // ═══════════════════════════════════════════════════════════════
    //  RENDERING
    // ═══════════════════════════════════════════════════════════════
    private final Paint pDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pCross = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLabel = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pGrid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pArea = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean paintsInit = false;

    private void initPaints() {
        pDot.setStyle(Paint.Style.FILL);
        pRing.setStyle(Paint.Style.STROKE); pRing.setStrokeWidth(6);
        pCross.setStyle(Paint.Style.STROKE); pCross.setStrokeWidth(3);
        pLabel.setColor(Color.WHITE); pLabel.setTextSize(48);
        pLabel.setShadowLayer(5, 2, 2, Color.BLACK); pLabel.setFakeBoldText(true);
        pGrid.setStyle(Paint.Style.STROKE); pGrid.setStrokeWidth(2);
        pArea.setStyle(Paint.Style.STROKE); pArea.setStrokeWidth(3);
        paintsInit = true;
    }

    private void redraw() {
        if (screenshot == null) return;
        if (!paintsInit) initPaints();

        if (displayed == null || displayed.getWidth() != screenshot.getWidth()
                || displayed.getHeight() != screenshot.getHeight() || displayed.isRecycled()) {
            if (displayed != null && !displayed.isRecycled()) displayed.recycle();
            displayed = screenshot.copy(Bitmap.Config.ARGB_8888, true);
        } else {
            new Canvas(displayed).drawBitmap(screenshot, 0, 0, null);
        }
        Canvas canvas = new Canvas(displayed);

        if (ptTopLeft != null && ptBottomRight != null) drawFieldGrid(canvas);
        if (ptPiece1 != null) drawPieceArea(canvas, ptPiece1);
        if (ptPiece2 != null) drawPieceArea(canvas, ptPiece2);
        if (ptPiece3 != null) drawPieceArea(canvas, ptPiece3);

        drawMarker(canvas, ptTopLeft, colorFor(1), "◤");
        drawMarker(canvas, ptTopRight, colorFor(2), "◥");
        drawMarker(canvas, ptBottomLeft, colorFor(3), "◣");
        drawMarker(canvas, ptBottomRight, colorFor(4), "◢");
        drawMarker(canvas, ptPiece1, colorFor(5), "1");
        drawMarker(canvas, ptPiece2, colorFor(6), "2");
        drawMarker(canvas, ptPiece3, colorFor(7), "3");

        if (draggingPoint != null) drawMagnifier(canvas, draggingPoint);

        ivScreen.setImageBitmap(displayed);
        ivScreen.setImageMatrix(imageMatrix);
    }

    private int colorFor(int s) {
        if (activePointId == s) return Color.YELLOW;
        if (s <= 4) return 0xFFFF3355;
        return 0xFF33FF66;
    }

    private void drawFieldGrid(Canvas c) {
        pGrid.setColor(Color.CYAN);
        pGrid.setAlpha(200);
        pGrid.setStrokeWidth(2);
        float tlx = ptTopLeft.x, tly = ptTopLeft.y;
        float brx = ptBottomRight.x, bry = ptBottomRight.y;
        float trx = ptTopRight != null ? ptTopRight.x : brx;
        float try_ = ptTopRight != null ? ptTopRight.y : tly;
        float blx = ptBottomLeft != null ? ptBottomLeft.x : tlx;
        float bly = ptBottomLeft != null ? ptBottomLeft.y : bry;
        for (int i = 0; i <= 8; i++) {
            float t = i / 8f;
            c.drawLine(tlx + (blx - tlx) * t, tly + (bly - tly) * t,
                       trx + (brx - trx) * t, try_ + (bry - try_) * t, pGrid);
            c.drawLine(tlx + (trx - tlx) * t, tly + (try_ - tly) * t,
                       blx + (brx - blx) * t, bly + (bry - bly) * t, pGrid);
        }
    }

    private void drawMarker(Canvas c, PointF p, int color, String text) {
        if (p == null) return;
        boolean active = (activePointId > 0 && getPointById(activePointId) == p);
        pDot.setColor(color); pRing.setColor(color); pCross.setColor(color);
        c.drawCircle(p.x, p.y, active ? 15 : 10, pDot);
        c.drawCircle(p.x, p.y, active ? 45 : 32, pRing);
        c.drawLine(p.x - 60, p.y, p.x + 60, p.y, pCross);
        c.drawLine(p.x, p.y - 60, p.x, p.y + 60, pCross);
        c.drawText(text, p.x + 50, p.y - 30, pLabel);
    }

    private void drawPieceArea(Canvas c, PointF center) {
        pArea.setColor(Color.YELLOW); pArea.setAlpha(160);
        int hw = cal.pieceAreaW / 2, hh = cal.pieceAreaH / 2;
        c.drawRect(center.x - hw, center.y - hh, center.x + hw, center.y + hh, pArea);
    }

    private void drawMagnifier(Canvas canvas, PointF p) {
        int magSize = 280;
        int magX = p.x < screenshot.getWidth() / 2 ? screenshot.getWidth() - magSize - 20 : 20;
        int magY = p.y < screenshot.getHeight() / 2 ? screenshot.getHeight() - magSize - 20 : 20;
        int cap = 60;
        int srcX = Math.max(0, Math.min(screenshot.getWidth() - cap, (int)(p.x - cap / 2)));
        int srcY = Math.max(0, Math.min(screenshot.getHeight() - cap, (int)(p.y - cap / 2)));
        Rect src = new Rect(srcX, srcY, srcX + cap, srcY + cap);
        Rect dst = new Rect(magX, magY, magX + magSize, magY + magSize);
        Paint bg = new Paint(); bg.setColor(Color.BLACK);
        canvas.drawRect(magX - 8, magY - 8, magX + magSize + 8, magY + magSize + 8, bg);
        canvas.drawBitmap(screenshot, src, dst, null);
        Paint frame = new Paint();
        frame.setColor(Color.YELLOW); frame.setStyle(Paint.Style.STROKE); frame.setStrokeWidth(4);
        canvas.drawRect(magX, magY, magX + magSize, magY + magSize, frame);
        Paint cross = new Paint(); cross.setColor(Color.RED); cross.setStrokeWidth(3);
        int cx = magX + magSize / 2, cy = magY + magSize / 2;
        canvas.drawLine(cx - 30, cy, cx + 30, cy, cross);
        canvas.drawLine(cx, cy - 30, cx, cy + 30, cross);
        canvas.drawCircle(cx, cy, 5, cross);
        Paint text = new Paint();
        text.setColor(Color.WHITE); text.setTextSize(28);
        text.setShadowLayer(3, 1, 1, Color.BLACK);
        canvas.drawText("(" + (int) p.x + "," + (int) p.y + ")", magX, magY + magSize + 35, text);
    }

    // ═══════════════════════════════════════════════════════════════
    //  UI STATE
    // ═══════════════════════════════════════════════════════════════
    private void updateUI() {
        int completed = completedPointCount();
        tvProgress.setText(completed + " из 7 точек · " + pointName(activePointId));

        String instruction;
        if (screenshot == null) {
            instruction = "Загрузите PNG либо сделайте захват из Classic с задержкой";
        } else if (completed == 0) {
            instruction = "Нажмите «Найти 8×8» или выберите точку и коснитесь снимка";
        } else if (!isValidEnough()) {
            instruction = "Выбрана " + pointName(activePointId) + " · коснитесь нужного угла поля";
        } else if (!isFullyValid()) {
            instruction = "Поле готово · укажите центры трёх доступных фигур";
        } else if (lastValidationPassed) {
            instruction = "Проверка пройдена · можно сохранять";
        } else {
            instruction = "Все точки готовы · нажмите «Проверить»";
        }
        tvInstruction.setText(instruction);

        boolean selectedPointExists = activePointId > 0 && getPointById(activePointId) != null;
        btnSave.setEnabled(isFullyValid());
        btnValidate.setEnabled(isFullyValid() && screenshot != null);
        btnUndo.setEnabled(!undoStack.isEmpty());
        btnRedo.setEnabled(!redoStack.isEmpty());
        btnAutoDetect.setEnabled(screenshot != null);
        btnUp.setEnabled(selectedPointExists);
        btnDown.setEnabled(selectedPointExists);
        btnLeft.setEnabled(selectedPointExists);
        btnRight.setEnabled(selectedPointExists);

        if (screenshot == null) {
            tvStatus.setText("Нет снимка");
            tvStatus.setTextColor(getResources().getColor(R.color.status_idle, getTheme()));
        } else if (!isFullyValid()) {
            tvStatus.setText(completed + " / 7");
            tvStatus.setTextColor(getResources().getColor(R.color.status_warn, getTheme()));
        } else if (lastValidationPassed) {
            tvStatus.setText("Проверено " + Math.round(lastValidationConfidence * 100f) + "%");
            tvStatus.setTextColor(getResources().getColor(R.color.status_ok, getTheme()));
        } else {
            tvStatus.setText("Нужна проверка");
            tvStatus.setTextColor(getResources().getColor(R.color.status_warn, getTheme()));
        }

        StringBuilder info = new StringBuilder();
        if (screenshot != null) {
            info.append(screenshot.getWidth()).append('×').append(screenshot.getHeight());
        }
        float zoom = getCurrentScale() / Math.max(0.001f, getFitScale());
        if (zoom > 1.01f) info.append(" · zoom ×").append(String.format("%.1f", zoom));
        if (isValidEnough()) {
            BoardGeometry geometry = cal.toBoardGeometry();
            info.append("\nклетка ≈").append(Math.round(geometry.averageCellWidth()))
                    .append('×').append(Math.round(geometry.averageCellHeight())).append(" px");
        }
        PointF active = getPointById(activePointId);
        if (active != null) {
            info.append("\n#").append(activePointId).append("  ")
                    .append(Math.round(active.x)).append(", ").append(Math.round(active.y));
        }
        tvInfo.setText(info.toString());
        btnSave.setText(lastValidationPassed
                ? "Сохранить · " + Math.round(lastValidationConfidence * 100f) + "%"
                : "Сохранить калибровку");
        updatePointButtons();
    }

    private int completedPointCount() {
        int count = 0;
        for (int point = 1; point <= 7; point++) if (getPointById(point) != null) count++;
        return count;
    }

    private String pointName(int point) {
        switch (point) {
            case 1: return "верхний левый угол";
            case 2: return "верхний правый угол";
            case 3: return "нижний левый угол";
            case 4: return "нижний правый угол";
            case 5: return "центр фигуры 1";
            case 6: return "центр фигуры 2";
            case 7: return "центр фигуры 3";
            default: return "точка";
        }
    }

    private boolean isValidEnough() {
        return ptTopLeft != null && ptTopRight != null
                && ptBottomLeft != null && ptBottomRight != null;
    }

    private boolean isFullyValid() {
        return isValidEnough() && ptPiece1 != null && ptPiece2 != null && ptPiece3 != null;
    }

    // ═══════════════════════════════════════════════════════════════
    //  HAPTIC & TOAST
    // ═══════════════════════════════════════════════════════════════
    @SuppressWarnings("deprecation")
    private Vibrator resolveVibrator() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager manager = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            return manager == null ? null : manager.getDefaultVibrator();
        }
        return (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
    }

    private void hapticTick() { doHaptic(15, VibrationEffect.DEFAULT_AMPLITUDE); }
    private void hapticSuccess() { doHaptic(40, 200); }
    private void doHaptic(int ms, int amp) {
        if (vibrator == null) return;
        try {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, amp));
        } catch (Exception ignored) {}
    }
    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    // ═══════════════════════════════════════════════════════════════
    //  STATE PERSISTENCE
    // ═══════════════════════════════════════════════════════════════
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        savePt(out, "tl", ptTopLeft); savePt(out, "tr", ptTopRight);
        savePt(out, "bl", ptBottomLeft); savePt(out, "br", ptBottomRight);
        savePt(out, "p1", ptPiece1); savePt(out, "p2", ptPiece2); savePt(out, "p3", ptPiece3);
        out.putInt("activePt", activePointId);
        float[] mv = new float[9]; imageMatrix.getValues(mv);
        out.putFloatArray("mat", mv);
    }

    private void restoreState(Bundle in) {
        ptTopLeft = loadPt(in, "tl"); ptTopRight = loadPt(in, "tr");
        ptBottomLeft = loadPt(in, "bl"); ptBottomRight = loadPt(in, "br");
        ptPiece1 = loadPt(in, "p1"); ptPiece2 = loadPt(in, "p2"); ptPiece3 = loadPt(in, "p3");
        activePointId = clamp(in.getInt("activePt", 1), 1, 7);
        float[] mv = in.getFloatArray("mat");
        if (mv != null) imageMatrix.setValues(mv);
    }

    private void savePt(Bundle b, String k, PointF p) {
        if (p == null) return;
        b.putFloat(k + "x", p.x); b.putFloat(k + "y", p.y);
    }
    private PointF loadPt(Bundle b, String k) {
        if (!b.containsKey(k + "x")) return null;
        return new PointF(b.getFloat(k + "x"), b.getFloat(k + "y"));
    }
}