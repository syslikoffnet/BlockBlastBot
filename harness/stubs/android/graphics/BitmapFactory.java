package android.graphics;

public class BitmapFactory {
    public static Bitmap decodeFile(String path) { return null; }
    public static Bitmap decodeFile(String path, Options opts) { return null; }

    public static class Options {
        public boolean inPreferredConfig;
        public int inSampleSize;
    }
}
