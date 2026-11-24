/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import java.awt.image.BufferedImage;

final class AutoWhiteBalance {
    static void apply(BufferedImage image) throws InterruptedException {
        int width = image.getWidth(), height = image.getHeight();
        int stride = Math.max(1, (int) Math.ceil(Math.sqrt((double) width * height / 1000000)));
        long red = 0, green = 0, blue = 0, count = 0;
        for (int y = 0; y < height; y += stride) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Cancelled");
            for (int x = 0; x < width; x += stride) {
                int p = image.getRGB(x, y);
                int r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
                if (Math.max(r, Math.max(g, b)) >= 250 || Math.min(r, Math.min(g, b)) <= 5) continue;
                red += r; green += g; blue += b; count++;
            }
        }
        if (count == 0) return;
        double mean = (red + green + blue) / 3.0;
        double rGain = Math.max(0.5, Math.min(2.0, mean / red));
        double gGain = Math.max(0.5, Math.min(2.0, mean / green));
        double bGain = Math.max(0.5, Math.min(2.0, mean / blue));
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Cancelled");
            image.getRGB(0, y, width, 1, row, 0, width);
            for (int x = 0; x < width; x++) {
                int p = row[x];
                int r = Math.min(255, (int) Math.round((p >> 16 & 255) * rGain));
                int g = Math.min(255, (int) Math.round((p >> 8 & 255) * gGain));
                int b = Math.min(255, (int) Math.round((p & 255) * bGain));
                row[x] = 0xff000000 | r << 16 | g << 8 | b;
            }
            image.setRGB(0, y, width, 1, row, 0, width);
        }
    }

    private AutoWhiteBalance() { }
}
