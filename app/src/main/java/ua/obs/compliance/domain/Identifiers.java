package ua.obs.compliance.domain;

import java.util.Locale;

/** Tax and registration numbers and BICs without punctuation. Short numbers are not specific enough to compare. */
public final class Identifiers {
    private Identifiers() { }

    /** Null when the value cannot identify anyone. */
    public static String normalize(String value) {
        if (value == null) return null;
        var plain = value.toUpperCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
        if (plain.length() < 8 || plain.length() > 64 || plain.chars().noneMatch(Character::isDigit) && !bic(plain)) return null;
        if (plain.chars().distinct().count() == 1) return null;
        // A head office is written with or without the XXX branch.
        return bic(plain) && plain.length() == 11 && plain.endsWith("XXX") ? plain.substring(0, 8) : plain;
    }
    private static boolean bic(String value) { return value.matches("[A-Z]{6}[A-Z0-9]{2}([A-Z0-9]{3})?"); }
}
