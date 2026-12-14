/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;
import org.darkroom.DevelopSettings;
import org.darkroom.FilmLook;
import org.darkroom.FilmStock;

final class FilmEngineTest {
    static void run() throws Exception {
        // Small, odd and portrait/landscape strips: deterministic output and no indexing faults.
        int[] widths = {1, 17, 127, 1025, 2049, 6016, 201};
        int[] heights = {19, 33, 65, 41, 21, 17, 37};
        for (int scenario = 0; scenario < widths.length; scenario++) {
            int width = widths[scenario], height = heights[scenario];
            Random random = new Random(100 + scenario);
            int[] input = new int[width * height], first = new int[input.length], second = new int[input.length];
            for (int i = 0; i < input.length; i++) input[i] = random.nextInt() | 0xff000000;
            FilmStock stock = new FilmStock("test", "Test", "");
            stock.grainSize = scenario % 4 + 1;
            stock.grainColor = scenario % 2 == 0 ? 0.65 : 0;
            stock.bw = scenario == 5;
            DevelopSettings settings = new DevelopSettings();
            settings.grain = scenario == 6 ? 0 : 80;
            settings.detail = scenario == 2 ? 30 : scenario == 3 ? 75 : 50;
            settings.halation = scenario == 4 ? 50 : 0;
            FilmLook look1 = new FilmLook(stock, settings, 73, width, height);
            FilmLook look2 = new FilmLook(stock, settings, 73, width, height);
            if (settings.halation > 0) {
                int[] glow = new int[48];
                for (int i = 0; i < glow.length; i++) glow[i] = random.nextInt() | 0xff000000;
                look1.setGlow(glow, 8, 6); look2.setGlow(glow, 8, 6);
            }
            look1.process(input, width, height, 0, height, first, 0);
            look2.process(input, width, height, 0, height, second, 0);
            if (!Arrays.equals(first, second)) throw new AssertionError("grain/rendering must be deterministic: " + scenario);
            if (stock.bw) for (int pixel : first) {
                int r = pixel >> 16 & 255, g = pixel >> 8 & 255, b = pixel & 255;
                if (Math.abs(r-g) > 1 || Math.abs(g-b) > 1) throw new AssertionError("monochrome output tinted");
            }
        }
        if (FilmLook.grainCellForSize(1732, 1000, 1) != 4
                || FilmLook.grainCellForSize(800, 500, 1) != 2
                || FilmLook.grainCellForSize(6000, 4000, 1) != 14
                || FilmLook.coarseGrainCellForMedium(14) != 35) {
            throw new AssertionError("multi-scale grain must preserve the camera app's relative size");
        }

        // A flat midtone should gain fine emulsion texture without harsh additive clipping.
        int grainWidth = 256, grainHeight = 192;
        int[] flat = new int[grainWidth * grainHeight];
        Arrays.fill(flat, 0xff777777);
        FilmStock grainStock = new FilmStock("grain-test", "Grain test", "");
        grainStock.grainSize = 1;
        grainStock.grainColor = 0.45;
        grainStock.grainFloor = 0.15;
        DevelopSettings grainSettings = new DevelopSettings();
        grainSettings.grain = 60;
        grainSettings.detail = 50;
        grainSettings.halation = 0;
        int[] fullGrain = new int[flat.length];
        new FilmLook(grainStock, grainSettings, 991, grainWidth, grainHeight)
            .process(flat, grainWidth, grainHeight, 0, grainHeight, fullGrain, 0);
        int min = 255, max = 0;
        long total = 0;
        for (int pixel : fullGrain) {
            int value = (pixel >> 16) & 255;
            min = Math.min(min, value);
            max = Math.max(max, value);
            total += value;
        }
        double mean = total / (double) fullGrain.length;
        if (max - min < 8 || max - min > 150 || Math.abs(mean - 119.0) > 16.0) {
            throw new AssertionError("film-density grain should be visible but restrained: range="
                + (max - min) + ", mean=" + mean);
        }

        // The cached medium/coarse fields must remain identical when the image is processed in strips.
        int[] stripGrain = new int[flat.length];
        FilmLook stripLook = new FilmLook(grainStock, grainSettings, 991, grainWidth, grainHeight);
        for (int y = 0; y < grainHeight; y += 24) {
            int rows = Math.min(24, grainHeight - y);
            int[] inputRows = Arrays.copyOfRange(flat, y * grainWidth, (y + rows) * grainWidth);
            int[] outputRows = new int[inputRows.length];
            stripLook.process(inputRows, grainWidth, rows, 0, rows, outputRows, y);
            System.arraycopy(outputRows, 0, stripGrain, y * grainWidth, outputRows.length);
        }
        if (!Arrays.equals(fullGrain, stripGrain)) {
            throw new AssertionError("grain must be seamless across desktop processing strips");
        }

        // Grain disabled must not leave residual noise or alter deterministic base rendering.
        DevelopSettings noGrain = new DevelopSettings();
        noGrain.grain = 0;
        noGrain.detail = 50;
        noGrain.halation = 0;
        int[] cleanA = new int[flat.length], cleanB = new int[flat.length];
        new FilmLook(grainStock, noGrain, 991, grainWidth, grainHeight)
            .process(flat, grainWidth, grainHeight, 0, grainHeight, cleanA, 0);
        new FilmLook(grainStock, noGrain, 991, grainWidth, grainHeight)
            .process(flat, grainWidth, grainHeight, 0, grainHeight, cleanB, 0);
        if (!Arrays.equals(cleanA, cleanB)) {
            throw new AssertionError("grain-off rendering should be deterministic");
        }

        String properties = "name=Spectral test\nspectral=true\nirGreen=1.8\nirBlue=2.4\nirRed=0.2\n"
            + "irOutR=0,0,0,1\nirOutG=0,0,0,1\nirOutB=0,0,0,1\nbw=true\n"
            + "bwRed=0.3\nbwGreen=0.6\nbwBlue=0.1\nhueSatOrange=0.1\n"
            + "toneToe=0.01\ntoneShoulder=0.2\nhalationThreshold=0.7\nhalationSoftness=0.2\n";
        FilmStock spectral = FilmStock.read("testir.film",
            new ByteArrayInputStream(properties.getBytes(StandardCharsets.US_ASCII)), false);
        if (!spectral.spectral || !spectral.bw || spectral.irGreen != 1.8 || spectral.bwGreenSensitivity != 0.6
                || spectral.hueSat[1] != 0.1 || spectral.toneToe != 0.01)
            throw new AssertionError("spectral/profile properties were not parsed");
        int[] input = new int[64 * 64], output = new int[input.length];
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) {
            int v = (x * 3 + y * 2) & 255;
            input[y * 64 + x] = 0xff000000 | v << 16 | (255-v) << 8 | v;
        }
        DevelopSettings off = new DevelopSettings(); off.grain = 0; off.halation = 0;
        new FilmLook(spectral, off, 1, 64, 64).process(input, 64, 64, 0, 64, output, 0);
        for (int pixel : output) {
            int r = pixel >> 16 & 255, g = pixel >> 8 & 255, b = pixel & 255;
            if (Math.abs(r-g) > 1 || Math.abs(g-b) > 1) throw new AssertionError("deep IR profile must render monochrome");
        }

        String colorProperties = "name=Hue response\nhueShiftOrange=4\nhueSatOrange=0.2\n";
        FilmStock color = FilmStock.read("hue.film",
            new ByteArrayInputStream(colorProperties.getBytes(StandardCharsets.US_ASCII)), false);
        int[] test = {0xffff8040}, neutral = new int[1], changed = new int[1];
        new FilmLook(new FilmStock("neutral", "Neutral", ""), off, 3, 1, 1).process(test, 1, 1, 0, 1, neutral, 0);
        new FilmLook(color, off, 3, 1, 1).process(test, 1, 1, 0, 1, changed, 0);
        if (Arrays.equals(neutral, changed)) throw new AssertionError("hue-local response did not affect output");
    }
}
