package io.github.uelko.openthermalviewer.core;

/** The usual palettes of professional thermal cameras, with our own colour stops. */
public final class Palettes {
    private static final String[] EN = {"Iron", "Rainbow", "Rainbow HC", "Arctic", "Lava",
            "Blue-red", "Hot metal", "Amber", "White hot", "Black hot"};
    private static final String[] DE = {"Eisen", "Regenbogen", "Regenbogen HC", "Arktis", "Lava",
            "Blau-Rot", "Heißes Metall", "Bernstein", "Weiß heiß", "Schwarz heiß"};
    public static final int COUNT = EN.length;

    private static final int[][] STOPS = {
            {0x000000, 0x230050, 0x780078, 0xC8283C, 0xF5780A, 0xFFD728, 0xFFFFDC},
            {0x00003C, 0x0050DC, 0x00C8BE, 0x46DC3C, 0xF0DC00, 0xF06E00, 0xDC0000},
            {0x000000, 0x5A0082, 0x1E1EC8, 0x00B4F0, 0x005A46, 0x32D232, 0xF5F000, 0x8C4600, 0xFF3200,
                    0x8C0032, 0xFF78C8, 0xFFFFFF},
            {0x050A3C, 0x1446B4, 0x28AAE6, 0x788C96, 0xC88228, 0xFFC83C, 0xFFF5C8},
            {0x000A1E, 0x0A5A78, 0x3C3C5A, 0x961E1E, 0xE65000, 0xFFBE28, 0xFFFFF0},
            {0x0A1EB4, 0x4682F0, 0xBED2F5, 0xF5F5F5, 0xF5BEAA, 0xE65A3C, 0xAA0A14},
            {0x000000, 0x6E0000, 0xDC1E00, 0xFF8C00, 0xFFE650, 0xFFFFFF},
            {0x000000, 0x5A3200, 0xB46E00, 0xFFB414, 0xFFEBAA},
            {0x000000, 0xFFFFFF},
            {0xFFFFFF, 0x000000},
    };

    private static final int[][] LUTS = new int[STOPS.length][];

    private Palettes() {}

    public static String name(int index) {
        return L.s(EN[index], DE[index]);
    }

    public static int[] lut(int index) {
        if (LUTS[index] == null) {
            int[] stops = STOPS[index], lut = new int[256];
            int segs = stops.length - 1;
            for (int i = 0; i < 256; i++) {
                float p = i / 255f * segs;
                int s = Math.min((int) p, segs - 1);
                float f = p - s;
                int c = 0xFF;
                for (int sh = 16; sh >= 0; sh -= 8) {
                    int a = stops[s] >> sh & 0xFF, b = stops[s + 1] >> sh & 0xFF;
                    c = c << 8 | (int) (a + (b - a) * f);
                }
                lut[i] = c;
            }
            LUTS[index] = lut;
        }
        return LUTS[index];
    }
}
