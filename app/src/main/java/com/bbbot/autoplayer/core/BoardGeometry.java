package com.bbbot.autoplayer.core;

/**
 * Геометрия поля 8x8 в координатах скриншота.
 *
 * <p>В отличие от старой модели {@code gridX/gridY/cellSize}, хранит все четыре
 * угла. Координаты внутри поля вычисляются билинейной интерполяцией. Поэтому
 * одна и та же геометрия используется и распознаванием, и вводом жеста, даже
 * если скриншот слегка растянут, повёрнут или снят с перспективой.</p>
 */
public final class BoardGeometry {
    public static final int SIZE = 8;

    public final float topLeftX;
    public final float topLeftY;
    public final float topRightX;
    public final float topRightY;
    public final float bottomLeftX;
    public final float bottomLeftY;
    public final float bottomRightX;
    public final float bottomRightY;

    public BoardGeometry(float topLeftX, float topLeftY,
                         float topRightX, float topRightY,
                         float bottomLeftX, float bottomLeftY,
                         float bottomRightX, float bottomRightY) {
        this.topLeftX = topLeftX;
        this.topLeftY = topLeftY;
        this.topRightX = topRightX;
        this.topRightY = topRightY;
        this.bottomLeftX = bottomLeftX;
        this.bottomLeftY = bottomLeftY;
        this.bottomRightX = bottomRightX;
        this.bottomRightY = bottomRightY;
    }

    /** X точки поля, где row/col задаются в клеточных координатах 0..8. */
    public float mapX(float row, float col) {
        float u = col / SIZE;
        float v = row / SIZE;
        float top = lerp(topLeftX, topRightX, u);
        float bottom = lerp(bottomLeftX, bottomRightX, u);
        return lerp(top, bottom, v);
    }

    /** Y точки поля, где row/col задаются в клеточных координатах 0..8. */
    public float mapY(float row, float col) {
        float u = col / SIZE;
        float v = row / SIZE;
        float top = lerp(topLeftY, topRightY, u);
        float bottom = lerp(bottomLeftY, bottomRightY, u);
        return lerp(top, bottom, v);
    }

    public float cellCenterX(int row, int col) {
        return mapX(row + 0.5f, col + 0.5f);
    }

    public float cellCenterY(int row, int col) {
        return mapY(row + 0.5f, col + 0.5f);
    }

    public float averageCellWidth() {
        float top = distance(topLeftX, topLeftY, topRightX, topRightY);
        float bottom = distance(bottomLeftX, bottomLeftY, bottomRightX, bottomRightY);
        return (top + bottom) / (2f * SIZE);
    }

    public float averageCellHeight() {
        float left = distance(topLeftX, topLeftY, bottomLeftX, bottomLeftY);
        float right = distance(topRightX, topRightY, bottomRightX, bottomRightY);
        return (left + right) / (2f * SIZE);
    }

    public float averageCellSize() {
        return (averageCellWidth() + averageCellHeight()) * 0.5f;
    }

    public float centerX() {
        return mapX(4f, 4f);
    }

    public float centerY() {
        return mapY(4f, 4f);
    }

    public boolean isValid(int imageWidth, int imageHeight) {
        if (!finite(topLeftX) || !finite(topLeftY)
                || !finite(topRightX) || !finite(topRightY)
                || !finite(bottomLeftX) || !finite(bottomLeftY)
                || !finite(bottomRightX) || !finite(bottomRightY)) {
            return false;
        }
        float cw = averageCellWidth();
        float ch = averageCellHeight();
        if (cw < 6f || ch < 6f || cw / ch < 0.55f || cw / ch > 1.8f) {
            return false;
        }
        float margin = Math.max(cw, ch) * 0.35f;
        return minX() >= -margin && minY() >= -margin
                && maxX() < imageWidth + margin && maxY() < imageHeight + margin;
    }

    public float minX() {
        return Math.min(Math.min(topLeftX, topRightX), Math.min(bottomLeftX, bottomRightX));
    }

    public float maxX() {
        return Math.max(Math.max(topLeftX, topRightX), Math.max(bottomLeftX, bottomRightX));
    }

    public float minY() {
        return Math.min(Math.min(topLeftY, topRightY), Math.min(bottomLeftY, bottomRightY));
    }

    public float maxY() {
        return Math.max(Math.max(topLeftY, topRightY), Math.max(bottomLeftY, bottomRightY));
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float distance(float x1, float y1, float x2, float y2) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static boolean finite(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value);
    }

    @Override
    public String toString() {
        return String.format("TL(%.1f,%.1f) TR(%.1f,%.1f) BL(%.1f,%.1f) BR(%.1f,%.1f)",
                topLeftX, topLeftY, topRightX, topRightY,
                bottomLeftX, bottomLeftY, bottomRightX, bottomRightY);
    }
}
