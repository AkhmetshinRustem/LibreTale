package org.libretale.reader;

import static org.libretale.reader.AppLanguage.tr;

final class ReaderTheme {
    private static final int[] FAMILIES = {
            R.string.ui_lavender, R.string.ui_mint, R.string.ui_copper, R.string.ui_ocean, R.string.ui_cranberry,
            R.string.ui_olive, R.string.ui_heather, R.string.ui_sapphire, R.string.ui_amber, R.string.ui_graphite
    };
    private static final int[] DARK_ACCENTS = {
            0xFFD0C0FF, 0xFF8FE6C3, 0xFFFFBA91, 0xFF8FDBF0, 0xFFFFA8BF,
            0xFFD3DC81, 0xFFE1B6EA, 0xFF9ABEFF, 0xFFFFD277, 0xFFCBD4DD
    };
    private static final int[] LIGHT_ACCENTS = {
            0xFF533987, 0xFF075A43, 0xFF8C3E16, 0xFF075473, 0xFF8D2445,
            0xFF465319, 0xFF703E79, 0xFF234E91, 0xFF724600, 0xFF344653
    };
    private static final int[] MODES = {R.string.ui_dark, R.string.ui_light};
    private static final int COUNT = FAMILIES.length * MODES.length;
    private static final int DEFAULT_SELECTION = 10; // Olive, dark
    private static final DarkPalette[] DARK_PALETTES = {
        new DarkPalette(R.string.theme_twilight_trail, 0xFF17152C, 0xFF24204A, 0xFFC6B2FF),
        new DarkPalette(R.string.theme_midnight_sail, 0xFF101C2C, 0xFF183048, 0xFF92D9FF),
        new DarkPalette(R.string.theme_copper_door, 0xFF211719, 0xFF392123, 0xFFFFB68D),
        new DarkPalette(R.string.theme_indigo_flock, 0xFF15192D, 0xFF282443, 0xFFB1BCFF),
        new DarkPalette(R.string.theme_paper_kite, 0xFF231725, 0xFF3A2050, 0xFFF4ABD9),
        new DarkPalette(R.string.theme_velvet_bookmark, 0xFF231517, 0xFF401A29, 0xFFFFA7B4),
        new DarkPalette(R.string.theme_stellar_atlas, 0xFF101B28, 0xFF232B4E, 0xFFA6D0FF),
        new DarkPalette(R.string.theme_night_wind, 0xFF112322, 0xFF163735, 0xFF96E9CB),
        new DarkPalette(R.string.theme_violet_eclipse, 0xFF1B122B, 0xFF34204F, 0xFFDFC1FF),
        new DarkPalette(R.string.theme_deep_fjord, 0xFF0E212B, 0xFF173749, 0xFF7CE5EF),
        new DarkPalette(R.string.theme_black_opal, 0xFF101519, 0xFF25323B, 0xFFB1E2D8),
        new DarkPalette(R.string.theme_obsidian_rose, 0xFF1C141C, 0xFF3C2134, 0xFFF9B1D1),
        new DarkPalette(R.string.theme_ember_smoke, 0xFF241B18, 0xFF432D21, 0xFFFFC18B),
        new DarkPalette(R.string.theme_moss_after_rain, 0xFF171F17, 0xFF2C3823, 0xFFCEE9A1),
        new DarkPalette(R.string.theme_polar_night, 0xFF141A25, 0xFF233542, 0xFFB3DDF5),
        new DarkPalette(R.string.theme_blue_hour, 0xFF141A31, 0xFF242A56, 0xFFAABEFF),
        new DarkPalette(R.string.theme_plum_ink, 0xFF24172B, 0xFF3F2541, 0xFFEEC0F2),
        new DarkPalette(R.string.theme_golden_nocturne, 0xFF221D17, 0xFF3A3120, 0xFFFAD896),
        new DarkPalette(R.string.theme_neon_alley, 0xFF151923, 0xFF2F2142, 0xFFB6EBFD),
        new DarkPalette(R.string.theme_slate_rain, 0xFF191F24, 0xFF30333E, 0xFFD8E4F3),
    };

    private static final class DarkPalette {
        final int label, base, glow, accent;

        DarkPalette(int label, int base, int glow, int accent) {
            this.label = label;
            this.base = base;
            this.glow = glow;
            this.accent = accent;
        }
    }

    final boolean light;
    final boolean contrast;
    final int ink;
    final int muted;
    final int paper;
    final int surface;
    final int accent;
    final int onAccent;
    final int border;
    final int paperStart;

    ReaderTheme(int selection, boolean contrast) {
        this.contrast = contrast;
        DarkPalette custom = selection >= COUNT ? DARK_PALETTES[selection - COUNT] : null;
        int mode = selection % MODES.length;
        int family = selection / MODES.length;
        light = custom == null && mode == 1;
        accent = custom != null ? custom.accent : light ? LIGHT_ACCENTS[family] : DARK_ACCENTS[family];
        onAccent = light ? 0xFFFFFFFF : 0xFF101014;
        paper = contrast ? (light ? 0xFFFFFFFF : 0xFF000000)
                : custom != null ? custom.base : mix(light ? 0xFFFFFFFF : 0xFF121417, accent, light ? 3 : 4);
        paperStart = contrast ? paper : custom != null ? mix(paper, custom.glow, 42)
                : mix(paper, accent, light ? 3 : 5);
        surface = contrast ? paper : mix(paper, accent, light ? 7 : 8);
        ink = light ? 0xFF111419 : 0xFFF7F6FA;
        muted = contrast ? ink : light ? 0xFF494C56 : 0xFFC5C7CF;
        border = contrast ? ink : mix(paper, ink, 22);
    }

    static int fromStoredSelection(int index) {
        // Earlier versions stored four variants per family, including two contrast variants.
        if (index >= COUNT * 2) {
            int custom = index - COUNT * 2;
            return custom < DARK_PALETTES.length ? COUNT + custom : DEFAULT_SELECTION;
        }
        return index >= 0 ? index / 4 * 2 + index % 2 : DEFAULT_SELECTION;
    }

    static int toStoredSelection(int index) {
        if (index >= COUNT) return COUNT + index;
        return index / 2 * 4 + index % 2;
    }

    static String name(int selection) {
        if (selection >= COUNT) return tr(DARK_PALETTES[selection - COUNT].label) + " · " + tr(R.string.ui_dark);
        return tr(FAMILIES[selection / MODES.length]) + " · " + tr(MODES[selection % MODES.length]);
    }

    static int[] displayOrder() {
        int[] themes = new int[COUNT + DARK_PALETTES.length];
        int position = 0;
        for (int i = COUNT; i < themes.length; i++) themes[position++] = i;
        for (int i = 0; i < COUNT; i += 2) themes[position++] = i;
        for (int i = 1; i < COUNT; i += 2) themes[position++] = i;
        return themes;
    }

    // All foreground colours are tested against both ends of each gradient.
    int raised() { return contrast ? paper : mix(surface,accent,light?4:6); }
    int highlight() { return contrast ? paper : mix(surface,accent,light?9:12); }
    int glow() { return contrast ? paper : mix(paperStart,accent,light?7:9); }
    int shine() { return contrast ? accent : mix(accent,light?0xFF000000:0xFFFFFFFF,14); }
    int edge() { return contrast ? ink : mix(surface,accent,light?23:19); }

    static int mix(int base, int tint, int percent) {
        int result = 0xFF000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int from = (base >> shift) & 255;
            int to = (tint >> shift) & 255;
            result |= ((from * (100 - percent) + to * percent) / 100) << shift;
        }
        return result;
    }
}
