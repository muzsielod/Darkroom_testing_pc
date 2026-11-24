/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import org.darkroom.DevelopSettings;

final class FilmSettings {
    static final String[] LABELS = {
        "Highlight tone", "Shadow tone", "Grain", "Detail", "Halation",
        "Contrast", "Saturation", "Highlight rolloff"
    };

    static int[] values(DevelopSettings s) {
        return new int[] {s.highlightTone, s.shadowTone, s.grain, s.detail, s.halation,
            s.contrast, s.saturation, s.highlightRolloff};
    }

    static DevelopSettings from(int[] values) {
        if (values.length != LABELS.length) throw new IllegalArgumentException("Expected eight film settings");
        for (int value : values) if (value < 0 || value > 100)
            throw new IllegalArgumentException("Film settings must be between 0 and 100");
        DevelopSettings s = new DevelopSettings();
        s.highlightTone = values[0]; s.shadowTone = values[1]; s.grain = values[2]; s.detail = values[3];
        s.halation = values[4]; s.contrast = values[5]; s.saturation = values[6]; s.highlightRolloff = values[7];
        return s;
    }

    static DevelopSettings copy(DevelopSettings s) { return from(values(s)); }
}
