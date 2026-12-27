package ua.obs.compliance.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NameSimilarityTest {
    private static final double REVIEW = 0.88;

    @Test void alphabetOrderAccentsAndLegalFormDoNotMatter() {
        assertThat(NameKey.of("ТОВ «Північний Вітер»")).isEqualTo(NameKey.of("Pivnichnyi VITER, LLC"));
        assertThat(NameKey.of("Товариство з обмеженою відповідальністю \"Північний вітер\"")).isEqualTo(NameKey.of("TOV Pivnichnyi Viter"));
        assertThat(NameKey.of("Forces Démocratiques")).isEqualTo(NameKey.of("DEMOCRATIQUES FORCES"));
        assertThat(NameKey.of("Юрій Їжак").text()).isEqualTo("IURII IZHAK");
        assertThat(NameKey.of("Company Limited").empty()).as("a name made only of legal words stays comparable").isFalse();
    }
    @Test void findsPeopleDespiteTyposAndMissingPatronymic() {
        assertThat(person("Ivan Petrenko", "ПЕТРЕНКО Іван Степанович")).isGreaterThan(REVIEW);
        assertThat(person("Ivann Petrenko", "Ivan Petrenko")).isGreaterThan(REVIEW);
        assertThat(person("Abdulkhaliq Al-Huthi", "Abd al-Khaliq AL-HUTHI")).as("joined words are a known gap covered by list aliases").isLessThan(REVIEW);
        assertThat(person("Ivan Petrenko", "Ivan Savchenko")).isLessThan(REVIEW);
        assertThat(person("Ivan Petrenko", "Oleh Petrenko")).isLessThan(REVIEW);
        assertThat(person("Сергій Мельник", "Serhii Melnychuk")).as("another ending, another surname").isZero();
        assertThat(person("Petrenko", "Ivan Petrenko")).as("a surname alone proves nothing").isZero();
        assertThat(person("I Petrenko", "Ivan Petrenko")).isGreaterThan(REVIEW);
    }
    @Test void organisationsNeedMostOfTheName() {
        assertThat(organisation("North Wind Trading", "NORTH WIND TRADING LLC")).isEqualTo(1);
        assertThat(organisation("North Wind", "North Wind International Shipping Agency")).isZero();
        assertThat(organisation("Nort Wind Trading", "North Wind Trading")).isGreaterThan(REVIEW);
        assertThat(organisation("Gazprombank", "GAZPROMBANK JOINT STOCK COMPANY")).isEqualTo(1);
        assertThat(organisation("Gazprombank", "OOO GAZPROMMASH")).isZero();
        assertThat(organisation("Alibaba Group", "BU ALI GROUP")).isZero();
        assertThat(NameKey.variants("Газпромбанк").stream().map(NameKey::text)).containsExactly("HAZPROMBANK", "GAZPROMBANK");
        assertThat(organisation("Commerzbank", "Commerce Bank of Syria")).isZero();
    }
    @Test void numbersAreComparedOnlyWhenSpecific() {
        assertThat(Identifiers.normalize("12-345-678")).isEqualTo("12345678");
        assertThat(Identifiers.normalize("COBADEFFXXX")).isEqualTo(Identifiers.normalize("COBADEFF"));
        for (var useless : new String[] {"1234567", "00000000", "UNKNOWN NUMBER", "", null}) assertThat(Identifiers.normalize(useless)).as("%s", useless).isNull();
    }
    private static double person(String left, String right) { return NameSimilarity.score(NameKey.of(left), NameKey.of(right), SubjectKind.PERSON); }
    private static double organisation(String left, String right) { return NameSimilarity.score(NameKey.of(left), NameKey.of(right), SubjectKind.ORGANISATION); }
}
