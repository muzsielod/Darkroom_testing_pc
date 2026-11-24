/* Darkroom - GPL-2.0-or-later. */
package org.darkroom;

/** All desktop adjustment values are 0..100. */
public class DevelopSettings {
    public int highlightTone = 50, shadowTone = 50, grain = 50, detail = 50;
    public int halation = 0, contrast = 50, saturation = 50, highlightRolloff = 0;

    void setSliderValue(int index, int value) {
        switch (index) {
            case 0: highlightTone = value; break;
            case 1: shadowTone = value; break;
            case 2: grain = value; break;
            case 3: detail = value; break;
            case 4: halation = value; break;
            case 5: contrast = value; break;
            case 6: saturation = value; break;
            case 7: highlightRolloff = value; break;
            default: throw new IllegalArgumentException("Invalid settings slider: " + index);
        }
    }

    public static DevelopSettings forStock(FilmStock stock) {
        DevelopSettings s = new DevelopSettings();
        s.grain = clamp((int) Math.round(stock.grain * 50));
        s.halation = clamp((int) Math.round(stock.halation * 10));
        s.contrast = clamp((int) Math.round(stock.contrast * 50));
        s.saturation = clamp((int) Math.round(stock.sat * 50));
        s.highlightRolloff = clamp(stock.highlightRolloff);
        s.detail = clamp(stock.detail);
        return s;
    }
    private static int clamp(int value) { return Math.max(0, Math.min(100, value)); }
}
