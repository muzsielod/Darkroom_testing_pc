/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.darkroom.DevelopSettings;
import org.darkroom.FilmStock;

final class WhiteBalanceTest {
    static void run(Path directory) throws Exception {
        BufferedImage image = new BufferedImage(48, 48, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 48; y++) for (int x = 0; x < 48; x++) image.setRGB(x, y, 0xffc08040);
        Path source = directory.resolve("warm.jpg");
        ImageIO.write(image, "jpeg", source.toFile());
        byte[] before = Files.readAllBytes(source);
        FilmStock neutral = new FilmStock("neutral", "Neutral", "");
        DevelopSettings settings = new DevelopSettings();
        settings.grain = 0; settings.halation = 0;
        Path unchanged = Processor.develop(source, neutral, settings, directory, directory.resolve("missing.exe"), false);
        Path defaultResult = Processor.develop(source, neutral, settings, directory, directory.resolve("missing.exe"));
        Path balanced = Processor.develop(source, neutral, settings, directory, directory.resolve("missing.exe"), true);
        if (!java.util.Arrays.equals(Files.readAllBytes(unchanged), Files.readAllBytes(defaultResult)))
            throw new AssertionError("disabled white balance changes existing processing");
        int originalPixel = ImageIO.read(unchanged.toFile()).getRGB(24, 24);
        int adjustedPixel = ImageIO.read(balanced.toFile()).getRGB(24, 24);
        int originalSpread = (originalPixel >> 16 & 255) - (originalPixel & 255);
        int adjustedSpread = Math.abs((adjustedPixel >> 16 & 255) - (adjustedPixel & 255));
        if (originalSpread < 50 || adjustedSpread > 5)
            throw new AssertionError("JPEG auto white balance did not neutralize color cast");
        if (!java.util.Arrays.equals(before, Files.readAllBytes(source)))
            throw new AssertionError("original photo changed");
        BufferedImage dark = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
        AutoWhiteBalance.apply(dark);
        if ((dark.getRGB(0, 0) & 0xffffff) != 0) throw new AssertionError("black image changed");
    }

    private WhiteBalanceTest() { }
}
