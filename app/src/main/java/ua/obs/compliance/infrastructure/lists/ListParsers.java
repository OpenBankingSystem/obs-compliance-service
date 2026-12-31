package ua.obs.compliance.infrastructure.lists;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import ua.obs.compliance.domain.ListedSubject;
import ua.obs.compliance.domain.SubjectKind;
import ua.obs.compliance.infrastructure.lists.XmlRecords.Node;

/** Official publication formats. Any malformed file fails as a whole. */
final class ListParsers {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    /** The EU also lists passports and identity cards; payments never carry them, but registration numbers they do. */
    private static final Set<String> EU_NUMBERS = Set.of("taxid", "regnumber", "fiscalcode", "swiftbic", "euvat", "tradelic", "other");
    private static final Set<String> OFAC_NUMBERS = Set.of("Tax ID No.", "Registration Number", "Business Registration Number", "Company Number", "SWIFT/BIC", "V.A.T. Number",
            "Registration ID", "Government Gazette Number", "Identification Number", "Unified Social Credit Code (USCC)", "Legal Entity Number", "Enterprise Number");
    private ListParsers() { }

    static List<ListedSubject> un(InputStream input) throws IOException {
        var result = new ArrayList<ListedSubject>();
        try (input) {
            XmlRecords.read(input, Set.of("INDIVIDUAL", "ENTITY"), entry -> {
                boolean person = entry.name().equals("INDIVIDUAL");
                var names = names(Stream.concat(Stream.of(join(entry.value("FIRST_NAME"), entry.value("SECOND_NAME"), entry.value("THIRD_NAME"), entry.value("FOURTH_NAME")),
                        entry.value("NAME_ORIGINAL_SCRIPT")), entry.all(person ? "INDIVIDUAL_ALIAS" : "ENTITY_ALIAS").stream().map(alias -> alias.value("ALIAS_NAME"))));
                var births = entry.all("INDIVIDUAL_DATE_OF_BIRTH").stream().map(date -> first(date.value("DATE"), date.value("YEAR"))).filter(value -> !value.isEmpty()).toList();
                result.add(new ListedSubject(first(entry.value("REFERENCE_NUMBER"), entry.value("DATAID")), person ? SubjectKind.PERSON : SubjectKind.ORGANISATION, names, Set.of(), births,
                        entry.value("UN_LIST_TYPE")));
            });
        }
        return result;
    }

    static List<ListedSubject> eu(InputStream input) throws IOException {
        var result = new ArrayList<ListedSubject>();
        try (input) {
            XmlRecords.read(input, Set.of("sanctionEntity"), entry -> {
                var type = entry.first("subjectType");
                var numbers = new LinkedHashSet<String>();
                for (var id : entry.all("identification")) if (EU_NUMBERS.contains(id.attribute("identificationTypeCode"))) numbers.add(first(id.attribute("number"), id.attribute("latinNumber")));
                result.add(new ListedSubject(first(entry.attribute("euReferenceNumber"), entry.attribute("logicalId")),
                        type != null && type.attribute("code").equals("person") ? SubjectKind.PERSON : SubjectKind.ORGANISATION,
                        names(entry.all("nameAlias").stream().map(alias -> first(alias.attribute("wholeName"), join(alias.attribute("firstName"), alias.attribute("middleName"), alias.attribute("lastName"))))),
                        numbers, entry.all("birthdate").stream().map(date -> first(date.attribute("birthdate"), date.attribute("year"))).filter(value -> !value.isEmpty()).toList(),
                        entry.children().stream().filter(node -> node.name().equals("regulation")).map(node -> node.attribute("programme")).findFirst().orElse("")));
            });
        }
        return result;
    }

    static List<ListedSubject> ofac(InputStream input) throws IOException {
        var result = new ArrayList<ListedSubject>();
        try (input) {
            XmlRecords.read(input, Set.of("sdnEntry"), entry -> {
                var kind = switch (entry.value("sdnType")) {
                    case "Individual" -> SubjectKind.PERSON;
                    case "Entity" -> SubjectKind.ORGANISATION;
                    default -> SubjectKind.OTHER;
                };
                // Weak aliases are single nicknames that OFAC itself does not expect to be screened by name.
                var names = names(Stream.concat(Stream.of(join(entry.value("firstName"), entry.value("lastName"))), children(entry, "akaList")
                        .filter(aka -> !aka.value("category").equals("weak")).map(aka -> join(aka.value("firstName"), aka.value("lastName")))));
                var numbers = new LinkedHashSet<String>();
                children(entry, "idList").filter(id -> OFAC_NUMBERS.contains(id.value("idType"))).forEach(id -> numbers.add(id.value("idNumber")));
                result.add(new ListedSubject(entry.value("uid"), kind, names, numbers, children(entry, "dateOfBirthList").map(date -> date.value("dateOfBirth")).filter(value -> !value.isEmpty()).toList(),
                        String.join(", ", children(entry, "programList").map(Node::text).toList())));
            });
        }
        return result;
    }

    /** Answer of GET /v2/subjects of the State Sanctions Register, one file for individuals and one for legal entities. */
    static List<ListedSubject> nsdc(InputStream input, SubjectKind kind) throws IOException {
        var result = new ArrayList<ListedSubject>();
        try (input) {
            var root = JSON.readTree(input);
            if (!root.isArray()) throw new IOException("Expected an array of subjects");
            for (var item : root) {
                // Expired and excluded subjects stay in the register for history.
                if (Set.of("expired", "excluded").contains(item.path("status").asString(""))) continue;
                var numbers = new LinkedHashSet<String>();
                for (var id : item.path("identifiers")) numbers.addAll(List.of(id.path("code").asString("").split(";")));
                var births = texts(item.path("bd"));
                result.add(new ListedSubject(item.path("sid").asString(""), kind, names(Stream.of(texts(item.path("name")), texts(item.path("translit")), texts(item.path("aliases")))
                        .flatMap(List::stream).flatMap(ListParsers::variants)), numbers, births, "UA-SA1644"));
            }
        } catch (JacksonException damaged) { throw new IOException("Malformed JSON", damaged); }
        return result;
    }

    /** The bank's own list: UTF-8, semicolons, a header line, several values in one cell separated by "|". */
    static List<ListedSubject> bank(InputStream input) throws IOException {
        var lines = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8.newDecoder()));
        var header = lines.readLine();
        if (header == null || !header.replace("\uFEFF", "").strip().equals("id;kind;names;identifiers;reason")) throw new IOException("Unexpected header");
        var result = new ArrayList<ListedSubject>();
        for (String line; (line = lines.readLine()) != null;) {
            if (line.isBlank()) continue;
            var cells = line.split(";", -1);
            if (cells.length != 5) throw new IOException("Expected 5 columns");
            result.add(new ListedSubject(cells[0].strip(), SubjectKind.valueOf(cells[1].strip()), names(Stream.of(cells[2].split("\\|"))), Set.of(cells[3].isBlank() ? new String[0]
                    : Stream.of(cells[3].split("\\|")).map(String::strip).distinct().toArray(String[]::new)), List.of(), cells[4].strip()));
        }
        return result;
    }

    /** "Name (Name in Russian, Name in English)" holds three names. */
    private static Stream<String> variants(String value) {
        int open = value.indexOf('(');
        if (open < 1 || !value.endsWith(")")) return Stream.of(value);
        return Stream.concat(Stream.of(value.substring(0, open)), Stream.of(value.substring(open + 1, value.length() - 1).split(",")));
    }
    private static List<String> texts(JsonNode node) {
        if (node.isArray()) return node.valueStream().flatMap(item -> texts(item).stream()).toList();
        var text = node.isString() || node.isNumber() ? node.asString().strip() : "";
        return text.isEmpty() ? List.of() : List.of(text);
    }
    private static List<String> names(Stream<String> values) {
        return new ArrayList<>(values.map(String::strip).filter(value -> !value.isEmpty() && value.length() <= 1000).collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new)));
    }
    private static Stream<Node> children(Node entry, String list) { var node = entry.first(list); return node == null ? Stream.of() : node.children().stream(); }
    private static String join(String... parts) { return String.join(" ", Stream.of(parts).filter(part -> !part.isBlank()).toList()); }
    private static String first(String preferred, String other) { return preferred.isBlank() ? other : preferred; }
}
