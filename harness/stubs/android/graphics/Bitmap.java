package android.graphics;

public class Bitmap {
    public enum Config { ARGB_8888, RGB_565 }

    private final int[] pixels;
    private final int width;
    private final int height;
    private boolean recycled;

    private Bitmap(int[] pixels, int width, int height) {
        this.pixels = pixels;
        this.width = width;
        this.height = height;
    }

    public static Bitmap createBitmap(int[] pixels, int width, int height, Config config) {
        return new Bitmap(pixels.clone(), width, height);
    }

    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public boolean isRecycled() { return recycled; }
    public void recycle() { recycled = true; }

    public void getPixels(int[] dst, int offset, int stride, int x, int y, int w, int h) {
        for (int row = 0; row < h; row++) {
            System.arraycopy(pixels, (y + row) * width + x, dst, offset + row * stride, w);
        }
    }

    public int getPixel(int x, int y) { return pixels[y * width + x]; }
}
