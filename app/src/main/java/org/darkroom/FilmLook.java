/* Darkroom - on-camera film "develop" app for old Sony Android cameras.
 * Copyright (C) 2026 Darkroom contributors
 * Licensed under the GNU General Public License version 2 or later. See LICENSE. */
package org.darkroom;

/**
 * The pixel maths of the film look. Pure Java (no Android classes) and strip-based, so it
 * works on a few rows at a time. Per pixel: colour-noise removal (chroma only, luminance and
 * detail untouched) -> stock colour -> detail/sharpness -> highlight/shadow tone ->
 * halation glow -> density-aware, multi-scale film grain.
 *
 * Colour denoise: chroma is averaged to half resolution, then filtered with a two-pass joint
 * bilateral filter guided by luminance and chroma difference (so real edges are kept), and put
 * back as a chroma-only correction. Half resolution makes it about 6x cheaper, and costs nothing
 * visible because the JPEG output stores chroma at half resolution anyway.
 */
public class FilmLook {
    private final int[] lutR = new int[256], lutG = new int[256], lutB = new int[256];
    private final boolean bw;
    private final int sat, grainAmt, seed, imgW, imgH, glowAmt, rh;
    private final GrainField grainMedium, grainCoarse;
    private final int[] grainTone = new int[256];
    private static final int GRAIN_GAIN_CENTER = 80;
    private static final int[] GRAIN_GAIN = makeGrainGainTable();
    private static final int[] SRGB_TO_LINEAR = makeSrgbToLinearTable();
    private static final int[] LINEAR_TO_SRGB = makeLinearToSrgbTable();
    private static final byte[] DENSITY_GRAIN_TABLE = makeDensityGrainTable();
    private final int[] satTab = new int[256];
    private final int mrr, mrg, mrb, mgr, mgg, mgb, mbr, mbg, mbb;
    private final boolean mixing;
    private final boolean spectral, hueResponse;
    private final int irG, irB, irR;
    private final int[] irM = new int[12], irScale = new int[256];
    private final int[] hueShiftTable = new int[1536], hueSatTable = new int[1536];
    private final int bwWeightR, bwWeightG, bwWeightB;
    private final int grainColour, glowR, glowG, glowB, glowRadius;
    private final int highlightTone, shadowTone, sharpAmt;
    private final int[] spat, wl, wc;
    private short[] lumH, cbH, crH, cbT, crT, cbF, crF;
    private final int[] xa, xb, xw;
    private int[] glow, lumBuf;
    private int gw, gh;
    private int[] gx1, gx2, gwx; // per-column glow sampling tables

    public FilmLook(FilmStock st, DevelopSettings s, int seed, int imgW, int imgH) {
        this.bw = st.bw;
        this.imgW = imgW; this.imgH = imgH; this.seed = seed;
        int[] bwWeights = monochromeWeights(st);
        this.bwWeightR = bwWeights[0]; this.bwWeightG = bwWeights[1]; this.bwWeightB = bwWeights[2];
        this.spectral = st.spectral;
        this.irG = (int) Math.round(256 * st.irGreen);
        this.irB = (int) Math.round(256 * st.irBlue);
        this.irR = (int) Math.round(256 * st.irRed);
        for (int i = 0; spectral && i < 256; i++) irScale[i] = (255 << 16) / (i + 64);
        for (int row = 0; row < 3; row++) {
            int sum = 0; double exact = 0;
            for (int i = 0; i < 4; i++) {
                irM[row * 4 + i] = (int) Math.round(256 * st.irOut[row * 4 + i]);
                sum += irM[row * 4 + i]; exact += st.irOut[row * 4 + i];
            }
            irM[row * 4 + 3] += (int) Math.round(256 * exact) - sum;
        }
        this.sat = s.saturation * 256 / 50;
        int denoise = Math.max(0, 50 - s.detail) * 2;
        this.sharpAmt = Math.max(0, s.detail - 50) * 2;
        this.rh = denoise > 0 ? 1 + denoise * 3 / 100 : 0; // half-resolution radius (1..4)
        this.spat = new int[5]; this.wl = new int[256]; this.wc = new int[511];
        double sigS = 0.5 + 0.6 * rh, sigL = 14 + denoise * 0.2, sigC = 8 + denoise * 0.3;
        for (int k = 0; k < 5; k++) spat[k] = (int) (256 * Math.exp(-k * k / (2 * sigS * sigS)));
        for (int d = 0; d < 256; d++) wl[d] = (int) (256 * Math.exp(-d * d / (2 * sigL * sigL)));
        for (int d = 0; d < 511; d++) wc[d] = (int) (256 * Math.exp(-d * d / (2 * sigC * sigC)));
        int hwid = (imgW + 1) >> 1;
        this.xa = rh > 0 ? new int[imgW] : null;
        this.xb = rh > 0 ? new int[imgW] : null;
        this.xw = rh > 0 ? new int[imgW] : null;
        for (int x = 0; rh > 0 && x < imgW; x++) {
            int a = (x - 1) >> 1;
            xa[x] = Math.max(0, Math.min(hwid - 1, a)); xb[x] = Math.max(0, Math.min(hwid - 1, a + 1));
            xw[x] = (x & 1) == 0 ? 192 : 64;
        }
        this.highlightTone = s.highlightTone;
        this.shadowTone = s.shadowTone;
        this.grainAmt = s.grain * 56 / 100;
        if (grainAmt > 0) {
            int mediumCell = grainCellForSize(imgW, imgH, st.grainSize);
            int coarseCell = coarseGrainCellForMedium(mediumCell);
            this.grainMedium = new GrainField(imgW, mediumCell, seed ^ 0x6d2b79f5);
            this.grainCoarse = new GrainField(imgW, coarseCell, seed ^ 0x1b873593);
        } else {
            this.grainMedium = null;
            this.grainCoarse = null;
        }
        prepareGrainTone(st);
        this.grainColour = (int) Math.round(256 * st.grainColor);
        prepareSaturationTable(st, s);
        this.hueResponse = prepareHueResponse(st);
        this.mrg = (int) Math.round(256 * st.mixRG); this.mrb = (int) Math.round(256 * st.mixRB);
        this.mgr = (int) Math.round(256 * st.mixGR); this.mgb = (int) Math.round(256 * st.mixGB);
        this.mbr = (int) Math.round(256 * st.mixBR); this.mbg = (int) Math.round(256 * st.mixBG);
        this.mrr = 256 - mrg - mrb; this.mgg = 256 - mgr - mgb; this.mbb = 256 - mbr - mbg;
        this.mixing = (mrg != 0 || mrb != 0 || mgr != 0 || mgb != 0 || mbr != 0 || mbg != 0);
        this.glowR = (int) Math.round(256 * st.halationR);
        this.glowG = (int) Math.round(256 * st.halationG);
        this.glowB = (int) Math.round(256 * st.halationB);
        this.glowRadius = Math.max(1, (int) Math.round(st.halationRadius * 800));
        this.glowAmt = s.halation * 3000 / 100;
        prepareColorTables(st, s);
    }

    /**
     * Grain size is calibrated at a 3 MP working image (long edge about 1732 px).
     * Scale the correlated medium field with the image dimensions so the same stock
     * retains its physical-looking grain size at full-resolution export and preview.
     */
    public static int grainCellForSize(int width, int height, int grainSize) {
        int longSide = Math.max(1, Math.max(width, height));
        long size = Math.max(1, grainSize);
        long cell = (4L * size * longSide + 866L) / 1732L;
        return (int) Math.max(2L, Math.min(96L, cell));
    }

    public static int coarseGrainCellForMedium(int mediumCell) {
        return Math.min(192, Math.max(mediumCell + 1, (mediumCell * 5 + 1) / 2));
    }

    private void prepareGrainTone(FilmStock stock) {
        for (int i = 0; i < grainTone.length; i++) {
            int shadows = smoothWeight(i * 256 / 48);
            int highlights = smoothWeight((255 - i) * 256 / 48);
            int envelope = shadows * highlights >> 8;
            int floor = (int) Math.round(256 * stock.grainFloor);
            grainTone[i] = floor + ((256 - floor) * envelope >> 8);
        }
    }

    private void prepareSaturationTable(FilmStock stock, DevelopSettings settings) {
        double satBase = settings.saturation / 50.0;
        for (int i = 0; i < 256; i++) {
            double shadows = smoothWeight((128 - i) * 2) / 256.0;
            double highlights = smoothWeight((i - 128) * 2) / 256.0;
            double factor = Math.max(0, 1 + stock.satShadow * shadows + stock.satHigh * highlights);
            satTab[i] = (int) Math.round(256 * satBase * factor);
        }
    }

    private void prepareColorTables(FilmStock stock, DevelopSettings settings) {
        double[] gamma = { stock.gammaR, stock.gammaG, stock.gammaB };
        double[] shadow = { stock.shadowR, stock.shadowG, stock.shadowB };
        double[] highlight = { stock.highR, stock.highG, stock.highB };
        int[][] luts = { lutR, lutG, lutB };
        for (int c = 0; c < 3; c++) {
            for (int i = 0; i < 256; i++) {
                double t = i / 255.0;
                t = 0.5 + (t - 0.5) * (settings.contrast / 50.0);
                if (t > 0.65 && settings.highlightRolloff > 0) {
                    double bright = t - 0.65;
                    t = 0.65 + bright / (1 + bright * settings.highlightRolloff / 50.0);
                }
                t = Math.max(0, Math.min(1, t));
                t = stock.black + t * (stock.white - stock.black);
                if (stock.toneToe != 0) {
                    double q = Math.max(0, Math.min(1, 1.0 - t / 0.42));
                    double w = q * q * (3.0 - 2.0 * q);
                    t += stock.toneToe * w;
                }
                if (stock.toneShoulder > 0 && t > 0.62) {
                    double bright = t - 0.62;
                    t -= stock.toneShoulder * bright * bright * 1.15;
                }
                t = Math.max(0, Math.min(1, t));
                double v = Math.pow(t, gamma[c]) + shadow[c] * (1 - t) + highlight[c] * t;
                luts[c][i] = (int) (Math.max(0, Math.min(1, v)) * 255 + 0.5);
            }
        }
    }

    private boolean prepareHueResponse(FilmStock stock) {
        boolean active = false;
        for (int i = 0; i < 8; i++) if (stock.hueShift[i] != 0 || stock.hueSat[i] != 0) active = true;
        if (!active || stock.bw) return false;
        for (int h = 0; h < 1536; h++) {
            int position = h * 8 * 256 / 1536, index = position >> 8, fraction = position & 255;
            int next = (index + 1) & 7;
            double shift = stock.hueShift[index] + (stock.hueShift[next] - stock.hueShift[index]) * (fraction / 256.0);
            double sat = stock.hueSat[index] + (stock.hueSat[next] - stock.hueSat[index]) * (fraction / 256.0);
            hueShiftTable[h] = (int) Math.round(shift * (1536.0 / 360.0));
            hueSatTable[h] = (int) Math.round(256.0 * (1.0 + sat));
        }
        return true;
    }

    private static int[] monochromeWeights(FilmStock stock) {
        double total = stock.bwRedSensitivity + stock.bwGreenSensitivity + stock.bwBlueSensitivity;
        int wr = (int) Math.round(stock.bwRedSensitivity * 65536.0 / total);
        int wg = (int) Math.round(stock.bwGreenSensitivity * 65536.0 / total);
        wr = Math.max(0, Math.min(65536, wr));
        wg = Math.max(0, Math.min(65536 - wr, wg));
        return new int[] {wr, wg, 65536 - wr - wg};
    }

    private static int[] makeSrgbToLinear() {
        int[] table = new int[256];
        for (int i = 0; i < 256; i++) {
            double s = i / 255.0;
            double v = s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
            table[i] = (int) Math.round(v * 65535.0);
        }
        return table;
    }
    private static final int[] SRGB_TO_LINEAR = makeSrgbToLinear();

    private static int linearToSrgb(int value) {
        double v = Math.max(0, Math.min(65535, value)) / 65535.0;
        double s = v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1.0 / 2.4) - 0.055;
        return Math.max(0, Math.min(255, (int) Math.round(s * 255.0)));
    }

    private int monochromeLuma(int r, int g, int b) {
        int linear = (int) (((long) SRGB_TO_LINEAR[r] * bwWeightR
            + (long) SRGB_TO_LINEAR[g] * bwWeightG + (long) SRGB_TO_LINEAR[b] * bwWeightB + 32768L) >> 16);
        return linearToSrgb(linear);
    }

    private int spectralPixel(int r, int g, int b) {
        int lum = (77 * r + 151 * g + 28 * b) >> 8;
        int scale = irScale[lum];
        int greenSep = Math.min(g - r, g - b);
        int greenGate = smoothWeight((greenSep - 3) * 256 / 34);
        int green = ((Math.max(0, greenSep - 3) * scale) >> 16) * greenGate >> 8;
        int yellowSep = Math.min(r - b, g - b);
        int yellowGate = smoothWeight((g - r + 28) * 256 / 40);
        int yellow = (((Math.max(0, yellowSep - 16) * scale) >> 16) * yellowGate >> 8) * 112 >> 8;
        int foliage = Math.max(green, yellow);
        int warmSep = Math.min(r - g, g - b + 8);
        int warmGate = smoothWeight((warmSep - 4) * 256 / 34);
        int warm = (((Math.max(0, warmSep - 4) * scale) >> 16) * warmGate) >> 8;
        int skySep = Math.min(b - g, g - r);
        int skyGate = smoothWeight((skySep - 5) * 256 / 42);
        int sky = (((Math.max(0, skySep - 5) * scale) >> 16) * skyGate) >> 8;
        sky = sky * smoothWeight((lum - 55) * 256 / 130) >> 8;
        int coolSep = Math.min(g - r, b - r);
        int coolGate = smoothWeight((coolSep - 6) * 256 / 40);
        int cool = (((Math.max(0, coolSep - 6) * scale) >> 16) * coolGate) >> 8;
        cool = cool * (256 - skyGate) >> 8;
        int coolPenalty = Math.min(80, cool) * 38 >> 8;
        int nir = clamp(lum + ((irG * foliage + irR * warm - irB * (sky + coolPenalty)) >> 8));
        int nr = (irM[0] * r + irM[1] * g + irM[2] * b + irM[3] * nir) >> 8;
        int ng = (irM[4] * r + irM[5] * g + irM[6] * b + irM[7] * nir) >> 8;
        int nb = (irM[8] * r + irM[9] * g + irM[10] * b + irM[11] * nir) >> 8;
        return clamp(nr) << 16 | clamp(ng) << 8 | clamp(nb);
    }

    private int applyHueResponse(int r, int g, int b) {
        int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        int delta = max - min;
        if (delta < 3 || max == 0) return r << 16 | g << 8 | b;
        int hue;
        if (max == r) { hue = ((g - b) * 256) / delta; if (hue < 0) hue += 1536; }
        else if (max == g) hue = 512 + ((b - r) * 256) / delta;
        else hue = 1024 + ((r - g) * 256) / delta;
        hue %= 1536; if (hue < 0) hue += 1536;
        int adjustedHue = (hue + hueShiftTable[hue]) % 1536; if (adjustedHue < 0) adjustedHue += 1536;
        int adjustedDelta = Math.max(0, Math.min(max, (delta * hueSatTable[hue] + 128) >> 8));
        int low = max - adjustedDelta, sector = adjustedHue >> 8, part = adjustedHue & 255;
        int rising = (adjustedDelta * ((sector & 1) == 0 ? part : 256 - part) + 128) >> 8;
        int rr, gg, bb;
        switch (sector) {
            case 0: rr=max; gg=low+rising; bb=low; break;
            case 1: rr=low+rising; gg=max; bb=low; break;
            case 2: rr=low; gg=max; bb=low+rising; break;
            case 3: rr=low; gg=low+rising; bb=max; break;
            case 4: rr=low+rising; gg=low; bb=max; break;
            default: rr=max; gg=low; bb=low+rising; break;
        }
        return rr << 16 | gg << 8 | bb;
    }

    public boolean wantsGlow() { return glowAmt > 0; }

    /** Extra rows needed above and below each strip (even number, 0 when denoise is off). */
    public int margin() { return Math.max(rh > 0 ? 2 * (rh + 1) : 0, sharpAmt > 0 ? 1 : 0); }

    private void chromaDenoise(int[] in, int w, int inRows) {
        int hw = (w + 1) >> 1, hr = (inRows + 1) >> 1, n = hw * hr;
        if (lumH == null || lumH.length < n) {
            lumH = new short[n]; cbH = new short[n]; crH = new short[n];
            cbT = new short[n]; crT = new short[n]; cbF = new short[n]; crF = new short[n];
        }
        for (int hy = 0; hy < hr; hy++) {
            int ya = hy * 2, yb = Math.min(ya + 1, inRows - 1);
            for (int hx = 0; hx < hw; hx++) {
                int xa0 = hx * 2, xb0 = Math.min(xa0 + 1, w - 1);
                int sl = 0, sb = 0, sr = 0;
                for (int q = 0; q < 4; q++) {
                    int p = in[((q & 2) == 0 ? ya : yb) * w + ((q & 1) == 0 ? xa0 : xb0)];
                    int r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
                    sl += (77 * r + 151 * g + 28 * b) >> 8;
                    sb += ((-43 * r - 85 * g + 128 * b) >> 8) + 128;
                    sr += ((128 * r - 107 * g - 21 * b) >> 8) + 128;
                }
                int i = hy * hw + hx;
                lumH[i] = (short) (sl >> 2); cbH[i] = (short) (sb >> 2); crH[i] = (short) (sr >> 2);
            }
        }
        for (int hy = 0; hy < hr; hy++)          // horizontal pass
            for (int hx = 0; hx < hw; hx++) {
                int i = hy * hw + hx, L = lumH[i], B = cbH[i], R = crH[i], sw = 0, sb = 0, sr = 0;
                for (int k = -rh; k <= rh; k++) {
                    int xx = hx + k;
                    if (xx < 0 || xx >= hw) continue;
                    int j = hy * hw + xx;
                    int wt = (((spat[Math.abs(k)] * wl[Math.abs(L - lumH[j])]) >> 8) * wc[Math.abs(B - cbH[j]) + Math.abs(R - crH[j])]) >> 8;
                    sw += wt; sb += wt * cbH[j]; sr += wt * crH[j];
                }
                cbT[i] = (short) ((sb + sw / 2) / sw); crT[i] = (short) ((sr + sw / 2) / sw);
            }
        for (int hy = 0; hy < hr; hy++)          // vertical pass
            for (int hx = 0; hx < hw; hx++) {
                int i = hy * hw + hx, L = lumH[i], B = cbT[i], R = crT[i], sw = 0, sb = 0, sr = 0;
                for (int k = -rh; k <= rh; k++) {
                    int yy = hy + k;
                    if (yy < 0 || yy >= hr) continue;
                    int j = yy * hw + hx;
                    int wt = (((spat[Math.abs(k)] * wl[Math.abs(L - lumH[j])]) >> 8) * wc[Math.abs(B - cbT[j]) + Math.abs(R - crT[j])]) >> 8;
                    sw += wt; sb += wt * cbT[j]; sr += wt * crT[j];
                }
                cbF[i] = (short) ((sb + sw / 2) / sw); crF[i] = (short) ((sr + sw / 2) / sw);
            }
    }

    /** px: a small (about 1/8 scale) ARGB copy of the image, used to build the halation glow. */
    public void setGlow(int[] px, int w, int h) {
        if (glowAmt <= 0) return;
        int[] hl = new int[w * h];
        for (int i = 0; i < hl.length; i++) {
            int p = px[i];
            if (spectral) p = spectralPixel(p >> 16 & 255, p >> 8 & 255, p & 255);
            int l = (77 * (p >> 16 & 255) + 151 * (p >> 8 & 255) + 28 * (p & 255)) >> 8;
            hl[i] = Math.min(255, Math.max(0, l - 170) * 3);
        }
        int r = Math.max(2, Math.round(glowRadius * w / 800f));
        blur(hl, w, h, r); blur(hl, w, h, r);
        glow = new int[w * h];
        for (int i = 0; i < hl.length; i++) {
            int v = hl[i];
            int gr = Math.min(255, v * glowAmt >> 8);
            glow[i] = bw ? (gr << 16 | gr << 8 | gr)
                : (Math.min(255, gr * glowR >> 8) << 16 | Math.min(255, gr * glowG >> 8) << 8 | Math.min(255, gr * glowB >> 8));
        }
        gw = w; gh = h;
        prepareGlowSampling();
    }

    private void prepareGlowSampling() {
        gx1 = new int[imgW]; gx2 = new int[imgW]; gwx = new int[imgW];
        for (int x = 0; x < imgW; x++) {
            int f = imgW > 1 ? x * (gw - 1) * 256 / (imgW - 1) : 0;
            gx1[x] = f >> 8; gx2[x] = Math.min((f >> 8) + 1, gw - 1); gwx[x] = f & 255;
        }
    }

    private static void blur(int[] a, int w, int h, int r) {
        int[] t = new int[a.length];
        for (int y = 0; y < h; y++) { // sliding-window mean over in-bounds samples
            int s = 0, n = 0;
            for (int k = 0; k <= Math.min(r, w - 1); k++) { s += a[y * w + k]; n++; }
            for (int x = 0; x < w; x++) {
                t[y * w + x] = s / n;
                int add = x + r + 1, drop = x - r;
                if (add < w) { s += a[y * w + add]; n++; }
                if (drop >= 0) { s -= a[y * w + drop]; n--; }
            }
        }
        for (int x = 0; x < w; x++) {
            int s = 0, n = 0;
            for (int k = 0; k <= Math.min(r, h - 1); k++) { s += t[k * w + x]; n++; }
            for (int y = 0; y < h; y++) {
                a[y * w + x] = s / n;
                int add = y + r + 1, drop = y - r;
                if (add < h) { s += t[add * w + x]; n++; }
                if (drop >= 0) { s -= t[drop * w + x]; n--; }
            }
        }
    }

    private static int hash(int x, int y, int seed) {
        int h = x * 0x27d4eb2d ^ y * 0x165667b1 ^ seed;
        h = (h ^ (h >>> 15)) * 0x85ebca6b;
        h ^= h >>> 13;
        h *= 0xc2b2ae35;
        return h ^ (h >>> 16);
    }

    private static int noise(int x, int y, int seed) {
        // Summing two independent uniform samples gives a soft triangular distribution.
        return (hash(x, y, seed) & 255) + (hash(x + 977, y + 313, seed) & 255) - 255;
    }

    /** A deterministic, cached 2-D value-noise layer. Rows are keyed by absolute image y. */
    private static final class GrainField {
        final int cell;
        final int seed;
        final int[] cellX;
        final int[] weightX;
        final int[] weights;
        int[] row0;
        int[] row1;
        int latticeY = Integer.MIN_VALUE;

        GrainField(int width, int cell, int seed) {
            this.cell = cell;
            this.seed = seed;
            int gridWidth = (width + cell - 1) / cell + 1;
            this.cellX = new int[width];
            this.weightX = new int[width];
            this.weights = new int[cell];
            this.row0 = new int[gridWidth];
            this.row1 = new int[gridWidth];
            for (int i = 0; i < cell; i++) weights[i] = smoothWeight(i * 256 / cell);
            for (int x = 0; x < width; x++) {
                cellX[x] = x / cell;
                weightX[x] = weights[x % cell];
            }
        }

        void prepareRow(int y) {
            int row = y / cell;
            if (row == latticeY) return;
            if (row == latticeY + 1) {
                int[] previous = row0;
                row0 = row1;
                row1 = previous;
                fill(row + 1, row1);
            } else {
                fill(row, row0);
                fill(row + 1, row1);
            }
            latticeY = row;
        }

        private void fill(int y, int[] row) {
            for (int x = 0; x < row.length; x++) row[x] = noise(x, y, seed);
        }

        int sample(int x, int y) {
            int cx = cellX[x];
            int wy = weights[y % cell];
            return lerp(row0[cx], row0[cx + 1], row1[cx], row1[cx + 1], weightX[x], wy);
        }
    }

    private static int compositeGrainNoise(int fine, int medium, int coarse) {
        // Fine emulsion texture dominates; the correlated scales add restrained clumping.
        return ((fine * 144 + medium * 76 + coarse * 36) * 300) >> 16;
    }

    private static int[] makeGrainGainTable() {
        int[] table = new int[GRAIN_GAIN_CENTER * 2 + 1];
        for (int delta = -GRAIN_GAIN_CENTER; delta <= GRAIN_GAIN_CENTER; delta++) {
            // At middle grey, 48 code values are approximately one sRGB exposure stop.
            table[delta + GRAIN_GAIN_CENTER] = (int) Math.round(256.0 * Math.pow(2.0, delta / 48.0));
        }
        return table;
    }

    private static int[] makeSrgbToLinearTable() {
        int[] table = new int[256];
        for (int i = 0; i < table.length; i++) {
            double s = i / 255.0;
            double linear = s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
            table[i] = (int) Math.round(linear * 65535.0);
        }
        return table;
    }

    private static int[] makeLinearToSrgbTable() {
        int[] table = new int[4097];
        for (int i = 0; i < table.length; i++) {
            double linear = i / 4096.0;
            double srgb = linear <= 0.0031308 ? 12.92 * linear
                : 1.055 * Math.pow(linear, 1.0 / 2.4) - 0.055;
            table[i] = clamp((int) Math.round(srgb * 255.0));
        }
        return table;
    }

    private static byte[] makeDensityGrainTable() {
        byte[] table = new byte[GRAIN_GAIN.length * 256];
        for (int gainIndex = 0; gainIndex < GRAIN_GAIN.length; gainIndex++) {
            int gain = GRAIN_GAIN[gainIndex];
            for (int value = 0; value < 256; value++) {
                int linear = (SRGB_TO_LINEAR[value] * gain + 128) >> 8;
                if (linear > 65535) linear = 65535;
                int index = (linear * 4096 + 32767) / 65535;
                table[(gainIndex << 8) | value] = (byte) LINEAR_TO_SRGB[index];
            }
        }
        return table;
    }

    private static int applyDensityGrain(int value, int gainIndex) {
        return DENSITY_GRAIN_TABLE[(gainIndex << 8) | value] & 255;
    }

    /**
     * in: inRows rows of w ARGB pixels; the first topRows (0 or 1) are context only.
     * Writes 'rows' processed rows into out. y0 = global y of the first output row.
     */
    public void process(int[] in, int w, int inRows, int topRows, int rows, int[] out, int y0) {
        if (rh > 0) chromaDenoise(in, w, inRows);
        int[] lumIn = prepareLuminance(in, w, inRows);
        for (int j = 0; j < rows; j++) {
            int ri = j + topRows, gy = y0 + j;
            if (grainAmt > 0) {
                grainMedium.prepareRow(gy);
                grainCoarse.prepareRow(gy);
            }
            int hwC = (w + 1) >> 1, hrC = (inRows + 1) >> 1;
            int ca = Math.max(0, Math.min(hrC - 1, (ri - 1) >> 1)), cb2 = Math.max(0, Math.min(hrC - 1, ((ri - 1) >> 1) + 1));
            int cwy = (ri & 1) == 0 ? 192 : 64;
            int y1 = 0, y2 = 0, wy = 0;
            if (glow != null) {
                int f = imgH > 1 ? gy * (gh - 1) * 256 / (imgH - 1) : 0;
                y1 = f >> 8; y2 = Math.min(y1 + 1, gh - 1); wy = f & 255;
            }
            for (int x = 0; x < w; x++) {
                int p = in[ri * w + x];
                int r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;

                if (rh > 0) { // replace chroma with the filtered chroma; luminance is left exactly as it was
                    int cb0 = ((-43 * r - 85 * g + 128 * b) >> 8) + 128, cr0 = ((128 * r - 107 * g - 21 * b) >> 8) + 128;
                    int x0 = xa[x], x1 = xb[x], wx = xw[x];
                    int t = ((cbF[ca * hwC + x0] * (256 - wx) + cbF[ca * hwC + x1] * wx) >> 8) * (256 - cwy)
                          + ((cbF[cb2 * hwC + x0] * (256 - wx) + cbF[cb2 * hwC + x1] * wx) >> 8) * cwy;
                    int u = ((crF[ca * hwC + x0] * (256 - wx) + crF[ca * hwC + x1] * wx) >> 8) * (256 - cwy)
                          + ((crF[cb2 * hwC + x0] * (256 - wx) + crF[cb2 * hwC + x1] * wx) >> 8) * cwy;
                    int dcb = (t >> 8) - cb0, dcr = (u >> 8) - cr0;
                    r = clamp(r + ((359 * dcr) >> 8));
                    g = clamp(g - ((88 * dcb + 183 * dcr) >> 8));
                    b = clamp(b + ((454 * dcb) >> 8));
                }

                if (spectral) {
                    int q = spectralPixel(r, g, b);
                    r = q >> 16 & 255; g = q >> 8 & 255; b = q & 255;
                }

                if (mixing) {
                    int mr = (r * mrr + g * mrg + b * mrb) >> 8;
                    int mg = (r * mgr + g * mgg + b * mgb) >> 8;
                    int mb = (r * mbr + g * mbg + b * mbb) >> 8;
                    r = clamp(mr); g = clamp(mg); b = clamp(mb);
                }

                int gr, gg, gb;
                if (bw) {
                    int l = monochromeLuma(r, g, b);
                    int mono = (lutR[l] + lutG[l] + lutB[l] + 1) / 3;
                    gr = gg = gb = mono;
                } else {
                    gr = lutR[r]; gg = lutG[g]; gb = lutB[b];
                    int l = (77 * gr + 151 * gg + 28 * gb) >> 8;
                    int sv = satTab[l];
                    gr = clamp(l + (((gr - l) * sv) >> 8));
                    gg = clamp(l + (((gg - l) * sv) >> 8));
                    gb = clamp(l + (((gb - l) * sv) >> 8));
                }
                r = gr; g = gg; b = gb;
                if (hueResponse) {
                    int q = applyHueResponse(r, g, b);
                    r = q >> 16 & 255; g = q >> 8 & 255; b = q & 255;
                }

                int lum = (77 * r + 151 * g + 28 * b) >> 8;
                if (sharpAmt > 0) {
                    int blur = (lumIn[Math.max(0, ri - 1) * w + x] + lumIn[Math.min(inRows - 1, ri + 1) * w + x]
                            + lumIn[ri * w + Math.max(0, x - 1)] + lumIn[ri * w + Math.min(w - 1, x + 1)]) >> 2;
                    int delta = (lum - blur) * sharpAmt / 100;
                    r = clamp(r + delta); g = clamp(g + delta); b = clamp(b + delta);
                }

                if (shadowTone != 50 || highlightTone != 50) {
                    lum = (77 * r + 151 * g + 28 * b) >> 8;
                    int shadow = shadowTone == 50 ? 0 : toneWeight(160 - lum);
                    int highlight = highlightTone == 50 ? 0 : toneWeight(lum - 64);
                    int toneDelta = ((shadowTone - 50) * 160 * shadow
                            + (highlightTone - 50) * 160 * highlight) >> 16;
                    r = clamp(r + toneDelta); g = clamp(g + toneDelta); b = clamp(b + toneDelta);
                }

                if (glow != null) {
                    int xa = gx1[x], xb = gx2[x], wx = gwx[x];
                    int p00 = glow[y1 * gw + xa], p01 = glow[y1 * gw + xb];
                    int p10 = glow[y2 * gw + xa], p11 = glow[y2 * gw + xb];
                    int hr = lerp(p00 >> 16 & 255, p01 >> 16 & 255, p10 >> 16 & 255, p11 >> 16 & 255, wx, wy);
                    int hg = lerp(p00 >> 8 & 255, p01 >> 8 & 255, p10 >> 8 & 255, p11 >> 8 & 255, wx, wy);
                    int hb = lerp(p00 & 255, p01 & 255, p10 & 255, p11 & 255, wx, wy);
                    r = 255 - (255 - r) * (255 - hr) / 255;
                    g = 255 - (255 - g) * (255 - hg) / 255;
                    b = 255 - (255 - b) * (255 - hb) / 255;
                }

                if (grainAmt > 0) {
                    int l = (77 * r + 151 * g + 28 * b) >> 8;
                    int medium = grainMedium.sample(x, gy);
                    int coarse = grainCoarse.sample(x, gy);
                    int fine = noise(x, gy, seed);
                    int baseNoise = compositeGrainNoise(fine, medium, coarse);
                    int scale = grainAmt * grainTone[l];
                    int delta = (baseNoise * scale) >> 16;
                    int gainIndex = clamp(delta + GRAIN_GAIN_CENTER);
                    if (grainColour > 0 && !bw) {
                        // Correlated structure across dye layers, with independent fine placement.
                        int redNoise = compositeGrainNoise(
                            noise(x, gy, seed ^ 0x5bd1e995), medium, coarse);
                        int blueNoise = compositeGrainNoise(
                            noise(x, gy, seed ^ 0x1b873593), medium, coarse);
                        int redDelta = (redNoise * scale) >> 16;
                        int blueDelta = (blueNoise * scale) >> 16;
                        redDelta = (delta * (256 - grainColour) + redDelta * grainColour) >> 8;
                        blueDelta = (delta * (256 - grainColour) + blueDelta * grainColour) >> 8;
                        int redGainIndex = clamp(redDelta + GRAIN_GAIN_CENTER);
                        int blueGainIndex = clamp(blueDelta + GRAIN_GAIN_CENTER);
                        r = applyDensityGrain(r, redGainIndex);
                        g = applyDensityGrain(g, gainIndex);
                        b = applyDensityGrain(b, blueGainIndex);
                    } else {
                        r = applyDensityGrain(r, gainIndex);
                        g = applyDensityGrain(g, gainIndex);
                        b = applyDensityGrain(b, gainIndex);
                    }
                }
                out[j * w + x] = 0xFF000000 | clamp(r) << 16 | clamp(g) << 8 | clamp(b);
            }
        }
    }

    private int[] prepareLuminance(int[] input, int width, int rows) {
        if (sharpAmt <= 0) return null;
        int count = width * rows;
        if (lumBuf == null || lumBuf.length < count) lumBuf = new int[count];
        for (int i = 0; i < count; i++) {
            int pixel = input[i];
            if (spectral) pixel = spectralPixel(pixel >> 16 & 255, pixel >> 8 & 255, pixel & 255);
            int r = pixel >> 16 & 255, g = pixel >> 8 & 255, b = pixel & 255;
            lumBuf[i] = bw ? monochromeLuma(r, g, b) : (77 * r + 151 * g + 28 * b) >> 8;
        }
        return lumBuf;
    }

    private static int lerp(int a, int b, int c, int d, int wx, int wy) {
        return (((a * (256 - wx) + b * wx) * (256 - wy)) + ((c * (256 - wx) + d * wx) * wy)) >> 16;
    }

    private static int toneWeight(int value) {
        int t = Math.max(0, Math.min(256, value * 256 / 128));
        return t * t * (768 - 2 * t) >> 16;
    }

    private static int smoothWeight(int value) {
        int t = Math.max(0, Math.min(256, value));
        return t * t * (768 - 2 * t) >> 16;
    }

    private static int clamp(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }
}
