package ua.obs.compliance.domain;

import java.util.ArrayList;

/**
 * How likely two names mean the same subject, from 0 to 1. Every word of the shorter name must have a similar word in the
 * longer one. A person without a patronymic still matches; for organisations the shorter name must cover most of the longer.
 */
public final class NameSimilarity {
    private static final double SAME_WORD = 0.86;
    private static final double ORGANISATION_COVERAGE = 0.75;
    private static final int DISTINCTIVE_WORD = 6;
    private NameSimilarity() { }

    public static double score(NameKey left, NameKey right, SubjectKind kind) {
        if (left.empty() || right.empty()) return 0;
        if (left.equals(right)) return 1;
        var shorter = left.words().size() < right.words().size() || left.words().size() == right.words().size() && left.letters() <= right.letters() ? left : right;
        var longer = shorter == left ? right : left;
        // A surname alone proves nothing, but one distinctive word is often the whole name of a company.
        if (shorter.words().size() == 1 && longer.words().size() > 1 && (kind == SubjectKind.PERSON || shorter.letters() < DISTINCTIVE_WORD)) return 0;
        var free = new ArrayList<>(longer.words());
        double similar = 0;
        for (var word : shorter.words()) {
            String best = null;
            double score = 0;
            for (var candidate : free) {
                double value = sameWord(word, candidate);
                if (value > score) { score = value; best = candidate; }
            }
            // Initials: "J SMITH" is compatible with "JOHN SMITH" but proves less.
            if (word.length() == 1 && score < 1) {
                best = free.stream().filter(candidate -> candidate.startsWith(word)).findFirst().orElse(null);
                score = 0.7;
            } else if (score < SAME_WORD) return 0;
            if (best == null) return 0;
            free.remove(best);
            similar += score * word.length();
        }
        double result = similar / shorter.letters();
        double coverage = (double) shorter.letters() / longer.letters();
        if (kind != SubjectKind.PERSON && coverage < ORGANISATION_COVERAGE) return 0;
        return free.isEmpty() ? result : result * (kind == SubjectKind.PERSON ? 0.97 : 0.9 + 0.1 * coverage);
    }

    /** Typing and transliteration change a letter or two; another ending makes another surname. */
    private static double sameWord(String a, String b) {
        return a.equals(b) ? 1 : distance(a, b) > Math.max(1, Math.max(a.length(), b.length()) / 5) ? 0 : jaroWinkler(a, b);
    }
    private static int distance(String a, String b) {
        var previous = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            var current = new int[b.length() + 1];
            current[0] = i;
            for (int j = 1; j <= b.length(); j++)
                current[j] = Math.min(Math.min(current[j - 1], previous[j]) + 1, previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            previous = current;
        }
        return previous[b.length()];
    }

    static double jaroWinkler(String a, String b) {
        if (a.equals(b)) return 1;
        int window = Math.max(0, Math.max(a.length(), b.length()) / 2 - 1);
        var usedA = new boolean[a.length()];
        var usedB = new boolean[b.length()];
        int matches = 0;
        for (int i = 0; i < a.length(); i++) for (int j = Math.max(0, i - window); j < Math.min(b.length(), i + window + 1); j++) {
            if (usedB[j] || a.charAt(i) != b.charAt(j)) continue;
            usedA[i] = usedB[j] = true;
            matches++;
            break;
        }
        if (matches == 0) return 0;
        int transpositions = 0;
        for (int i = 0, j = 0; i < a.length(); i++) {
            if (!usedA[i]) continue;
            while (!usedB[j]) j++;
            if (a.charAt(i) != b.charAt(j)) transpositions++;
            j++;
        }
        double jaro = ((double) matches / a.length() + (double) matches / b.length() + (matches - transpositions / 2.0) / matches) / 3;
        int prefix = 0;
        while (prefix < Math.min(4, Math.min(a.length(), b.length())) && a.charAt(prefix) == b.charAt(prefix)) prefix++;
        return jaro + prefix * 0.1 * (1 - jaro);
    }
}
