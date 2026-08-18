package com.bbbot.autoplayer;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.*;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.bbbot.autoplayer.util.CalibrationData;
import com.bbbot.autoplayer.util.RootShell;
import com.bbbot.autoplayer.util.ScreenCapture;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Deque;

public class CalibrationOverlayActivity extends AppCompatActivity {

    private static final int REQUEST_PICK_IMAGE = 77, REQUEST_OPEN_FILE = 78;
    private static final int HISTORY_LIMIT = 30;
    private static final float MIN_SCALE = 1f, MAX_SCALE = 15f;

    // === UI ===
    private ImageView ivScreen;
    private TextView tvInstruction, tvInfo, tvStatus, tvPieceArea;
    private Button btnCapture, btnLoad, btnReset, btnSave, btnCancel;
    private Button btnUp, btnDown, btnLeft, btnRight;
    private Button btnUndo, btnRedo, btnAutoDetect, btnMore;
    private SeekBar seekPieceArea;

    // === Model ===
    private final CalibrationData cal = new CalibrationData();
    private Bitmap screenshot, displayed;

    // Точки: 4 угла поля + 3 центра фигур
    private PointF ptTopLeft, ptTopRight, ptBottomLeft, ptBottomRight;
    private PointF ptPiece1, ptPiece2, ptPiece3;

    private int activePointId = -1; // 1..7
    private PointF draggingPoint = null;

    // === Zoom / Pan ===
    private final Matrix imageMatrix = new Matrix();
    private ScaleGestureDetector scaleDetector;
    private float lastTouchX, lastTouchY;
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
        setContentView(R.layout.activity_calibration_overlay);
        bindViews();
        cal.load(this);
        new Thread(RootShell::init).start();
        vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        setupSeekbar();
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
        btnCapture = findViewById(R.id.btnCalibCapture);
        btnLoad = findViewById(R.id.btnCalibLoad);
        btnReset = findViewById(R.id.btnCalibReset);
        btnSave = findViewById(R.id.btnCalibSave);
        btnCancel = findViewById(R.id.btnCalibCancel);
        btnUp = findViewById(R.id.btnFineUp);
        btnDown = findViewById(R.id.btnFineDown);
        btnLeft = findViewById(R.id.btnFineLeft);
        btnRight = findViewById(R.id.btnFineRight);
        seekPieceArea = findViewById(R.id.seekPieceArea);
        tvPieceArea = findViewById(R.id.tvPieceArea);
        btnUndo = findViewById(R.id.btnCalibUndo);
        btnRedo = findViewById(R.id.btnCalibRedo);
        btnAutoDetect = findViewById(R.id.btnCalibAutoDetect);
        btnMore = findViewById(R.id.btnCalibMore);

        // Скрываем всё что связано с хотбаром/слотами
        hideIfExists(R.id.tvHotbarInfo);
        hideIfExists(R.id.btnHotColsPlus);
        hideIfExists(R.id.btnHotColsMinus);
        hideIfExists(R.id.btnHotRowsPlus);
        hideIfExists(R.id.btnHotRowsMinus);
        hideIfExists(R.id.btnHotSlotSwitch);
    }

    private void hideIfExists(int id) {
        View v = findViewById(id);
        if (v != null) v.setVisibility(View.GONE);
    }

    private void setupSeekbar() {
        seekPieceArea.setMax(400);
        int cur = Math.max(50, cal.pieceAreaW);
        seekPieceArea.setProgress(cur);
        tvPieceArea.setText("Зона: " + cur + "px");
        seekPieceArea.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean u) {
                if (p < 50) p = 50;
                cal.pieceAreaW = p; cal.pieceAreaH = p; cal.pieceCellSize = p / 5;
                tvPieceArea.setText("Зона: " + p + "px");
                redraw();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) { hapticTick(); }
        });
    }

    private void setupButtons() {
        btnCapture.setOnClickListener(v -> { hapticTick(); doCapture(); });
        btnLoad.setOnClickListener(v -> { hapticTick(); showLoadMenu(); });
        btnReset.setOnClickListener(v -> { hapticTick(); confirmReset(); });
        btnSave.setOnClickListener(v -> { hapticTick(); saveCalibration(); });
        btnCancel.setOnClickListener(v -> { hapticTick(); confirmCancel(); });
        btnUp.setOnClickListener(v -> nudge(0, -1));
        btnDown.setOnClickListener(v -> nudge(0, 1));
        btnLeft.setOnClickListener(v -> nudge(-1, 0));
        btnRight.setOnClickListener(v -> nudge(1, 0));
        btnUp.setOnLongClickListener(v -> { nudge(0, -10); return true; });
        btnDown.setOnLongClickListener(v -> { nudge(0, 10); return true; });
        btnLeft.setOnLongClickListener(v -> { nudge(-10, 0); return true; });
        btnRight.setOnLongClickListener(v -> { nudge(10, 0); return true; });
        btnUndo.setOnClickListener(v -> { hapticTick(); undo(); });
        btnRedo.setOnClickListener(v -> { hapticTick(); redo(); });
        btnAutoDetect.setOnClickListener(v -> { hapticTick(); autoDetect(); });
        btnMore.setOnClickListener(v -> { hapticTick(); showMoreMenu(); });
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
                isPanning = false;
                return true;
            }
            PointF img = touchToImage(event.getX(), event.getY());
            switch (event.getAction() & MotionEvent.ACTION_MASK) {
                case MotionEvent.ACTION_DOWN:
                    lastTouchX = event.getX(); lastTouchY = event.getY();
                    if (img != null) {
                        int hit = hitTestPoint(img);
                        if (hit > 0) {
                            activePointId = hit;
                            draggingPoint = img;
                            hapticTick();
                            redraw();
                            return true;
                        }
                    }
                    isPanning = getCurrentScale() > getFitScale() * 1.01f;
                    return true;

                case MotionEvent.ACTION_MOVE:
                    if (draggingPoint != null && img != null) {
                        draggingPoint = img;
                        setPointById(activePointId, img);
                        recalcFromPoints();
                        redraw();
                    } else if (isPanning) {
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
                case MotionEvent.ACTION_CANCEL:
                    if (draggingPoint != null) {
                        pushHistory();
                        setPointById(activePointId, draggingPoint);
                        recalcFromPoints();
                        draggingPoint = null;
                        hapticSuccess();
                        updateUI();
                        redraw();
                    }
                    isPanning = false;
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
                .setItems(new String[]{"📷 Из галереи", "📁 Из файла", "📋 Из буфера"},
                    (d, w) -> {
                        if (w == 0) pickFromGallery();
                        else if (w == 1) pickFromFile();
                        else pasteFromClipboard();
                    }).show();
    }

    private void pickFromGallery() {
        Intent i = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        i.setType("image/*");
        try { startActivityForResult(Intent.createChooser(i, "Выберите"), REQUEST_PICK_IMAGE); }
        catch (Exception e) { toast("Ошибка: " + e.getMessage()); }
    }

    private void pickFromFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try { startActivityForResult(i, REQUEST_OPEN_FILE); }
        catch (Exception e) { toast("Ошибка: " + e.getMessage()); }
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

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if ((requestCode == REQUEST_PICK_IMAGE || requestCode == REQUEST_OPEN_FILE)
                && resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
            loadBitmapFromUri(data.getData());
        }
    }

    private void loadBitmapFromUri(Uri uri) {
        tvInstruction.setText("Загружаю...");
        new Thread(() -> {
            try {
                InputStream stream = getContentResolver().openInputStream(uri);
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap bmp = BitmapFactory.decodeStream(stream, null, opts);
                if (stream != null) stream.close();
                if (bmp == null) { runOnUiThread(() -> toast("❌ Не декодируется")); return; }
                runOnUiThread(() -> onBitmapReady(bmp));
            } catch (Exception e) {
                runOnUiThread(() -> tvInstruction.setText("❌ " + e.getMessage()));
            }
        }).start();
    }

    private void doCapture() {
        tvInstruction.setText("Захват...");
        new Thread(() -> {
            try { Thread.sleep(200); } catch (Exception e) {}
            Bitmap bmp = ScreenCapture.capture();
            runOnUiThread(() -> {
                if (bmp == null) { tvInstruction.setText("❌ Root? Иначе — Загрузить"); return; }
                onBitmapReady(bmp);
            });
        }).start();
    }

    private void onBitmapReady(Bitmap bmp) {
        if (screenshot != null && !screenshot.isRecycled()) screenshot.recycle();
        screenshot = bmp;
        cal.screenW = bmp.getWidth();
        cal.screenH = bmp.getHeight();
        resetPointsOnly();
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
        undoStack.push(new State(this));
        if (undoStack.size() > HISTORY_LIMIT) undoStack.removeLast();
        redoStack.clear();
        updateUI();
    }

    private void undo() {
        if (undoStack.isEmpty()) { toast("Нечего отменять"); return; }
        redoStack.push(new State(this));
        undoStack.pop().apply(this);
        recalcFromPoints();
        updateUI(); redraw();
    }

    private void redo() {
        if (redoStack.isEmpty()) { toast("Нечего повторять"); return; }
        undoStack.push(new State(this));
        redoStack.pop().apply(this);
        recalcFromPoints();
        updateUI(); redraw();
    }

    // ═══════════════════════════════════════════════════════════════
    //  🎯 РАБОЧАЯ АВТОКАЛИБРОВКА
    //
    //  Стратегия — простая и надёжная:
    //  1. Берём весь bitmap в массив (быстро)
    //  2. Определяем фон как медиану углов
    //  3. По оси Y: находим ВЕРХНЮЮ и НИЖНЮЮ границу поля
    //     (строки где много пикселей != фон)
    //  4. По оси X: аналогично внутри найденной вертикальной полосы
    //  5. Обрезаем зону хотбара: если высота > ширины *1.15,
    //     то поле квадратное = ширина, а низ = поле+ширина
    //  6. Snap-to-edge: каждый край уточняем по градиенту (±30px)
    //  7. Центры фигур — 3 равномерные позиции ниже поля
    // ═══════════════════════════════════════════════════════════════
    private void autoDetect() {
        if (screenshot == null) { toast("Загрузите скрин"); return; }
        tvInstruction.setText("🔍 Ищу поле...");
        final Bitmap bmp = screenshot;

        new Thread(() -> {
            try {
                Rect field = detectField(bmp);
                if (field == null) {
                    runOnUiThread(() -> {
                        tvInstruction.setText("❌ Не нашёл поле — правьте вручную");
                        toast("❌ Автодетект не сработал");
                    });
                    return;
                }

                // Позиции фигур — ниже поля, 3 равные части
                int fw = field.width();
                int py = field.bottom + (int)(fw * 0.28f);
                py = Math.min(py, bmp.getHeight() - fw / 6);
                final int pieceY = py;
                final int px1 = field.left + fw / 6;
                final int px2 = field.left + fw / 2;
                final int px3 = field.right - fw / 6;

                runOnUiThread(() -> {
                    pushHistory();
                    ptTopLeft     = new PointF(field.left,  field.top);
                    ptTopRight    = new PointF(field.right, field.top);
                    ptBottomLeft  = new PointF(field.left,  field.bottom);
                    ptBottomRight = new PointF(field.right, field.bottom);
                    ptPiece1 = new PointF(px1, pieceY);
                    ptPiece2 = new PointF(px2, pieceY);
                    ptPiece3 = new PointF(px3, pieceY);

                    // Автоподбор pieceAreaW
                    int pa = Math.max(80, Math.min(300, fw / 4));
                    cal.pieceAreaW = pa; cal.pieceAreaH = pa;
                    cal.pieceCellSize = pa / 5;
                    seekPieceArea.setProgress(pa);

                    recalcFromPoints();
                    updateUI();
                    redraw();
                    toast("✨ Поле " + field.width() + "×" + field.height()
                            + " клетка " + (field.width() / 8) + "px");
                    hapticSuccess();
                });
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                runOnUiThread(() -> toast("❌ " + msg));
            }
        }).start();
    }

    /**
     * Ядро детекции. Возвращает bounding-box поля 8×8.
     */
    private Rect detectField(Bitmap bmp) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] pixels = new int[w * h];
        bmp.getPixels(pixels, 0, w, 0, 0, w, h);

        // Фон — медиана 4 углов
        int bg = medianCornerColor(pixels, w, h);

        // Проекции: количество пикселей отличающихся от фона
        // Работаем с шагом чтобы было быстро
        int step = Math.max(2, w / 500);
        int[] projY = new int[h];
        int[] projX = new int[w];

        int marginY = h / 20;
        int marginX = w / 40;

        for (int y = marginY; y < h - marginY; y += step) {
            for (int x = marginX; x < w - marginX; x += step) {
                int c = pixels[y * w + x];
                if (colorDist(c, bg) > 45) {
                    projY[y]++;
                    projX[x]++;
                }
            }
        }

        // Ищем границы по Y (порог = 20% от максимума)
        int maxY = 0; for (int v : projY) if (v > maxY) maxY = v;
        if (maxY < 5) return null;
        int thY = Math.max(3, maxY / 5);

        int y0 = -1, y1 = -1;
        for (int y = marginY; y < h - marginY; y++) if (projY[y] > thY) { y0 = y; break; }
        for (int y = h - marginY - 1; y >= marginY; y--) if (projY[y] > thY) { y1 = y; break; }
        if (y0 < 0 || y1 - y0 < h / 10) return null;

        // Ищем границы по X, в пределах найденной Y-полосы
        int[] projXin = new int[w];
        for (int y = y0; y <= y1; y += step) {
            for (int x = marginX; x < w - marginX; x += step) {
                int c = pixels[y * w + x];
                if (colorDist(c, bg) > 45) projXin[x]++;
            }
        }
        int maxX = 0; for (int v : projXin) if (v > maxX) maxX = v;
        if (maxX < 5) return null;
        int thX = Math.max(3, maxX / 5);

        int x0 = -1, x1 = -1;
        for (int x = marginX; x < w - marginX; x++) if (projXin[x] > thX) { x0 = x; break; }
        for (int x = w - marginX - 1; x >= marginX; x--) if (projXin[x] > thX) { x1 = x; break; }
        if (x0 < 0 || x1 - x0 < w / 5) return null;

        int fieldW = x1 - x0;
        int fieldH = y1 - y0;

        // Обрезаем хотбар: если высота больше ширины (значит поле+хотбар),
        // то поле квадратное = ширина
        int refinedY1;
        if (fieldH > fieldW * 1.15f) {
            refinedY1 = y0 + fieldW;
        } else {
            refinedY1 = y1;
        }

        // Snap каждого края по градиенту (±30 px)
        int refTop    = refineHEdge(pixels, w, h, x0, x1, y0, 30);
        int refBottom = refineHEdge(pixels, w, h, x0, x1, refinedY1, 30);
        int refLeft   = refineVEdge(pixels, w, h, refTop, refBottom, x0, 30);
        int refRight  = refineVEdge(pixels, w, h, refTop, refBottom, x1, 30);

        // Гарантируем квадрат: берём мин.сторону, центрируем
        int W = refRight - refLeft;
        int H = refBottom - refTop;
        int side = Math.min(W, H);
        if (side < 100) return null;
        int cx = (refLeft + refRight) / 2;
        int cy = (refTop + refBottom) / 2;

        return new Rect(cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2);
    }

    /** Медиана цвета углов bitmap. */
    private int medianCornerColor(int[] pixels, int w, int h) {
        int[] corners = new int[9];
        corners[0] = pixels[5 * w + 5];
        corners[1] = pixels[5 * w + (w - 6)];
        corners[2] = pixels[(h - 6) * w + 5];
        corners[3] = pixels[(h - 6) * w + (w - 6)];
        corners[4] = pixels[10 * w + w / 2];
        corners[5] = pixels[(h - 11) * w + w / 2];
        corners[6] = pixels[(h / 2) * w + 10];
        corners[7] = pixels[(h / 2) * w + (w - 11)];
        corners[8] = corners[0];

        int[] rs = new int[9], gs = new int[9], bs = new int[9];
        for (int i = 0; i < 9; i++) {
            rs[i] = Color.red(corners[i]);
            gs[i] = Color.green(corners[i]);
            bs[i] = Color.blue(corners[i]);
        }
        java.util.Arrays.sort(rs);
        java.util.Arrays.sort(gs);
        java.util.Arrays.sort(bs);
        return Color.rgb(rs[4], gs[4], bs[4]);
    }

    /** Уточняет горизонтальный край (top/bottom). */
    private int refineHEdge(int[] pixels, int w, int h, int x0, int x1, int seedY, int radius) {
        int y0 = Math.max(1, seedY - radius);
        int y1 = Math.min(h - 2, seedY + radius);
        int bestY = seedY;
        double bestGrad = -1;
        int cx = (x0 + x1) / 2;
        int spanX = Math.min(80, (x1 - x0) / 2);

        for (int y = y0; y <= y1; y++) {
            double g = 0;
            for (int dx = -spanX; dx <= spanX; dx += 4) {
                int xx = Math.max(0, Math.min(w - 1, cx + dx));
                int c1 = pixels[(y - 1) * w + xx];
                int c2 = pixels[(y + 1) * w + xx];
                g += colorDist(c1, c2);
            }
            if (g > bestGrad) { bestGrad = g; bestY = y; }
        }
        return bestY;
    }

    /** Уточняет вертикальный край (left/right). */
    private int refineVEdge(int[] pixels, int w, int h, int yTop, int yBot, int seedX, int radius) {
        int x0 = Math.max(1, seedX - radius);
        int x1 = Math.min(w - 2, seedX + radius);
        int bestX = seedX;
        double bestGrad = -1;
        int cy = (yTop + yBot) / 2;
        int spanY = Math.min(80, (yBot - yTop) / 2);

        for (int x = x0; x <= x1; x++) {
            double g = 0;
            for (int dy = -spanY; dy <= spanY; dy += 4) {
                int yy = Math.max(0, Math.min(h - 1, cy + dy));
                int c1 = pixels[yy * w + (x - 1)];
                int c2 = pixels[yy * w + (x + 1)];
                g += colorDist(c1, c2);
            }
            if (g > bestGrad) { bestGrad = g; bestX = x; }
        }
        return bestX;
    }

    private int colorDist(int c1, int c2) {
        int dr = Color.red(c1) - Color.red(c2);
        int dg = Color.green(c1) - Color.green(c2);
        int db = Color.blue(c1) - Color.blue(c2);
        return (int) Math.sqrt(dr * dr + dg * dg + db * db);
    }

    // ═══════════════════════════════════════════════════════════════
    //  МЕНЮ «ЕЩЁ»
    // ═══════════════════════════════════════════════════════════════
    private void showMoreMenu() {
        new AlertDialog.Builder(this).setTitle("Дополнительно")
                .setItems(new String[]{
                        "📤 Экспорт JSON",
                        "📥 Импорт JSON",
                        "🔄 Сброс зума",
                        "ℹ️ Инфо"},
                    (d, w) -> {
                        if (w == 0) exportCalibration();
                        else if (w == 1) importCalibration();
                        else if (w == 2) { resetToFit(); toast("Зум сброшен"); }
                        else showInfo();
                    }).show();
    }

    private void exportCalibration() {
        try {
            JSONObject j = new JSONObject();
            j.put("gridX", cal.gridX); j.put("gridY", cal.gridY);
            j.put("cellSize", cal.cellSize); j.put("cellGap", cal.cellGap);
            j.put("piece1X", cal.piece1X); j.put("piece2X", cal.piece2X); j.put("piece3X", cal.piece3X);
            j.put("piecesY", cal.piecesY);
            j.put("screenW", cal.screenW); j.put("screenH", cal.screenH);
            j.put("pieceAreaW", cal.pieceAreaW); j.put("pieceAreaH", cal.pieceAreaH);
            j.put("pieceCellSize", cal.pieceCellSize); j.put("dragOffsetY", cal.dragOffsetY);
            String jsonStr = j.toString(2);
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "bbbot");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, "calib_" + System.currentTimeMillis() + ".json");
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
            cal.piece1X = j.optInt("piece1X", cal.piece1X);
            cal.piece2X = j.optInt("piece2X", cal.piece2X);
            cal.piece3X = j.optInt("piece3X", cal.piece3X);
            cal.piecesY = j.optInt("piecesY", cal.piecesY);
            cal.screenW = j.optInt("screenW", cal.screenW);
            cal.screenH = j.optInt("screenH", cal.screenH);
            cal.pieceAreaW = j.optInt("pieceAreaW", cal.pieceAreaW);
            cal.pieceAreaH = j.optInt("pieceAreaH", cal.pieceAreaH);
            cal.pieceCellSize = j.optInt("pieceCellSize", cal.pieceCellSize);
            cal.dragOffsetY = j.optInt("dragOffsetY", cal.dragOffsetY);
            seekPieceArea.setProgress(cal.pieceAreaW);
            restoreDotsFromCal();
            toast("✅ Импортировано");
            updateUI(); redraw();
        } catch (Exception e) { toast("Битый JSON: " + e.getMessage()); }
    }

    private void restoreDotsFromCal() {
        int s = 8 * cal.cellSize;
        ptTopLeft = new PointF(cal.gridX, cal.gridY);
        ptTopRight = new PointF(cal.gridX + s, cal.gridY);
        ptBottomLeft = new PointF(cal.gridX, cal.gridY + s);
        ptBottomRight = new PointF(cal.gridX + s, cal.gridY + s);
        ptPiece1 = new PointF(cal.piece1X, cal.piecesY);
        ptPiece2 = new PointF(cal.piece2X, cal.piecesY);
        ptPiece3 = new PointF(cal.piece3X, cal.piecesY);
    }

    private void showInfo() {
        new AlertDialog.Builder(this).setTitle("ℹ️ Как пользоваться")
                .setMessage("1. Загрузите скриншот (📂) или захватите (📸)\n" +
                        "2. Автодетект запустится сам — или нажмите ✨\n" +
                        "3. Если точки стоят криво:\n" +
                        "   • Тап по точке — активна\n" +
                        "   • Тяни пальцем — двигай\n" +
                        "   • Стрелки ⬅⬆⬇➡ — по 1 px\n" +
                        "   • Long-press стрелок — по 10 px\n" +
                        "4. 🤏 Зум двумя пальцами\n" +
                        "5. Сохранить 💾\n\n" + cal.toString())
                .setPositiveButton("OK", null).show();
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

    private void nudge(int dx, int dy) {
        if (activePointId <= 0) { toast("Тап на точку для активации"); return; }
        PointF pt = getPointById(activePointId);
        if (pt == null) return;
        pushHistory();
        pt.x += dx; pt.y += dy;
        recalcFromPoints();
        redraw(); updateUI();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this).setTitle("Сбросить все точки?")
                .setPositiveButton("Да", (d, w) -> { pushHistory(); resetPointsOnly(); updateUI(); redraw(); })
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
        activePointId = -1;
    }

    private void recalcFromPoints() {
        if (ptTopLeft == null || ptBottomRight == null) return;
        float topX = ptTopLeft.x, topY = ptTopLeft.y;
        float botX = ptBottomRight.x, botY = ptBottomRight.y;
        if (ptTopRight != null && ptBottomLeft != null) {
            topX = Math.min(ptTopLeft.x, ptBottomLeft.x);
            topY = Math.min(ptTopLeft.y, ptTopRight.y);
            botX = Math.max(ptTopRight.x, ptBottomRight.x);
            botY = Math.max(ptBottomLeft.y, ptBottomRight.y);
        }
        int cellW = Math.round((botX - topX) / 8f);
        int cellH = Math.round((botY - topY) / 8f);
        int cs = (cellW + cellH) / 2;
        cal.gridX = Math.round(topX);
        cal.gridY = Math.round(topY);
        cal.cellSize = cs;
        cal.cellGap = 0;
        if (ptPiece1 != null) cal.piece1X = Math.round(ptPiece1.x);
        if (ptPiece2 != null) cal.piece2X = Math.round(ptPiece2.x);
        if (ptPiece3 != null) cal.piece3X = Math.round(ptPiece3.x);
        if (ptPiece2 != null) cal.piecesY = Math.round(ptPiece2.y);
        else if (ptPiece1 != null) cal.piecesY = Math.round(ptPiece1.y);
        cal.dragOffsetY = -cs * 3;
    }

    private void saveCalibration() {
        if (!isValidEnough()) { toast("Нужны 4 угла поля!"); return; }
        recalcFromPoints();
        cal.save(this);
        Toast.makeText(this, "✅ Сохранено!\n" + cal, Toast.LENGTH_LONG).show();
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
        String instr;
        if (screenshot == null) instr = "1. 📸 Захватите или 📂 загрузите скриншот";
        else if (!isValidEnough()) instr = "2. Нажмите ✨ или расставьте 4 угла поля";
        else if (activePointId > 0) instr = "🎯 Точка #" + activePointId + " активна — тяни или ⬅⬆⬇➡";
        else instr = "✅ Готово. Тап по точке — правка. 💾 Сохранить.";
        tvInstruction.setText(instr);

        btnSave.setEnabled(isValidEnough());
        btnUndo.setEnabled(!undoStack.isEmpty());
        btnRedo.setEnabled(!redoStack.isEmpty());
        btnAutoDetect.setEnabled(screenshot != null);
        btnUp.setEnabled(activePointId > 0);
        btnDown.setEnabled(activePointId > 0);
        btnLeft.setEnabled(activePointId > 0);
        btnRight.setEnabled(activePointId > 0);

        if (screenshot == null) { tvStatus.setText("⚪ Нет скрина"); tvStatus.setTextColor(Color.GRAY); }
        else if (!isValidEnough()) { tvStatus.setText("🟠 Жми ✨"); tvStatus.setTextColor(0xFFFF9800); }
        else if (isFullyValid()) { tvStatus.setText("🟢 Готово"); tvStatus.setTextColor(0xFF4CAF50); }
        else { tvStatus.setText("🟡 Норм"); tvStatus.setTextColor(Color.YELLOW); }

        StringBuilder info = new StringBuilder();
        if (screenshot != null) info.append("📐 ").append(screenshot.getWidth())
                .append("×").append(screenshot.getHeight()).append("  ");
        float zoom = getCurrentScale() / Math.max(0.001f, getFitScale());
        if (zoom > 1.01f) info.append("🔍 ×").append(String.format("%.1f", zoom));
        info.append("\n");
        if (ptTopLeft != null && ptBottomRight != null) {
            int cw = Math.round((ptBottomRight.x - ptTopLeft.x) / 8);
            int ch = Math.round((ptBottomRight.y - ptTopLeft.y) / 8);
            info.append("Клетка: ").append(cw).append("×").append(ch).append("px");
            if (Math.abs(cw - ch) > cw * 0.15) info.append(" ⚠");
            info.append("\n");
        }
        if (activePointId > 0) info.append("Активна: #").append(activePointId);
        tvInfo.setText(info.toString());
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
    private void hapticTick() { doHaptic(15, VibrationEffect.DEFAULT_AMPLITUDE); }
    private void hapticSuccess() { doHaptic(40, 200); }
    private void doHaptic(int ms, int amp) {
        if (vibrator == null) return;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26)
                vibrator.vibrate(VibrationEffect.createOneShot(ms, amp));
            else vibrator.vibrate(ms);
        } catch (Exception ignored) {}
    }
    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }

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
        activePointId = in.getInt("activePt", -1);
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