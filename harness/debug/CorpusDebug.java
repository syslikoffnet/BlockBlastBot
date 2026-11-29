import android.graphics.Bitmap;

import com.bbbot.autoplayer.core.ScreenAnalyzer;
import com.bbbot.autoplayer.util.CalibrationData;

import java.io.File;
import java.util.Locale;

/**
 * Offline corpus runner: feeds each screenshot through the full
 * ScreenAnalyzer pipeline (calibration scaling, geometry refine, board and
 * piece detection, reliability) and prints the analysis log plus a SUMMARY
 * line per frame.
 */
public final class CorpusDebug {
    public static void main(String[] args) throws Exception {
        for (String path : args) {
            File file = new File(path);
            javax.imageio.ImageIO.setUseCache(false);
            java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(file);
            int width = image.getWidth();
            int height = image.getHeight();
            int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
            Bitmap bitmap = Bitmap.createBitmap(pixels, width, height,
                    Bitmap.Config.ARGB_8888);

            System.out.println("========== " + file.getName());
            System.out.println(String.format(Locale.US,
                    "%s  %dx%d analyzed=true", file.getName(), width, height));

            CalibrationData cal = new CalibrationData();
            ScreenAnalyzer analyzer = new ScreenAnalyzer(cal);
            analyzer.analyzeFromBitmap(bitmap);
            System.out.print(analyzer.getAnalysisLog());
            System.out.printf(Locale.US,
                    "SUMMARY board=%.3f piece=[%.3f,%.3f,%.3f] analysis=%.3f reliable=%b reason=%s%n",
                    analyzer.getBoardConfidence(),
                    analyzer.getPieceConfidence(0),
                    analyzer.getPieceConfidence(1),
                    analyzer.getPieceConfidence(2),
                    analyzer.getAnalysisConfidence(),
                    analyzer.isReliable(),
                    analyzer.getReliabilityReason());
            analyzer.release();
        }
    }
}
