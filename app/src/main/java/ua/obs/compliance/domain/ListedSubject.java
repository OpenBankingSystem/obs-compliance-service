package ua.obs.compliance.domain;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** One entry of a list with every name and official number it is known under. The first name is the main one. */
public record ListedSubject(String sourceId, SubjectKind kind, List<String> names, Set<String> identifiers, List<String> birthDates, String program) {
    public ListedSubject {
        if (sourceId == null || sourceId.isBlank() || sourceId.length() > 128 || names.isEmpty()) throw new IllegalArgumentException("Incomplete list entry");
        names = List.copyOf(names);
        birthDates = List.copyOf(birthDates);
        var usable = new LinkedHashSet<String>();
        for (var identifier : identifiers) {
            var value = Identifiers.normalize(identifier);
            if (value != null) usable.add(value);
        }
        identifiers = Set.copyOf(usable);
        program = program == null ? "" : program;
    }
}
