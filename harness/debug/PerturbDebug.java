import android.graphics.Bitmap;

import com.bbbot.autoplayer.core.ScreenAnalyzer;
import com.bbbot.autoplayer.util.CalibrationData;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import javax.imageio.ImageIO;

/**
 * Photometric/geometric invariance sweep: every corpus frame is re-analysed
 * under brightness, contrast, gamma, hue rotation, noise, blur, translation,
 * scale and JPEG re-encoding. The board grid and the three piece signatures
 * must stay identical to the unperturbed reference, and a frame that was
 * reliable must not become unreliable.
 */
public final class PerturbDebug {

    private static final class Result {
        final String[] grid = new String[8];
        final String[] sigs = new String[3];
        final boolean reliable;
        final float analysis;

        Result(ScreenAnalyzer analyzer) {
            for (int row = 0; row < 8; row++) {
                StringBuilder sb = new StringBuilder();
                for (int col = 0; col < 8; col++) {
                    sb.append(analyzer.getBoard().cells[row][col] == 1 ? '#' : '.');
                }
                grid[row] = sb.toString();
            }
            for (int i = 0; i < 3; i++) {
                com.bbbot.autoplayer.core.Piece p = analyzer.getPiece(i);
                if (!p.exists) {
                    sigs[i] = "empty";
                } else {
                    StringBuilder sb = new StringBuilder();
                    sb.append(p.rows).append('x').append(p.cols).append(':');
                    for (int r = 0; r < p.rows; r++) {
                        for (int c = 0; c < p.cols; c++) {
                            sb.append(p.shape[r][c] == 1 ? '1' : '0');
                        }
                    }
                    sigs[i] = sb.toString();
                }
            }
            reliable = analyzer.isReliable();
            analysis = analyzer.getAnalysisConfidence();
        }
    }

    private static Result run(int[] pixels, int width, int height) {
        Bitmap bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
        ScreenAnalyzer analyzer = new ScreenAnalyzer(new CalibrationData());
        analyzer.analyzeFromBitmap(bitmap);
        return new Result(analyzer);
    }

    private static int clamp8(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }

    private static int[] brightness(int[] src, double factor) {
        int[] out = new int[src.length];
        for (int i = 0; i < src.length; i++) {
            int p = src[i];
            int r = clamp8((int) Math.round(((p >> 16) & 255) * factor));
            int g = clamp8((int) Math.round(((p >> 8) & 255) * factor));
            int b = clamp8((int) Math.round((p & 255) * factor));
            out[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        return out;
    }

    private static int[] contrast(int[] src, double factor) {
        int[] out = new int[src.length];
        for (int i = 0; i < src.length; i++) {
            int p = src[i];
            int r = clamp8((int) Math.round(127.5 + (((p >> 16) & 255) - 127.5) * factor));
            int g = clamp8((int) Math.round(127.5 + (((p >> 8) & 255) - 127.5) * factor));
            int b = clamp8((int) Math.round(127.5 + ((p & 255) - 127.5) * factor));
            out[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        return out;
    }

    private static int[] gamma(int[] src, double g) {
        int[] out = new int[src.length];
        double inv = 1.0 / g;
        for (int i = 0; i < src.length; i++) {
            int p = src[i];
            int r = clamp8((int) Math.round(255 * Math.pow(((p >> 16) & 255) / 255.0, inv)));
            int gg = clamp8((int) Math.round(255 * Math.pow(((p >> 8) & 255) / 255.0, inv)));
            int b = clamp8((int) Math.round(255 * Math.pow((p & 255) / 255.0, inv)));
            out[i] = 0xFF000000 | (r << 16) | (gg << 8) | b;
        }
        return out;
    }

    private static int[] hueRotate(int[] src, double degrees) {
        int[] out = new int[src.length];
        float[] hsb = new float[3];
        double shift = degrees / 360.0;
        for (int i = 0; i < src.length; i++) {
            int p = src[i];
            java.awt.Color.RGBtoHSB((p >> 16) & 255, (p >> 8) & 255, p & 255, hsb);
            float h = (float) (hsb[0] + shift);
            h -= (float) Math.floor(h);
            int rgb = java.awt.Color.HSBtoRGB(h, hsb[1], hsb[2]);
            out[i] = 0xFF000000 | (rgb & 0xFFFFFF);
        }
        return out;
    }

    private static int[] noise(int[] src, int width, int height, long seed) {
        Random random = new Random(seed);
        int[] out = new int[src.length];
        for (int i = 0; i < src.length; i++) {
            int n = random.nextInt(13) - 6;
            int p = src[i];
            int r = clamp8(((p >> 16) & 255) + n);
            int g = clamp8(((p >> 8) & 255) + n);
            int b = clamp8((p & 255) + n);
            out[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        return out;
    }

    private static int[] blur(int[] src, int width, int height) {
        int[] out = new int[src.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int r = 0, g = 0, b = 0, n = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int sx = Math.min(width - 1, Math.max(0, x + dx));
                        int sy = Math.min(height - 1, Math.max(0, y + dy));
                        int p = src[sy * width + sx];
                        r += (p >> 16) & 255;
                        g += (p >> 8) & 255;
                        b += p & 255;
                        n++;
                    }
                }
                out[y * width + x] = 0xFF000000 | ((r / n) << 16) | ((g / n) << 8) | (b / n);
            }
        }
        return out;
    }

    private static int[] translate(int[] src, int width, int height, int dx, int dy) {
        int[] out = new int[src.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int sx = Math.min(width - 1, Math.max(0, x - dx));
                int sy = Math.min(height - 1, Math.max(0, y - dy));
                out[y * width + x] = src[sy * width + sx];
            }
        }
        return out;
    }

    private static int[] scale(int[] src, int width, int height, double factor) {
        int[] out = new int[src.length];
        double cx = width / 2.0, cy = height / 2.0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                double sx = (x - cx) / factor + cx;
                double sy = (y - cy) / factor + cy;
                int x0 = (int) Math.floor(sx), y0 = (int) Math.floor(sy);
                double fx = sx - x0, fy = sy - y0;
                int x1 = Math.min(width - 1, Math.max(0, x0 + 1));
                int y1 = Math.min(height - 1, Math.max(0, y0 + 1));
                x0 = Math.min(width - 1, Math.max(0, x0));
                y0 = Math.min(height - 1, Math.max(0, y0));
                int p00 = src[y0 * width + x0], p01 = src[y0 * width + x1];
                int p10 = src[y1 * width + x0], p11 = src[y1 * width + x1];
                int r = (int) Math.round(((p00 >> 16) & 255) * (1 - fx) * (1 - fy)
                        + ((p01 >> 16) & 255) * fx * (1 - fy)
                        + ((p10 >> 16) & 255) * (1 - fx) * fy
                        + ((p11 >> 16) & 255) * fx * fy);
                int g = (int) Math.round(((p00 >> 8) & 255) * (1 - fx) * (1 - fy)
                        + ((p01 >> 8) & 255) * fx * (1 - fy)
                        + ((p10 >> 8) & 255) * (1 - fx) * fy
                        + ((p11 >> 8) & 255) * fx * fy);
                int b = (int) Math.round((p00 & 255) * (1 - fx) * (1 - fy)
                        + (p01 & 255) * fx * (1 - fy)
                        + (p10 & 255) * (1 - fx) * fy
                        + (p11 & 255) * fx * fy);
                out[y * width + x] = 0xFF000000 | (clamp8(r) << 16) | (clamp8(g) << 8) | clamp8(b);
            }
        }
        return out;
    }

    private static int[] jpegRoundTrip(int[] src, int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, width, height, src, 0, width);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", bytes);
        BufferedImage back = ImageIO.read(new ByteArrayInputStream(bytes.toByteArray()));
        int[] out = new int[src.length];
        back.getRGB(0, 0, width, height, out, 0, width);
        for (int i = 0; i < out.length; i++) out[i] |= 0xFF000000;
        return out;
    }

    private static String diff(Result expected, Result actual) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            if (!expected.grid[i].equals(actual.grid[i])) {
                sb.append(" row").append(i).append(" exp=").append(expected.grid[i])
                        .append(" got=").append(actual.grid[i]);
            }
        }
        for (int i = 0; i < 3; i++) {
            if (!expected.sigs[i].equals(actual.sigs[i])) {
                sb.append(" P").append(i + 1).append(" exp=").append(expected.sigs[i])
                        .append(" got=").append(actual.sigs[i]);
            }
        }
        if (expected.reliable && !actual.reliable) {
            sb.append(" reliable-flip analysis=").append(String.format(Locale.US, "%.2f", actual.analysis));
        }
        return sb.toString().trim();
    }

    public static void main(String[] args) throws Exception {
        ImageIO.setUseCache(false);
        int failures = 0;
        int checks = 0;
        for (String path : args) {
            String name = new File(path).getName();
            BufferedImage base = ImageIO.read(new File(path));
            int width = base.getWidth(), height = base.getHeight();
            int[] ref = new int[width * height];
            base.getRGB(0, 0, width, height, ref, 0, width);
            for (int i = 0; i < ref.length; i++) ref[i] |= 0xFF000000;
            Result reference = run(ref, width, height);

            java.util.LinkedHashMap<String, int[]> variants = new java.util.LinkedHashMap<>();
            for (double f : new double[]{0.65, 0.8, 1.2, 1.35}) {
                variants.put("bright-" + f, brightness(ref, f));
            }
            for (double f : new double[]{0.75, 1.3}) {
                variants.put("contrast-" + f, contrast(ref, f));
            }
            for (double f : new double[]{0.75, 1.3}) {
                variants.put("gamma-" + f, gamma(ref, f));
            }
            for (double d : new double[]{-90, -45, 45, 90, 180}) {
                variants.put("hue-" + (int) d, hueRotate(ref, d));
            }
            variants.put("noise-6", noise(ref, width, height, 42));
            variants.put("blur", blur(ref, width, height));
            for (int[] t : new int[][]{{-15, 0}, {15, 0}, {0, -15}, {0, 15}}) {
                variants.put("shift-" + t[0] + "," + t[1], translate(ref, width, height, t[0], t[1]));
            }
            variants.put("scale-0.95", scale(ref, width, height, 0.95));
            variants.put("scale-1.05", scale(ref, width, height, 1.05));
            variants.put("jpeg-55", jpegRoundTrip(ref, width, height));

            String onlySystem = System.getProperty("bbb.variant");
            for (java.util.Map.Entry<String, int[]> entry : variants.entrySet()) {
                if (onlySystem != null && !entry.getKey().equals(onlySystem)) continue;
                checks++;
                Result actual;
                try {
                    String savePath = System.getProperty("bbb.saveVariant");
                    if (savePath != null && !savePath.isEmpty()) {
                        BufferedImage tmp = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                        tmp.setRGB(0, 0, width, height, entry.getValue(), 0, width);
                        ImageIO.write(tmp, "png", new File(savePath));
                        BufferedImage back = ImageIO.read(new File(savePath));
                        int[] bp = back.getRGB(0, 0, width, height, null, 0, width);
                        int nd = 0;
                        for (int p = 0; p < bp.length; p++) {
                            if ((bp[p] | 0xFF000000) != (entry.getValue()[p] | 0xFF000000)) nd++;
                        }
                        System.out.println("SAVEVAR " + entry.getKey() + " pixels-diff=" + nd);
                    }
                    actual = run(entry.getValue(), width, height);
                } catch (Throwable t) {
                    failures++;
                    System.out.println("CRASH " + name + " [" + entry.getKey() + "]: " + t);
                    continue;
                }
                String problems = diff(reference, actual);
                if (!problems.isEmpty()) {
                    failures++;
                    System.out.println("FAIL " + name + " [" + entry.getKey() + "]: " + problems);
                }
            }
            System.out.println("DONE " + name + " reliable=" + reference.reliable
                    + " sigs=" + Arrays.toString(reference.sigs));
        }
        System.out.println("CHECKS=" + checks + " FAILURES=" + failures);
    }
}
