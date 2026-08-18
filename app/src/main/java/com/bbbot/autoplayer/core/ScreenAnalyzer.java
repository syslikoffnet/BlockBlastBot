package com.bbbot.autoplayer.core;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.util.Log;

import com.bbbot.autoplayer.util.CalibrationData;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class ScreenAnalyzer {

    private static final String TAG = "ScreenAnalyzer";
    public static final String SCREENSHOT_PATH = "/data/local/tmp/bbbot.png";

    private static final int[][][] SHAPE_LIBRARY = {
        {{1}},
        {{1,1}},{{1,1,1}},{{1,1,1,1}},{{1,1,1,1,1}},
        {{1},{1}},{{1},{1},{1}},{{1},{1},{1},{1}},{{1},{1},{1},{1},{1}},
        {{1,1},{1,1}},
        {{1,1,1},{1,1,1},{1,1,1}},
        {{1,1},{1,0}},{{1,1},{0,1}},{{1,0},{1,1}},{{0,1},{1,1}},
        {{1,0,0},{1,1,1}},{{0,0,1},{1,1,1}},{{1,1,1},{1,0,0}},{{1,1,1},{0,0,1}},
        {{1,1},{1,0},{1,0}},{{1,1},{0,1},{0,1}},{{1,0},{1,0},{1,1}},{{0,1},{0,1},{1,1}},
        {{1,1,1},{0,1,0}},{{0,1,0},{1,1,1}},{{1,0},{1,1},{1,0}},{{0,1},{1,1},{0,1}},
        {{0,1,1},{1,1,0}},{{1,1,0},{0,1,1}},{{1,0},{1,1},{0,1}},{{0,1},{1,1},{1,0}},
        {{1,0,0,0},{1,1,1,1}},{{0,0,0,1},{1,1,1,1}},{{1,1,1,1},{1,0,0,0}},{{1,1,1,1},{0,0,0,1}},
        {{1,1},{1,0},{1,0},{1,0}},{{1,1},{0,1},{0,1},{0,1}},
        {{1,0},{1,0},{1,0},{1,1}},{{0,1},{0,1},{0,1},{1,1}},
        {{1,0,0},{1,0,0},{1,1,1}},{{0,0,1},{0,0,1},{1,1,1}},
        {{1,1,1},{1,0,0},{1,0,0}},{{1,1,1},{0,0,1},{0,0,1}},
        {{1,0,0,0,0},{1,1,1,1,1}},{{0,0,0,0,1},{1,1,1,1,1}},
        {{1,1,1,1,1},{1,0,0,0,0}},{{1,1,1,1,1},{0,0,0,0,1}},
        {{1,1},{1,0},{1,0},{1,0},{1,0}},{{1,1},{0,1},{0,1},{0,1},{0,1}},
        {{1,0},{1,0},{1,0},{1,0},{1,1}},{{0,1},{0,1},{0,1},{0,1},{1,1}},
        {{0,1,0},{1,1,1},{0,1,0}},
        {{1,0},{0,1}},{{0,1},{1,0}},
        {{1,0,0},{0,1,0},{0,0,1}},{{0,0,1},{0,1,0},{1,0,0}},
        {{1,1,1},{0,1,0},{0,1,0}},{{0,1,0},{0,1,0},{1,1,1}},
        {{1,0,0},{1,1,1},{1,0,0}},{{0,0,1},{1,1,1},{0,0,1}},
        {{1,0,1},{1,1,1}},{{1,1,1},{1,0,1}},
        {{1,1},{1,0},{1,1}},{{1,1},{0,1},{1,1}},
        {{1,1,1},{1,1,1}},{{1,1},{1,1},{1,1}},
        {{1,1,1,1},{1,1,1,1}},{{1,1},{1,1},{1,1},{1,1}},
        {{1,1,1,1,1},{1,1,1,1,1}},{{1,1},{1,1},{1,1},{1,1},{1,1}},
    };

    private CalibrationData cal;
    private final BoardState board = new BoardState();
    private final Piece[] pieces = new Piece[]{new Piece(0), new Piece(1), new Piece(2)};
    private Bitmap lastBitmap;
    private final StringBuilder log = new StringBuilder();

    private int[] pixelBuf;
    private int pixelBufW, pixelBufH;

    public ScreenAnalyzer(CalibrationData cal) { this.cal = cal; }
    public void updateCalibration(CalibrationData cal) { this.cal = cal; }
    public BoardState getBoard() { return board; }
    public Piece getPiece(int i) { return pieces[i]; }
    public Bitmap getLastBitmap() { return lastBitmap; }
    public String getAnalysisLog() { return log.toString(); }

    public boolean captureAndAnalyze() {
        Bitmap bmp = takeScreenshot();
        if (bmp == null) { log.setLength(0); L("❌ Скриншот null"); return false; }
        return analyzeFromBitmap(bmp);
    }

    public boolean analyzeFromBitmap(Bitmap bmp) {
        log.setLength(0);
        if (bmp == null) return false;
        if (lastBitmap != null && !lastBitmap.isRecycled() && lastBitmap != bmp)
            lastBitmap.recycle();
        lastBitmap = bmp;
        long t0 = System.currentTimeMillis();
        L("📐 " + bmp.getWidth() + "×" + bmp.getHeight() + " | cellSize=" + cal.cellSize);
        cachePixels(bmp);
        analyzeBoard();
        analyzePieces();
        L("⏱ " + (System.currentTimeMillis() - t0) + " мс");
        return true;
    }

    private void cachePixels(Bitmap bmp) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        if (pixelBuf == null || pixelBuf.length != w * h) {
            pixelBuf = new int[w * h];
            pixelBufW = w;
            pixelBufH = h;
        }
        bmp.getPixels(pixelBuf, 0, w, 0, 0, w, h);
    }

    private int px(int x, int y) {
        if (x < 0 || x >= pixelBufW || y < 0 || y >= pixelBufH) return 0xFF808080;
        return pixelBuf[y * pixelBufW + x];
    }

    private int pxR(int c) { return (c >> 16) & 0xFF; }
    private int pxG(int c) { return (c >> 8)  & 0xFF; }
    private int pxB(int c) { return  c         & 0xFF; }
    private int pxA(int c) { return (c >> 24) & 0xFF; }
    private int luminance(int col) { return (pxR(col) * 299 + pxG(col) * 587 + pxB(col) * 114) / 1000; }
    private boolean inBounds(int x, int y) { return x >= 0 && y >= 0 && x < pixelBufW && y < pixelBufH; }

    // ═══════════════════════════════════════════════════════════════
    //  🎯 АНАЛИЗ ПОЛЯ 8×8 — МАКСИМАЛЬНО ROBUST
    // ═══════════════════════════════════════════════════════════════
    private void analyzeBoard() {
        L("\n📋 ПОЛЕ:");
        int sampleR = Math.max(6, (int)(cal.cellSize * 0.35f));

        float[] stds = new float[64];
        int[] ranges = new int[64];
        int[] avgLums = new int[64];
        float[] contrasts = new float[64];
        int[] edgeStrengths = new int[64];

        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                int idx = r * 8 + c;
                int cx = cal.gridX + c * (cal.cellSize + cal.cellGap) + cal.cellSize / 2;
                int cy = cal.gridY + r * (cal.cellSize + cal.cellGap) + cal.cellSize / 2;
                
                stds[idx] = cellStd(cx, cy, sampleR);
                ranges[idx] = cellLumRange(cx, cy, sampleR);
                avgLums[idx] = cellAvgLuminance(cx, cy, sampleR);
                contrasts[idx] = cellContrast(cx, cy, sampleR);
                edgeStrengths[idx] = cellEdgeStrength(cx, cy, sampleR);
            }
        }

        // Фоновая яркость: медиана углов + медиана всего поля
        int bgSum = 0;
        for (int i : new int[]{0, 7, 56, 63}) bgSum += avgLums[i];
        int bgCorners = bgSum / 4;

        int[] sortedLums = avgLums.clone();
        Arrays.sort(sortedLums);
        int bgMedian = sortedLums[32];
        int bgLum = (bgCorners + bgMedian) / 2;

        L(String.format("BG: corners=%d median=%d final=%d", bgCorners, bgMedian, bgLum));

        // Адаптивные пороги
        float[] sortedStds = stds.clone();
        Arrays.sort(sortedStds);
        float stdMin = sortedStds[5], stdMed = sortedStds[32], stdMax = sortedStds[58];

        int[] sortedRanges = ranges.clone();
        Arrays.sort(sortedRanges);
        int rangeMin = sortedRanges[5], rangeMed = sortedRanges[32], rangeMax = sortedRanges[58];

        float[] sortedContr = contrasts.clone();
        Arrays.sort(sortedContr);
        float contrMin = sortedContr[5], contrMed = sortedContr[32], contrMax = sortedContr[58];

        int[] sortedEdges = edgeStrengths.clone();
        Arrays.sort(sortedEdges);
        int edgeMin = sortedEdges[5], edgeMed = sortedEdges[32], edgeMax = sortedEdges[58];

        // Пороги: середина шкалы
        float stdThr = stdMin + (stdMax - stdMin) * 0.35f;
        int rangeThr = rangeMin + (rangeMax - rangeMin) * 2 / 5;
        int lumDiffThr = 15;
        float contrThr = contrMin + (contrMax - contrMin) * 0.35f;
        int edgeThr = edgeMin + (edgeMax - edgeMin) / 3;

        L(String.format("Пороги: std=%.1f range=%d lumDiff=%d contr=%.1f edge=%d",
                stdThr, rangeThr, lumDiffThr, contrThr, edgeThr));

        int filled = 0;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                int idx = r * 8 + c;
                int lumDiff = Math.abs(avgLums[idx] - bgLum);

                int votes = 0;
                if (stds[idx] > stdThr) votes++;
                if (ranges[idx] > rangeThr) votes++;
                if (lumDiff > lumDiffThr) votes++;
                if (contrasts[idx] > contrThr) votes++;
                if (edgeStrengths[idx] > edgeThr) votes++;

                boolean f = votes >= 2;
                board.cells[r][c] = f ? 1 : 0;
                if (f) filled++;
            }
        }

        // FALLBACK 1: мягче
        if (filled < 2 || filled > 62) {
            L("⚠ Fallback 1");
            filled = 0;
            for (int r = 0; r < 8; r++) {
                for (int c = 0; c < 8; c++) {
                    int idx = r * 8 + c;
                    int lumDiff = Math.abs(avgLums[idx] - bgLum);
                    int votes = 0;
                    if (stds[idx] > stdMed * 0.8f) votes++;
                    if (lumDiff > 18) votes++;
                    if (contrasts[idx] > contrMin * 1.8f) votes++;
                    if (edgeStrengths[idx] > edgeMin * 1.5f) votes++;
                    boolean f = votes >= 2;
                    board.cells[r][c] = f ? 1 : 0;
                    if (f) filled++;
                }
            }
        }

        // FALLBACK 2: совсем мягко
        if (filled < 2 || filled > 62) {
            L("⚠ Fallback 2");
            filled = 0;
            for (int r = 0; r < 8; r++) {
                for (int c = 0; c < 8; c++) {
                    int idx = r * 8 + c;
                    int lumDiff = Math.abs(avgLums[idx] - bgLum);
                    boolean f = lumDiff > 12 || stds[idx] > stdMin * 2 || contrasts[idx] > contrMin;
                    board.cells[r][c] = f ? 1 : 0;
                    if (f) filled++;
                }
            }
        }

        // FALLBACK 3: экстремально мягко
        if (filled < 2 || filled > 62) {
            L("⚠ Fallback 3");
            filled = 0;
            for (int r = 0; r < 8; r++) {
                for (int c = 0; c < 8; c++) {
                    int idx = r * 8 + c;
                    int lumDiff = Math.abs(avgLums[idx] - bgLum);
                    boolean f = lumDiff > 8;
                    board.cells[r][c] = f ? 1 : 0;
                    if (f) filled++;
                }
            }
        }

        L("Занято: " + filled + "/64");
        logGrid(board.cells, 8, 8);
    }

    private float cellStd(int cx, int cy, int radius) {
        int step = Math.max(1, radius / 6);
        long sum = 0, sum2 = 0;
        int cnt = 0;
        for (int y = cy - radius; y <= cy + radius; y += step) {
            for (int x = cx - radius; x <= cx + radius; x += step) {
                if (!inBounds(x, y)) continue;
                int lum = luminance(px(x, y));
                sum += lum;
                sum2 += lum * lum;
                cnt++;
            }
        }
        if (cnt < 2) return 0f;
        float mean = (float) sum / cnt;
        float var = (float) sum2 / cnt - mean * mean;
        return (float) Math.sqrt(Math.max(0f, var));
    }

    private int cellLumRange(int cx, int cy, int radius) {
        int step = Math.max(1, radius / 6);
        int min = 255, max = 0;
        for (int y = cy - radius; y <= cy + radius; y += step) {
            for (int x = cx - radius; x <= cx + radius; x += step) {
                if (!inBounds(x, y)) continue;
                int lum = luminance(px(x, y));
                min = Math.min(min, lum);
                max = Math.max(max, lum);
            }
        }
        return max - min;
    }

    private int cellAvgLuminance(int cx, int cy, int radius) {
        int step = Math.max(1, radius / 6);
        long sum = 0;
        int cnt = 0;
        for (int y = cy - radius; y <= cy + radius; y += step) {
            for (int x = cx - radius; x <= cx + radius; x += step) {
                if (!inBounds(x, y)) continue;
                sum += luminance(px(x, y));
                cnt++;
            }
        }
        return cnt > 0 ? (int) (sum / cnt) : 128;
    }

    private float cellContrast(int cx, int cy, int radius) {
        int step = Math.max(1, radius / 5);
        long sumGrad = 0;
        int cnt = 0;
        for (int y = cy - radius; y < cy + radius; y += step) {
            for (int x = cx - radius; x < cx + radius; x += step) {
                int x2 = x + step, y2 = y + step;
                if (!inBounds(x, y) || !inBounds(x2, y2)) continue;
                int l1 = luminance(px(x, y));
                int l2 = luminance(px(x2, y2));
                sumGrad += Math.abs(l1 - l2);
                cnt++;
            }
        }
        return cnt > 0 ? (float) sumGrad / cnt : 0f;
    }

    private int cellEdgeStrength(int cx, int cy, int radius) {
        int[] edges = new int[8];
        int step = Math.max(1, radius / 4);
        
        // 8 направлений: вверх, вниз, влево, вправо, + диагонали
        int[][] dirs = {{0,-2}, {0,2}, {-2,0}, {2,0}, {-2,-2}, {2,2}, {-2,2}, {2,-2}};
        for (int i = 0; i < 8; i++) {
            int x1 = cx + dirs[i][0] * step;
            int y1 = cy + dirs[i][1] * step;
            if (inBounds(x1, y1) && inBounds(cx, cy)) {
                edges[i] = Math.abs(luminance(px(x1, y1)) - luminance(px(cx, cy)));
            }
        }
        
        Arrays.sort(edges);
        return edges[6];  // Медиана верхних значений
    }

    // ═══════════════════════════════════════════════════════════════
    //  🧩 ФИГУРЫ — МАКСИМАЛЬНО УНИВЕРСАЛЬНЫЙ КОД
    // ═══════════════════════════════════════════════════════════════
    private void analyzePieces() {
        L("\n🧩 ФИГУРЫ:");
        for (int i = 0; i < 3; i++) pieces[i] = new Piece(i);
        int[] cxs = {cal.piece1X, cal.piece2X, cal.piece3X};
        int cy = cal.piecesY;
        int areaW = cal.pieceAreaW > 0 ? cal.pieceAreaW : 400;
        int areaH = cal.pieceAreaH > 0 ? cal.pieceAreaH : 400;
        for (int i = 0; i < 3; i++) {
            L(String.format("\n━━ Слот %d @(%d,%d) ━━", i + 1, cxs[i], cy));
            pieces[i] = analyzePiece(cxs[i], cy, areaW, areaH, i);
        }
    }

    private Piece analyzePiece(int cx, int cy, int areaW, int areaH, int slotIdx) {
        Piece piece = new Piece(slotIdx);
        int x0 = Math.max(0, cx - areaW / 2);
        int y0 = Math.max(0, cy - areaH / 2);
        int x1 = Math.min(pixelBufW - 1, cx + areaW / 2);
        int y1 = Math.min(pixelBufH - 1, cy + areaH / 2);
        
        int w = x1 - x0, h = y1 - y0;
        if (w < 40 || h < 40) {
            L("→ область < 40px");
            return piece;
        }

        int[] bg = getBackgroundColor(x0, y0, x1, y1);
        int colorThr = computeColorThreshold(x0, y0, x1, y1, bg);
        L(String.format("BG=(%d,%d,%d) colorThr=%d", bg[0], bg[1], bg[2], colorThr));

        // Step: оптимальный — ≤ 2 пикселя, чтоб сохранить детали
        int step = Math.max(1, Math.min(2, w / 200));
        int mw = (w + step - 1) / step;
        int mh = (h + step - 1) / step;
        
        if (mw < 8 || mh < 8) {
            L("→ маска слишком маленькая");
            return piece;
        }

        boolean[] rawMask = new boolean[mw * mh];
        int rawCnt = 0;
        
        for (int y = 0; y < mh; y++) {
            for (int x = 0; x < mw; x++) {
                int px = x0 + x * step;
                int py = y0 + y * step;
                int col = px(px, py);
                if (colorDistance(col, bg) > colorThr) {
                    rawMask[y * mw + x] = true;
                    rawCnt++;
                }
            }
        }

        L(String.format("Сырая: %d пиксов", rawCnt));
        if (rawCnt < 40) {
            L("→ ПУСТО");
            return piece;
        }

        // Морфология: 3 итерации
        boolean[] mask = rawMask;
        for (int i = 0; i < 3; i++) {
            mask = morphClose(mask, mw, mh, 1);
        }
        mask = keepLargestComponent(mask, mw, mh);
        int maskCnt = countMask(mask);
        L(String.format("После морфо: %d пиксов", maskCnt));

        if (maskCnt < 40) {
            L("→ ПУСТО");
            return piece;
        }

        // Bbox
        int bx0 = mw, by0 = mh, bx1 = -1, by1 = -1;
        for (int y = 0; y < mh; y++) {
            for (int x = 0; x < mw; x++) {
                if (mask[y * mw + x]) {
                    bx0 = Math.min(bx0, x);
                    bx1 = Math.max(bx1, x);
                    by0 = Math.min(by0, y);
                    by1 = Math.max(by1, y);
                }
            }
        }

        int bw = bx1 - bx0 + 1;
        int bh = by1 - by0 + 1;

        L(String.format("Bbox: %d×%d grid px", bw, bh));

        // Поиск кандидатов: ПОЛНЫЙ ПЕРЕБОР
        List<Candidate> candidates = new ArrayList<>();

        for (int rows = 1; rows <= 5; rows++) {
            for (int cols = 1; cols <= 5; cols++) {
                if (rows * cols > 15) continue;

                // Много пороговых значений
                for (float thr : new float[]{0.20f, 0.30f, 0.40f, 0.50f, 0.60f}) {
                    int[][] grid = binarizeToGrid(mask, mw, mh, bx0, by0, bw, bh, rows, cols, thr);
                    if (grid == null) continue;

                    Candidate cand = scoreCandidate(grid, mask, mw, mh, bx0, by0, bw, bh);
                    if (cand != null) candidates.add(cand);
                }
            }
        }

        if (candidates.isEmpty()) {
            L("⚠ Нет кандидатов, экстремальные пороги");
            for (int rows = 1; rows <= 5; rows++) {
                for (int cols = 1; cols <= 5; cols++) {
                    if (rows * cols > 15) continue;
                    for (float thr : new float[]{0.10f, 0.15f, 0.70f, 0.80f}) {
                        int[][] grid = binarizeToGrid(mask, mw, mh, bx0, by0, bw, bh, rows, cols, thr);
                        if (grid == null) continue;
                        Candidate cand = scoreCandidate(grid, mask, mw, mh, bx0, by0, bw, bh);
                        if (cand != null) candidates.add(cand);
                    }
                }
            }
        }

        if (candidates.isEmpty()) {
            L("→ ПУСТО: нет кандидатов");
            return piece;
        }

        Collections.sort(candidates, (a, b) -> Float.compare(b.score, a.score));

        Candidate best = candidates.get(0);
        L(String.format("🏆 %d×%d score=%.0f", best.rows, best.cols, best.score));

        return buildPiece(best.grid, slotIdx);
    }

    private int[] getBackgroundColor(int x0, int y0, int x1, int y1) {
        int step = Math.max(1, (x1 - x0) / 8);
        int[] rs = new int[20], gs = new int[20], bs = new int[20];
        int idx = 0;
        
        for (int y = y0; y <= y1 && idx < 20; y += step) {
            for (int x = x0; x <= x1 && idx < 20; x += step) {
                int col = px(x, y);
                rs[idx] = pxR(col);
                gs[idx] = pxG(col);
                bs[idx] = pxB(col);
                idx++;
            }
        }
        
        Arrays.sort(rs, 0, idx);
        Arrays.sort(gs, 0, idx);
        Arrays.sort(bs, 0, idx);
        
        return new int[]{rs[idx/2], gs[idx/2], bs[idx/2]};
    }

    private int computeColorThreshold(int x0, int y0, int x1, int y1, int[] bg) {
        int[] dists = new int[30];
        int idx = 0;
        
        int stepX = Math.max(1, (x1 - x0) / 5);
        int stepY = Math.max(1, (y1 - y0) / 5);
        
        for (int y = y0; y <= y1 && idx < 30; y += stepY) {
            for (int x = x0; x <= x1 && idx < 30; x += stepX) {
                dists[idx++] = colorDistance(px(x, y), bg);
            }
        }
        
        Arrays.sort(dists, 0, idx);
        int med = dists[idx * 2 / 3];
        return Math.max(20, med + 15);
    }

    private int colorDistance(int col, int[] bg) {
        int dr = pxR(col) - bg[0];
        int dg = pxG(col) - bg[1];
        int db = pxB(col) - bg[2];
        return (int) Math.sqrt(dr*dr + dg*dg + db*db);
    }

    private int[][] binarizeToGrid(boolean[] mask, int mw, int mh, int bx0, int by0, int bw, int bh, 
                                    int rows, int cols, float thr) {
        int[][] grid = new int[rows][cols];
        float cw = (float) bw / cols;
        float ch = (float) bh / rows;
        int filled = 0;

        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int x1 = (int) (bx0 + c * cw);
                int y1 = (int) (by0 + r * ch);
                int x2 = (int) (bx0 + (c + 1) * cw);
                int y2 = (int) (by0 + (r + 1) * ch);

                int active = 0, total = 0;
                for (int y = y1; y < y2; y++) {
                    for (int x = x1; x < x2; x++) {
                        if (x >= 0 && x < mw && y >= 0 && y < mh) {
                            total++;
                            if (mask[y * mw + x]) active++;
                        }
                    }
                }

                if (total > 0 && (float) active / total >= thr) {
                    grid[r][c] = 1;
                    filled++;
                }
            }
        }

        return filled > 0 ? grid : null;
    }

    private Candidate scoreCandidate(int[][] grid, boolean[] mask, int mw, int mh, int bx0, int by0, int bw, int bh) {
        if (grid == null) return null;

        Candidate c = new Candidate();
        c.rows = grid.length;
        c.cols = grid[0].length;
        c.cells = countOnesInGrid(grid);

        // Purity
        float filledRatio = 0, emptyRatio = 0;
        int filledCnt = 0, emptyCnt = 0;

        for (int r = 0; r < c.rows; r++) {
            for (int col = 0; col < c.cols; col++) {
                float cx = bx0 + (col + 0.5f) * bw / c.cols;
                float cy = by0 + (r + 0.5f) * bh / c.rows;
                int ix = (int) cx, iy = (int) cy;

                if (ix >= 0 && ix < mw && iy >= 0 && iy < mh) {
                    if (grid[r][col] == 1) {
                        filledRatio += mask[iy * mw + ix] ? 1 : 0;
                        filledCnt++;
                    } else {
                        emptyRatio += mask[iy * mw + ix] ? 0 : 1;
                        emptyCnt++;
                    }
                }
            }
        }

        c.purity = (filledCnt > 0 ? filledRatio / filledCnt : 0) - 
                   (emptyCnt > 0 ? (emptyCnt - emptyRatio) / emptyCnt : 0);

        // Библиотека
        int bestDiff = Integer.MAX_VALUE;
        for (int[][] shape : SHAPE_LIBRARY) {
            if (shape.length != c.rows || shape[0].length != c.cols) continue;
            
            int diff = 0;
            for (int r = 0; r < c.rows; r++) {
                for (int cc = 0; cc < c.cols; cc++) {
                    if (shape[r][cc] != grid[r][cc]) diff++;
                }
            }
            
            bestDiff = Math.min(bestDiff, diff);
        }

        // Score
        c.score = c.purity * 300f;
        if (bestDiff == 0) c.score += 250f;
        else if (bestDiff == 1) c.score += 150f;
        else if (bestDiff == 2) c.score += 80f;
        else if (bestDiff <= 4) c.score += 30f;

        if (c.cells >= 1) c.score += 10f;
        if (c.purity > 0.80f) c.score += 100f;
        if (c.purity > 0.90f) c.score += 80f;

        return c;
    }

    private static class Candidate {
        int rows, cols, cells;
        float score, purity;
        int[][] grid;
    }

    private boolean[] keepLargestComponent(boolean[] mask, int mw, int mh) {
        boolean[] visited = new boolean[mw * mh];
        boolean[] largest = new boolean[mw * mh];
        int largestSize = 0;

        for (int sy = 0; sy < mh; sy++) {
            for (int sx = 0; sx < mw; sx++) {
                if (mask[sy * mw + sx] && !visited[sy * mw + sx]) {
                    boolean[] comp = new boolean[mw * mh];
                    int size = bfsComponent(mask, visited, comp, sx, sy, mw, mh);
                    if (size > largestSize) {
                        largest = comp;
                        largestSize = size;
                    }
                }
            }
        }

        return largest;
    }

    private int bfsComponent(boolean[] mask, boolean[] visited, boolean[] comp, int sx, int sy, int mw, int mh) {
        int[] qx = new int[mw * mh];
        int[] qy = new int[mw * mh];
        int head = 0, tail = 0;

        qx[tail] = sx;
        qy[tail] = sy;
        tail++;
        visited[sy * mw + sx] = true;

        while (head < tail) {
            int x = qx[head], y = qy[head];
            head++;
            comp[y * mw + x] = true;

            int[][] dirs = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
            for (int[] d : dirs) {
                int nx = x + d[0], ny = y + d[1];
                if (nx >= 0 && nx < mw && ny >= 0 && ny < mh && mask[ny * mw + nx] && !visited[ny * mw + nx]) {
                    visited[ny * mw + nx] = true;
                    qx[tail] = nx;
                    qy[tail] = ny;
                    tail++;
                }
            }
        }

        return tail;
    }

    private int countMask(boolean[] mask) {
        int n = 0;
        for (boolean b : mask) if (b) n++;
        return n;
    }

    private int countOnesInGrid(int[][] grid) {
        int n = 0;
        for (int[] r : grid) for (int v : r) if (v == 1) n++;
        return n;
    }

    private boolean[] morphClose(boolean[] mask, int mw, int mh, int radius) {
        return erode(dilate(mask, mw, mh, radius), mw, mh, radius);
    }

    private boolean[] dilate(boolean[] mask, int mw, int mh, int radius) {
        boolean[] out = new boolean[mw * mh];
        for (int y = 0; y < mh; y++) {
            for (int x = 0; x < mw; x++) {
                boolean any = false;
                for (int dy = -radius; dy <= radius && !any; dy++) {
                    for (int dx = -radius; dx <= radius && !any; dx++) {
                        int nx = x + dx, ny = y + dy;
                        if (nx >= 0 && nx < mw && ny >= 0 && ny < mh && mask[ny * mw + nx]) {
                            any = true;
                        }
                    }
                }
                out[y * mw + x] = any;
            }
        }
        return out;
    }

    private boolean[] erode(boolean[] mask, int mw, int mh, int radius) {
        boolean[] out = new boolean[mw * mh];
        for (int y = 0; y < mh; y++) {
            for (int x = 0; x < mw; x++) {
                boolean all = true;
                for (int dy = -radius; dy <= radius && all; dy++) {
                    for (int dx = -radius; dx <= radius && all; dx++) {
                        int nx = x + dx, ny = y + dy;
                        if (nx < 0 || nx >= mw || ny < 0 || ny >= mh || !mask[ny * mw + nx]) {
                            all = false;
                        }
                    }
                }
                out[y * mw + x] = all;
            }
        }
        return out;
    }

    private Piece buildPiece(int[][] detected, int slotIdx) {
        Piece p = new Piece(slotIdx);
        if (detected == null || detected.length == 0) return p;

        int rows = detected.length;
        int cols = detected[0].length;

        if (rows > 5) rows = 5;
        if (cols > 5) cols = 5;

        p.shape = new int[5][5];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                p.shape[r][c] = detected[r][c];
            }
        }

        p.rows = rows;
        p.cols = cols;
        p.exists = true;
        L(p.toAscii());
        return p;
    }

    private void logGrid(int[][] g, int r, int c) {
        for (int i = 0; i < r; i++) {
            StringBuilder sb = new StringBuilder("  ");
            for (int j = 0; j < c; j++) sb.append(g[i][j] == 1 ? "█" : "·");
            L(sb.toString());
        }
    }

    private void L(String msg) {
        log.append(msg).append('\n');
        Log.d(TAG, msg);
    }

    private Bitmap takeScreenshot() {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "screencap -p " + SCREENSHOT_PATH});
            p.waitFor();
            Thread.sleep(150);
            File f = new File(SCREENSHOT_PATH);
            if (!f.exists() || f.length() < 1000) return null;
            return BitmapFactory.decodeFile(SCREENSHOT_PATH);
        } catch (Exception e) {
            return null;
        }
    }

    public String getDiagnosticInfo(Bitmap bmp) {
        StringBuilder sb = new StringBuilder();
        if (bmp == null) {
            sb.append("Нет скриншота\n");
        } else {
            sb.append("Экран: ").append(bmp.getWidth()).append("×").append(bmp.getHeight()).append("\n");
        }
        sb.append("Калибровка:\n");
        sb.append(cal == null ? "null" : cal.toString());
        sb.append("\n\nПоследний лог:\n");
        sb.append(getAnalysisLog());
        return sb.toString();
    }
}
