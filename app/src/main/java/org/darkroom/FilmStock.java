/* Darkroom - GPL-2.0-or-later. */
package org.darkroom;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/** Film stock definition loaded from the camera-compatible .film properties format. */
public class FilmStock {
    public final String id, name, description;
    public double contrast = 1.0, black = 0.0, white = 1.0, sat = 1.0;
    public double gammaR = 1.0, gammaG = 1.0, gammaB = 1.0;
    public double shadowR, shadowG, shadowB, highR, highG, highB;
    public double mixRG, mixRB, mixGR, mixGB, mixBR, mixBG;
    public double satShadow, satHigh;
    public final double[] hueShift = new double[8];
    public final double[] hueSat = new double[8];
    public double toneToe, toneShoulder;
    public double bwRedSensitivity = 0.299, bwGreenSensitivity = 0.587, bwBlueSensitivity = 0.114;
    public double grainFloor = 0.125, grainColor;
    public double halationRadius = 0.033;
    public double halationR = 1.0, halationG = 0.35, halationB = 0.10;
    public double halationThreshold = 0.68, halationSoftness = 0.20, halationBloom = 0.35;
    public boolean bw, spectral, builtIn;
    public double grain = 0.4, halation = 0.3;
    public int grainSize = 1, detail = 50, highlightRolloff, profileRevision = 1, order = 100;
    public String logo, artwork;
    public int accent = 0xFFC8A04A;
    public double irGreen = 1.8, irBlue = 1.8, irRed = 0.5;
    public final double[] irOut = {1,0,0,0, 0,1,0,0, 0,0,1,0};

    public FilmStock(String id, String name, String description) {
        this.id = id; this.name = name; this.description = description;
        this.logo = name.length() > 0 ? name.substring(name.length() - 1).toUpperCase() : "?";
    }

    public static FilmStock read(String file, InputStream in, boolean builtIn) throws IOException {
        Properties p = new Properties();
        p.load(in);
        String id = file.substring(0, file.length() - 5);
        FilmStock s = new FilmStock(id, p.getProperty("name", id).trim(), p.getProperty("description", "").trim());
        s.builtIn = builtIn;
        s.order = (int) num(p, "order", 100);
        readToneAndEffects(p, s);
        readHueResponse(p, s);
        readMonochromeResponse(p, s);
        s.toneToe = bounded(p, "toneToe", 0, -0.12, 0.12);
        s.toneShoulder = bounded(p, "toneShoulder", 0, 0, 0.8);
        s.profileRevision = positiveInt(p, "profileRevision", 1);
        s.highlightRolloff = rangedInt(p, "highlightRolloff", 0, 0, 100);
        s.detail = rangedInt(p, "detail", 50, 0, 100);
        readArtwork(p, s);
        readSpectral(p, s);
        return s;
    }

    private static void readToneAndEffects(Properties p, FilmStock s) {
        s.contrast = bounded(p, "contrast", 1.0, 0.1, 3.0);
        s.black = bounded(p, "black", 0, 0, 1);
        s.white = bounded(p, "white", 1, 0, 1);
        s.sat = bounded(p, "sat", 1, 0, 3);
        s.gammaR = bounded(p, "gammaR", 1, 0.1, 4);
        s.gammaG = bounded(p, "gammaG", 1, 0.1, 4);
        s.gammaB = bounded(p, "gammaB", 1, 0.1, 4);
        s.shadowR = num(p, "shadowR", 0); s.shadowG = num(p, "shadowG", 0); s.shadowB = num(p, "shadowB", 0);
        s.highR = num(p, "highR", 0); s.highG = num(p, "highG", 0); s.highB = num(p, "highB", 0);
        s.bw = "true".equalsIgnoreCase(p.getProperty("bw", "false").trim());
        s.grain = bounded(p, "grain", 0.4, 0, 1);
        s.grainSize = rangedInt(p, "grainSize", 1, 1, 4);
        s.halation = bounded(p, "halation", 0.3, 0, 1);
        s.mixRG = num(p, "mixRG", 0); s.mixRB = num(p, "mixRB", 0); s.mixGR = num(p, "mixGR", 0);
        s.mixGB = num(p, "mixGB", 0); s.mixBR = num(p, "mixBR", 0); s.mixBG = num(p, "mixBG", 0);
        s.satShadow = bounded(p, "satShadow", 0, -1, 1); s.satHigh = bounded(p, "satHigh", 0, -1, 1);
        s.grainFloor = bounded(p, "grainFloor", 0.125, 0, 1);
        s.grainColor = bounded(p, "grainColor", 0, 0, 1);
        s.halationRadius = bounded(p, "halationRadius", 0.033, 0.005, 0.08);
        s.halationR = bounded(p, "halationR", 1, 0, 1);
        s.halationG = bounded(p, "halationG", 0.35, 0, 1);
        s.halationB = bounded(p, "halationB", 0.10, 0, 1);
        s.halationThreshold = bounded(p, "halationThreshold", 0.68, 0.25, 0.98);
        s.halationSoftness = bounded(p, "halationSoftness", 0.20, 0.02, 0.60);
        s.halationBloom = bounded(p, "halationBloom", 0.35, 0, 1);
    }

    private static final String[] HUE_NAMES = {"Red","Orange","Yellow","Green","Cyan","Blue","Purple","Magenta"};
    private static void readHueResponse(Properties p, FilmStock s) {
        for (int i = 0; i < HUE_NAMES.length; i++) {
            s.hueShift[i] = bounded(p, "hueShift" + HUE_NAMES[i], 0, -30, 30);
            s.hueSat[i] = bounded(p, "hueSat" + HUE_NAMES[i], 0, -0.5, 0.5);
        }
    }

    private static void readMonochromeResponse(Properties p, FilmStock s) {
        s.bwRedSensitivity = bounded(p, "bwRed", 0.299, 0, 4);
        s.bwGreenSensitivity = bounded(p, "bwGreen", 0.587, 0, 4);
        s.bwBlueSensitivity = bounded(p, "bwBlue", 0.114, 0, 4);
        if (s.bwRedSensitivity + s.bwGreenSensitivity + s.bwBlueSensitivity <= 0)
            throw new IllegalArgumentException("A monochrome profile needs at least one positive RGB sensitivity");
    }

    private static void readSpectral(Properties p, FilmStock s) {
        String[] keys = {"irGreen","irBlue","irRed","irOutR","irOutG","irOutB"};
        boolean any = "true".equalsIgnoreCase(p.getProperty("spectral", "false"));
        for (String key : keys) any |= p.getProperty(key) != null;
        if (!any) return;
        s.spectral = true;
        s.irGreen = bounded(p, "irGreen", 1.8, 0, 4);
        s.irBlue = bounded(p, "irBlue", 1.8, 0, 4);
        s.irRed = bounded(p, "irRed", 0.5, 0, 4);
        String[] rows = {"irOutR","irOutG","irOutB"};
        for (int row = 0; row < 3; row++) {
            String value = p.getProperty(rows[row]);
            if (value == null) continue;
            String[] parts = value.split(",");
            if (parts.length != 4) throw new IllegalArgumentException(rows[row] + " needs four values");
            for (int i = 0; i < 4; i++) {
                double v = Double.parseDouble(parts[i].trim());
                if (!Double.isFinite(v) || v < -4 || v > 4) throw new IllegalArgumentException(rows[row] + " values must be -4..4");
                s.irOut[row * 4 + i] = v;
            }
        }
    }

    private static void readArtwork(Properties p, FilmStock s) {
        String logo = p.getProperty("logo"); if (logo != null && !logo.trim().isEmpty()) s.logo = logo.trim();
        s.artwork = p.getProperty("artwork", "").trim();
        String accent = p.getProperty("accent");
        if (accent != null) s.accent = 0xFF000000 | (int) Long.parseLong(accent.trim(), 16);
    }

    private static int positiveInt(Properties p, String key, int def) {
        return rangedInt(p, key, def, 1, Integer.MAX_VALUE);
    }
    private static int rangedInt(Properties p, String key, int def, int min, int max) {
        double v = num(p, key, def);
        if (!Double.isFinite(v) || v < min || v > max || v != Math.floor(v))
            throw new IllegalArgumentException(key + " must be an integer from " + min + " to " + max);
        return (int) v;
    }
    private static double bounded(Properties p, String key, double def, double min, double max) {
        double v = num(p, key, def);
        if (!Double.isFinite(v) || v < min || v > max)
            throw new IllegalArgumentException(key + " must be between " + min + " and " + max);
        return v;
    }
    private static double num(Properties p, String key, double def) {
        String v = p.getProperty(key);
        return v == null ? def : Double.parseDouble(v.trim());
    }
}
