package io.github.uelko.openthermalviewer.core;

import java.util.Locale;

/** Tiny two-language helper: German on German devices, English everywhere else. */
public final class L {
    private L() {}

    public static String s(String en, String de) {
        return Locale.getDefault().getLanguage().equals("de") ? de : en;
    }

    /** Decimal separator of the device locale, used by the keypad and the CSV export. */
    public static char decimal() {
        return java.text.DecimalFormatSymbols.getInstance().getDecimalSeparator();
    }
}
