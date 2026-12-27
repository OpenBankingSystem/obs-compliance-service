package ua.obs.compliance.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** A name reduced to sorted Latin words, so that alphabet, order, accents, punctuation and legal form do not matter. */
public record NameKey(List<String> words) {
    /** Letters that Russian names romanize differently from the Ukrainian table below. */
    private static final Map<Character, String> RUSSIAN = Map.of('Г', "G", 'И', "I", 'Й', "Y", 'Ю', "YU", 'Я', "YA");
    private static final java.util.regex.Pattern LEGAL_PHRASES = java.util.regex.Pattern.compile(
            "\\b((PUBLIC|PRIVATE|OPEN|CLOSED)\\W+)?JOINT\\W+STOCK\\b|\\bLIMITED\\W+LIABILITY\\b|\\bSP\\W+Z\\W*O\\W*O\\b");
    /** Ukrainian passport transliteration, extended with Russian letters. */
    private static final Map<Character, String> LATIN = Map.ofEntries(Map.entry('А', "A"), Map.entry('Б', "B"), Map.entry('В', "V"), Map.entry('Г', "H"),
            Map.entry('Ґ', "G"), Map.entry('Д', "D"), Map.entry('Е', "E"), Map.entry('Є', "IE"), Map.entry('Ж', "ZH"), Map.entry('З', "Z"), Map.entry('И', "Y"),
            Map.entry('І', "I"), Map.entry('Ї', "I"), Map.entry('Й', "I"), Map.entry('К', "K"), Map.entry('Л', "L"), Map.entry('М', "M"), Map.entry('Н', "N"),
            Map.entry('О', "O"), Map.entry('П', "P"), Map.entry('Р', "R"), Map.entry('С', "S"), Map.entry('Т', "T"), Map.entry('У', "U"), Map.entry('Ф', "F"),
            Map.entry('Х', "KH"), Map.entry('Ц', "TS"), Map.entry('Ч', "CH"), Map.entry('Ш', "SH"), Map.entry('Щ', "SHCH"), Map.entry('Ь', ""), Map.entry('Ю', "IU"),
            Map.entry('Я', "IA"), Map.entry('Ы', "Y"), Map.entry('Э', "E"), Map.entry('Ё', "E"), Map.entry('Ъ', ""));
    private static final Set<String> LEGAL_FORMS = Set.of("TOV", "OOO", "PAT", "PRAT", "VAT", "ZAT", "AT", "AO", "OAO", "ZAO", "PAO", "PP", "FOP", "DP", "LLC", "LTD", "LIMITED",
            "GMBH", "AG", "INC", "CORP", "CORPORATION", "CO", "COMPANY", "PLC", "SA", "SAS", "SARL", "SRL", "SPA", "BV", "NV", "OY", "AB", "AS", "KG", "JSC", "PJSC", "OJSC",
            "CJSC", "SP", "ZOO", "OOD", "EOOD", "DOO", "FZE", "FZCO", "FZ", "PTE", "PTY", "BHD", "SDN", "THE");
    /** Written-out Ukrainian and Russian legal forms, already transliterated. */
    private static final Set<String> LEGAL_WORDS = Set.of("TOVARYSTVO", "OBMEZHENOIU", "VIDPOVIDALNISTIU", "PUBLICHNE", "PRYVATNE", "AKTSIONERNE", "PIDPRYIEMSTVO",
            "OBSHCHESTVO", "OHRANYCHENNOI", "OTVETSTVENNOSTIU", "PUBLYCHNOE", "AKTSYONERNOE", "ZAKRYTOE", "OTKRYTOE", "Z", "S");
    public NameKey { words = List.copyOf(words); }

    public static NameKey of(String name) { return of(name, false); }

    /** A Cyrillic name can be romanized by Ukrainian or by Russian rules; a Latin one has a single key. */
    public static Set<NameKey> variants(String name) {
        var keys = new java.util.LinkedHashSet<>(List.of(of(name, false), of(name, true)));
        keys.removeIf(NameKey::empty);
        return keys;
    }

    private static NameKey of(String name, boolean russian) {
        var latin = new StringBuilder();
        // Й and Ї decompose into a letter and an accent, so Cyrillic is translated before accents are removed.
        for (char c : name.toUpperCase(Locale.ROOT).toCharArray()) {
            var letters = russian && RUSSIAN.containsKey(c) ? RUSSIAN.get(c) : LATIN.get(c);
            if (letters != null) latin.append(letters);
            else if ("'’ʼ`‘\"«»“”„".indexOf(c) < 0) latin.append(c);
        }
        var plain = Normalizer.normalize(latin, Normalizer.Form.NFKD).replaceAll("\\p{M}", "").replace("Ł", "L").replace("Ø", "O").replace("Đ", "D")
                .replace("ß", "SS").replace("Æ", "AE").replace("Œ", "OE").replace("ı", "I");
        var shortened = LEGAL_PHRASES.matcher(plain).replaceAll(" ");
        if (!shortened.isBlank()) plain = shortened;
        var words = new ArrayList<String>();
        for (var word : plain.split("[^\\p{L}\\p{N}]+")) if (!word.isEmpty()) words.add(word);
        var significant = words.stream().filter(word -> !LEGAL_FORMS.contains(word) && !LEGAL_WORDS.contains(word)).toList();
        var kept = new ArrayList<>(significant.isEmpty() ? words : significant);
        Collections.sort(kept);
        return new NameKey(kept);
    }
    public static NameKey parse(String text) { return new NameKey(List.of(text.split(" "))); }

    public String text() { return String.join(" ", words); }
    public boolean empty() { return words.isEmpty(); }
    int letters() { return words.stream().mapToInt(String::length).sum(); }
}
