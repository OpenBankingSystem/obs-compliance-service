package ua.obs.compliance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.NettyChannelBuilder;
import io.grpc.protobuf.StatusProto;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import ua.obs.compliance.api.v1.*;
import ua.obs.compliance.application.ListImport;

/** Real PostgreSQL, migrations, mTLS and files in the official formats with invented subjects. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ComplianceIntegrationTest {
    private static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");
    private static final TlsTestMaterial tls;
    private static final Path directory;
    private static final KeyPair signer;
    private static final long ACQUIRED = Instant.now().minusSeconds(120).getEpochSecond();
    private static final String EMPLOYEE = UUID.randomUUID().toString(), CLIENT = UUID.randomUUID().toString();
    static {
        try {
            signer = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            tls = new TlsTestMaterial();
            directory = Files.createTempDirectory("obs-compliance-lists-");
            postgres.start();
        } catch (Exception failure) { throw new ExceptionInInitializerError(failure); }
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.grpc.server.port", () -> 0);
        registry.add("obs.audit.relay-enabled", () -> false);
        registry.add("compliance.lists.import-enabled", () -> false);
        registry.add("compliance.lists.directory", directory::toString);
        registry.add("compliance.lists.public-key", () -> Base64.getEncoder().encodeToString(signer.getPublic().getEncoded()));
        registry.add("compliance.grpc.screening-callers", () -> "spiffe://obs.test/payment-service");
        registry.add("compliance.grpc.reviewers", () -> "spiffe://obs.test/backoffice-service");
        registry.add("spring.ssl.bundle.pem.grpc-server.keystore.certificate", () -> tls.authorized.certificate().toString());
        registry.add("spring.ssl.bundle.pem.grpc-server.keystore.private-key", () -> tls.authorized.key().toString());
        registry.add("spring.ssl.bundle.pem.grpc-server.truststore.certificate", () -> tls.caCertificate.toString());
    }
    @Autowired JdbcTemplate sql;
    @Autowired ListImport lists;
    @Autowired GrpcServerLifecycle grpc;
    private final List<ManagedChannel> channels = new ArrayList<>();

    @BeforeEach void reset() throws Exception {
        sql.execute("TRUNCATE compliance.lists, compliance.cases, compliance.screenings, compliance.audit_outbox CASCADE");
        try (var files = Files.list(directory)) { for (var file : files.toList()) Files.delete(file); }
        nsdc("active", "Іваненко Степан Олегович (Иваненко Степан Олегович, Ivanenko Stepan)");
        write("un.xml", """
                <?xml version="1.0" encoding="UTF-8"?><CONSOLIDATED_LIST><INDIVIDUALS><INDIVIDUAL><DATAID>1</DATAID><FIRST_NAME>TESTAN</FIRST_NAME><SECOND_NAME>FICTIVUS</SECOND_NAME>
                <UN_LIST_TYPE>TEST</UN_LIST_TYPE><REFERENCE_NUMBER>TEi.001</REFERENCE_NUMBER><INDIVIDUAL_ALIAS><QUALITY>Good</QUALITY><ALIAS_NAME>Marcus Exemplar</ALIAS_NAME></INDIVIDUAL_ALIAS>
                <INDIVIDUAL_ALIAS><QUALITY/><ALIAS_NAME/></INDIVIDUAL_ALIAS><INDIVIDUAL_DATE_OF_BIRTH><DATE>1970-01-01</DATE></INDIVIDUAL_DATE_OF_BIRTH></INDIVIDUAL></INDIVIDUALS><ENTITIES/></CONSOLIDATED_LIST>""");
        write("eu.xml", """
                <?xml version="1.0" encoding="UTF-8"?><export xmlns="http://eu.europa.ec/fpi/fsd/export"><sanctionEntity euReferenceNumber="EU.1.1" logicalId="1"><regulation programme="TEST"/>
                <subjectType code="enterprise"/><nameAlias wholeName="North Wind Trading Ltd"/><identification identificationTypeCode="regnumber" number="HRB-7788990"/></sanctionEntity></export>""");
        write("ofac.xml", """
                <?xml version="1.0"?><sdnList xmlns="https://example.test"><sdnEntry><uid>7</uid><lastName>TESTBANK OF NOWHERE</lastName><sdnType>Entity</sdnType><programList><program>TEST</program></programList>
                <idList><id><uid>8</uid><idType>SWIFT/BIC</idType><idNumber>TBNWXX22</idNumber></id></idList><akaList><aka><category>weak</category><lastName>GLOBAL</lastName></aka></akaList></sdnEntry></sdnList>""");
        for (var list : List.of("UA_NSDC", "UN", "EU", "OFAC")) sign(list, 1, ACQUIRED, 1);
        lists.run();
    }
    @AfterEach void closeChannels() { channels.forEach(ManagedChannel::shutdownNow); }
    @AfterAll static void close() { postgres.stop(); }

    @Test void findsListedPartiesByNameAliasAndNumberInEveryFormat() {
        assertThat(screen("clean", party("ТОВ Звичайний Партнер"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_CLEAR);
        assertThat(screen("nsdc", party("STEPAN IVANENKO"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);
        assertThat(screen("un", party("Exemplar Markus"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);
        assertThat(screen("eu", party("NORTH WIND TRADING"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);
        assertThat(screen("eu-number", party("Renamed Company").toBuilder().addIdentifiers("HRB 7788990").build())).isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);
        assertThat(screen("ofac-bic", party("Any name").toBuilder().addIdentifiers("TBNWXX22XXX").build())).isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);
        assertThat(screen("weak", party("Global"))).as("weak aliases are ignored").isEqualTo(ScreeningStatus.SCREENING_STATUS_CLEAR);
        assertThat(screen("country", party("Clean Name").toBuilder().setCountry("RU").build())).isEqualTo(ScreeningStatus.SCREENING_STATUS_BLOCKED);
        var match = cases(CaseState.CASE_STATE_OPEN).stream().filter(value -> value.getSubjectId().equals("eu-number")).findFirst().orElseThrow().getMatches(0);
        assertThat(match.getMatchedBy()).isEqualTo("IDENTIFIER");
        assertThat(match.getList() + " " + match.getSourceId() + " " + match.getListedName()).isEqualTo("EU EU.1.1 North Wind Trading Ltd");
    }

    @Test void anOfficerDecidesOnceAndANewMatchReopensTheCase() throws Exception {
        assertThat(screen("p1", party("Stepan Ivanenko"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);
        assertThat(screen("p1", party("Stepan Ivanenko"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);
        var opened = cases(CaseState.CASE_STATE_OPEN);
        assertThat(opened).as("one case for a repeated check").hasSize(1);
        var id = opened.getFirst().getId();
        reason(() -> decide(id, 1, CaseState.CASE_STATE_CLEARED, "short"), Status.Code.INVALID_ARGUMENT, "REASON_REQUIRED");
        reason(() -> decide(id, 9, CaseState.CASE_STATE_CLEARED, "Different date of birth"), Status.Code.ABORTED, "REVISION_CONFLICT");
        assertThat(decide(id, 1, CaseState.CASE_STATE_CLEARED, "Different date of birth").getDecidedBy()).isEqualTo(EMPLOYEE);
        reason(() -> decide(id, 2, CaseState.CASE_STATE_CONFIRMED, "Changed my mind later"), Status.Code.FAILED_PRECONDITION, "CASE_ALREADY_DECIDED");
        assertThat(screen("p1", party("Stepan Ivanenko"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_CLEAR);
        assertThat(screen("p2", party("Stepan Ivanenko"))).as("the decision covers one operation").isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);

        write("bank.csv", "id;kind;names;identifiers;reason\nB-1;PERSON;Stepan Ivanenko|Степан Іваненко;1234509876;Internal decision\n");
        sign("BANK", 1, ACQUIRED, 1);
        lists.run();
        assertThat(screen("p1", party("Stepan Ivanenko"))).as("the officer has not seen the new entry").isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);
        assertThat(decide(id, 3, CaseState.CASE_STATE_CONFIRMED, "Confirmed by the bank's own list").getMatchesCount()).isEqualTo(2);
        assertThat(screen("p1", party("Stepan Ivanenko"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_BLOCKED);
        assertThat(sql.queryForList("SELECT payload FROM compliance.audit_outbox ORDER BY sequence", String.class)).hasSize(5).noneMatch(event -> event.contains("vanenko"));
        assertThat(sql.queryForObject("SELECT list_versions->>'BANK' FROM compliance.screenings ORDER BY screening_id DESC LIMIT 1", String.class)).isEqualTo("1");
    }

    @Test void sameSourceIdWithNewIdentifierEvidenceMustBeReviewedAgain() throws Exception {
        var beneficiary = party("North Wind Trading").toBuilder().addIdentifiers("HRB 22334455").build();
        assertThat(screen("changed-id", beneficiary)).isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);
        var found = cases(CaseState.CASE_STATE_OPEN).getFirst();
        assertThat(found.getMatches(0).getMatchedBy()).isEqualTo("NAME");
        decide(found.getId(), 1, CaseState.CASE_STATE_CLEARED, "Different registration number");
        assertThat(screen("changed-id", beneficiary)).isEqualTo(ScreeningStatus.SCREENING_STATUS_CLEAR);
        var eu = directory.resolve("eu.xml");
        write("eu.xml", Files.readString(eu).replace("HRB-7788990", "HRB-22334455"));
        sign("EU", 2, ACQUIRED + 10, 1);
        lists.run();
        assertThat(screen("changed-id", beneficiary)).isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);
        assertThat(cases(CaseState.CASE_STATE_OPEN).getFirst().getMatches(0).getMatchedBy()).isEqualTo("IDENTIFIER");
    }

    @Test void unsignedLegacyTimestampsNeverBecomeTrustedThroughMigration() {
        sql.execute("CREATE DATABASE legacy_lists");
        var url = postgres.getJdbcUrl().replace("/" + postgres.getDatabaseName(), "/legacy_lists");
        var flyway = org.flywaydb.core.Flyway.configure().dataSource(url, postgres.getUsername(), postgres.getPassword())
                .schemas("compliance").defaultSchema("compliance");
        flyway.target("1").load().migrate();
        var old = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(url, postgres.getUsername(), postgres.getPassword()));
        old.update("INSERT INTO compliance.lists (list_code, version, subjects, obtained_at) VALUES ('UN', 3, 1, now())");
        flyway.target("2").load().migrate();
        assertThat(old.queryForObject("""
                SELECT count(*) FROM compliance.lists WHERE list_code = 'UN' AND version = 3 AND source_version = 0
                    AND signing_key IS NULL AND last_error = 'UNVERIFIED_LIST'
                """, Integer.class)).isOne();
    }

    @Test void answersNothingWithoutFreshRequiredLists() throws Exception {
        assertThat(screen("first", party("Anyone Else"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_CLEAR);
        var file = directory.resolve("un.xml");
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(Duration.ofDays(8))));
        lists.run();
        assertThat(list("UN").getFresh()).isTrue();
        assertThat(list("UN").getObtainedAt().getSeconds()).isEqualTo(ACQUIRED);
        sign("UN", 2, Instant.now().minus(Duration.ofDays(8)).getEpochSecond(), 1);
        Files.setLastModifiedTime(file, FileTime.from(Instant.now()));
        lists.run();
        refused("UN", "STALE_LIST");
        assertThat(list("UN").getObtainedAt().getSeconds()).isEqualTo(ACQUIRED);
        sign("UN", 2, ACQUIRED + 5, 1);
        lists.run();
        assertThat(list("UN").getVersion()).as("same content, new signed delivery").isEqualTo(1);
        assertThat(list("UN").getObtainedAt().getSeconds()).isEqualTo(ACQUIRED + 5);
        assertThat(screen("fresh", party("Anyone Else"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_CLEAR);
        assertThat(sql.queryForList("""
                SELECT list_deliveries -> 'UN' ->> 'sourceVersion' FROM compliance.screenings
                WHERE list_versions ->> 'UN' = '1' ORDER BY screening_id
                """, String.class)).containsExactly("1", "2");
        sql.update("UPDATE compliance.lists SET obtained_at = NULL WHERE list_code = 'UA_NSDC'");
        reason(() -> screen("missing", party("Anyone")), Status.Code.FAILED_PRECONDITION, "LISTS_NOT_READY");
    }

    @Test void restoringTheOldDeliveryAfterARejectedUpdateDoesNotReenablePayments() throws Exception {
        var path = directory.resolve("un.xml");
        var original = Files.readAllBytes(path);
        Files.delete(path);
        lists.run();
        refused("UN", "INCOMPLETE_FILES");
        Files.write(path, original);
        lists.run();
        refused("UN", "NEW_DELIVERY_REQUIRED");
        sign("UN", 2, ACQUIRED + 20, 1);
        lists.run();
        assertThat(screen("checked-again", party("Anyone Else"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_CLEAR);
    }

    @Test void preventsBackdatingFutureDatesAndReuseOfSourceVersions() throws Exception {
        sign("UN", 2, ACQUIRED + 20, 1);
        lists.run();
        assertThat(list("UN").getFresh()).isTrue();
        for (var invalid : List.of(new long[]{1, ACQUIRED + 30}, new long[]{3, ACQUIRED + 10})) {
            sign("UN", invalid[0], invalid[1], 1);
            lists.run();
            refused("UN", "LIST_ROLLBACK");
        }
        sign("UN", 2, ACQUIRED + 25, 1);
        lists.run();
        refused("UN", "VERSION_CONFLICT");
        sign("UN", 3, Instant.now().plusSeconds(3600).getEpochSecond(), 1);
        lists.run();
        refused("UN", "FUTURE_LIST");
        var file = directory.resolve("un.xml");
        Files.writeString(file, Files.readString(file).replace("TESTAN", "CHANGED"));
        sign("UN", 2, ACQUIRED + 20, 1);
        lists.run();
        refused("UN", "VERSION_CONFLICT");
        sign("UN", 3, ACQUIRED + 30, 1);
        lists.run();
        assertThat(list("UN").getFresh()).isTrue();
        assertThat(list("UN").getVersion()).isEqualTo(2);
        assertThat(list("UN").getObtainedAt().getSeconds()).isEqualTo(ACQUIRED + 30);
    }

    @Test void signaturesCountsAndEveryPartAreMandatory() throws Exception {
        var signature = directory.resolve("ua_nsdc.manifest.sig");
        var proof = Files.readAllBytes(signature);
        proof[0] ^= 0x1;
        Files.write(signature, proof);
        lists.run();
        refused("UA_NSDC", "INVALID_LIST_SIGNATURE");
        sign("UA_NSDC", 2, ACQUIRED + 10, 2);
        lists.run();
        refused("UA_NSDC", "SUBJECT_COUNT_MISMATCH");
        sign("UA_NSDC", 2, ACQUIRED + 10, 1);
        Files.writeString(directory.resolve("ua_nsdc_legal.json"), "[]");
        lists.run();
        refused("UA_NSDC", "LIST_HASH_MISMATCH");
        sign("UA_NSDC", 2, ACQUIRED + 10, 1);
        lists.run();
        refused("UA_NSDC", "EMPTY_LIST");
        Files.delete(signature);
        lists.run();
        refused("UA_NSDC", "INCOMPLETE_FILES");
        assertThat(list("UA_NSDC").getVersion()).isEqualTo(1);
        assertThat(sql.queryForObject("SELECT count(*) FROM compliance.listed_subjects WHERE list_code = 'UA_NSDC'", Integer.class)).isEqualTo(2);
        assertThat(sql.queryForObject("SELECT count(*) FROM compliance.screenings", Integer.class)).isZero();
    }

    @Test void cachedStatusCannotAuthorizeAgainstLegacyOrUntrustedData() {
        sql.update("UPDATE compliance.lists SET signing_key = 'previous-key' WHERE list_code = 'UN'");
        reason(() -> screen("rotated", party("Anyone")), Status.Code.FAILED_PRECONDITION, "LISTS_NOT_READY");
        sql.update("UPDATE compliance.lists SET source_version = 0, signing_key = NULL WHERE list_code = 'UN'");
        reason(() -> screen("legacy", party("Anyone")), Status.Code.FAILED_PRECONDITION, "LISTS_NOT_READY");
        lists.run();
        assertThat(screen("revalidated", party("Anyone"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_CLEAR);
        sql.update("UPDATE compliance.lists SET obtained_at = now() - interval '8 days' WHERE list_code = 'UN'");
        reason(() -> screen("elapsed", party("Anyone")), Status.Code.FAILED_PRECONDITION, "LISTS_NOT_READY");
    }

    private void refused(String code, String error) {
        assertThat(list(code).getFresh()).isFalse();
        assertThat(list(code).getLastError()).isEqualTo(error);
        reason(() -> screen("unverified", party("Anyone")), Status.Code.FAILED_PRECONDITION, "LISTS_NOT_READY");
    }

    @Test void damagedDeliveriesKeepThePreviousList() throws Exception {
        var full = Files.readString(directory.resolve("eu.xml"));
        write("eu.xml", full.substring(0, full.length() - 40));
        sign("EU", 2, ACQUIRED, 1);
        lists.run();
        assertThat(list("EU").getLastError()).isEqualTo("DAMAGED_FILE");
        assertThat(screen("eu", party("North Wind Trading"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);
        write("eu.xml", full);
        sign("EU", 2, ACQUIRED, 1);
        lists.run();
        assertThat(list("EU").hasLastError()).isFalse();

        nsdc("active", IntStream.range(0, 10).mapToObj(i -> "Особа Номер" + i).toArray(String[]::new));
        sign("UA_NSDC", 2, ACQUIRED, 10);
        lists.run();
        assertThat(list("UA_NSDC").getVersion()).isEqualTo(2);
        nsdc("active", "Єдина Особа");
        sign("UA_NSDC", 3, ACQUIRED, 1);
        lists.run();
        assertThat(list("UA_NSDC").getLastError()).isEqualTo("SUSPICIOUS_SHRINK");
        assertThat(list("UA_NSDC").getSubjects()).isEqualTo(11);
        Files.delete(directory.resolve("ua_nsdc_legal.json"));
        lists.run();
        assertThat(list("UA_NSDC").getLastError()).isEqualTo("INCOMPLETE_FILES");
    }

    @Test void excludedSubjectsAndExternalEntitiesAreIgnored() throws Exception {
        sql.execute("TRUNCATE compliance.lists CASCADE");
        nsdc("active", "Іваненко Степан", "Fictional Person");
        var json = directory.resolve("ua_nsdc_individual.json");
        Files.writeString(json, Files.readString(json).replaceFirst("active", "excluded"));
        sign("UA_NSDC", 2, ACQUIRED, 1);
        lists.run();
        assertThat(screen("excluded", party("Stepan Ivanenko"))).isEqualTo(ScreeningStatus.SCREENING_STATUS_CLEAR);
        write("un.xml", "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><CONSOLIDATED_LIST><INDIVIDUAL><DATAID>1</DATAID><FIRST_NAME>&e;</FIRST_NAME></INDIVIDUAL></CONSOLIDATED_LIST>");
        sign("UN", 2, ACQUIRED, 1);
        lists.run();
        assertThat(list("UN").getLastError()).isEqualTo("DAMAGED_FILE");
    }

    @Test void callersAreSeparatedAndConcurrentChecksOpenOneCase() throws Exception {
        assertThatThrownBy(() -> ScreeningServiceGrpc.newBlockingStub(channel(tls.authorized)).screen(request("x", party("A B")))).satisfies(denied());
        assertThatThrownBy(() -> ComplianceReviewServiceGrpc.newBlockingStub(channel(tls.reader)).listCases(ListCasesRequest.newBuilder().setEmployeeId(EMPLOYEE).build())).satisfies(denied());
        assertThatThrownBy(() -> ScreeningServiceGrpc.newBlockingStub(channel(tls.denied)).screen(request("x", party("A B")))).satisfies(denied());
        Callable<ScreeningStatus> check = () -> screen("same", party("Stepan Ivanenko"));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (var answer : pool.invokeAll(java.util.Collections.nCopies(6, check))) assertThat(answer.get()).isEqualTo(ScreeningStatus.SCREENING_STATUS_REVIEW);
        }
        assertThat(cases(CaseState.CASE_STATE_OPEN)).hasSize(1);
        screen("other", party("Testan Fictivus"));
        var first = review().listCases(ListCasesRequest.newBuilder().setEmployeeId(EMPLOYEE).setPageSize(1).build());
        assertThat(first.getCases(0).getSubjectId()).isEqualTo("other");
        assertThat(review().listCases(ListCasesRequest.newBuilder().setEmployeeId(EMPLOYEE).setPageSize(1).setPageToken(first.getNextPageToken()).build()).getCases(0).getSubjectId()).isEqualTo("same");
    }

    private ScreeningStatus screen(String subject, Party... parties) { return ScreeningServiceGrpc.newBlockingStub(channel(tls.reader)).withDeadlineAfter(10, TimeUnit.SECONDS).screen(request(subject, parties)).getStatus(); }
    private static ScreenRequest request(String subject, Party... parties) {
        return ScreenRequest.newBuilder().setClientId(CLIENT).setSubjectType("PAYMENT").setSubjectId(subject).addAllParties(List.of(parties)).build();
    }
    private static Party party(String name) { return Party.newBuilder().setRole("beneficiary").setName(name).build(); }
    private ComplianceReviewServiceGrpc.ComplianceReviewServiceBlockingStub review() { return ComplianceReviewServiceGrpc.newBlockingStub(channel(tls.authorized)).withDeadlineAfter(10, TimeUnit.SECONDS); }
    private List<Case> cases(CaseState state) { return review().listCases(ListCasesRequest.newBuilder().setEmployeeId(EMPLOYEE).setState(state).build()).getCasesList(); }
    private Case decide(String id, long revision, CaseState decision, String why) {
        return review().decideCase(DecideCaseRequest.newBuilder().setEmployeeId(EMPLOYEE).setCaseId(id).setExpectedRevision(revision).setDecision(decision).setReason(why).build());
    }
    private SanctionsList list(String code) {
        return review().listLists(ListListsRequest.newBuilder().setEmployeeId(EMPLOYEE).build()).getListsList().stream().filter(value -> value.getCode().equals(code)).findFirst().orElseThrow();
    }
    private ManagedChannel channel(TlsTestMaterial.Leaf leaf) {
        try {
            var channel = NettyChannelBuilder.forAddress("localhost", grpc.getPort()).sslContext(GrpcSslContexts.forClient().trustManager(tls.caCertificate.toFile())
                    .keyManager(leaf.certificate().toFile(), leaf.key().toFile()).build()).build();
            channels.add(channel);
            return channel;
        } catch (Exception failure) { throw new IllegalStateException(failure); }
    }
    private static java.util.function.Consumer<Throwable> denied() { return failure -> assertThat(Status.fromThrowable(failure).getCode()).isEqualTo(Status.Code.PERMISSION_DENIED); }
    private static void reason(ThrowingCallable call, Status.Code code, String reason) {
        assertThatThrownBy(call).satisfies(failure -> {
            assertThat(Status.fromThrowable(failure).getCode()).isEqualTo(code);
            assertThat(StatusProto.fromThrowable(failure).getDetails(0).unpack(com.google.rpc.ErrorInfo.class).getReason()).isEqualTo(reason);
        });
    }
    private static void nsdc(String status, String... names) throws Exception {
        var items = new ArrayList<String>();
        for (int i = 0; i < names.length; i++) items.add("{\"sid\":\"%d\",\"status\":\"%s\",\"name\":\"%s\",\"translit\":\"\",\"aliases\":null,\"bd\":\"1980-02-03\",\"identifiers\":[{\"id\":\"tax:rnokpp\",\"code\":\"%d\"}]}"
                .formatted(i, status, names[i], 3000000001L + i));
        write("ua_nsdc_individual.json", "[" + String.join(",", items) + "]");
        write("ua_nsdc_legal.json", "[{\"sid\":\"L1\",\"status\":\"active\",\"name\":\"Вигадане Підприємство Омега\",\"identifiers\":[]}]");
    }
    private static void sign(String code, long version, long acquired, int count) throws Exception {
        var stem = code.toLowerCase(Locale.ROOT);
        var filenames = switch (code) {
            case "UA_NSDC" -> List.of("ua_nsdc_individual.json", "ua_nsdc_legal.json");
            case "BANK" -> List.of("bank.csv");
            default -> List.of(stem + ".xml");
        };
        var text = new StringBuilder("OBS-SANCTIONS-V1\n").append(code).append('\n').append(version).append('\n').append(acquired).append('\n');
        for (var file : filenames) {
            var hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(directory.resolve(file)));
            text.append(file).append(' ').append(HexFormat.of().formatHex(hash)).append(' ').append(file.equals("ua_nsdc_legal.json") ? 1 : count).append('\n');
        }
        var bytes = text.toString().getBytes(StandardCharsets.US_ASCII);
        var signature = Signature.getInstance("Ed25519");
        signature.initSign(signer.getPrivate());
        signature.update(bytes);
        Files.write(directory.resolve(stem + ".manifest"), bytes);
        Files.write(directory.resolve(stem + ".manifest.sig"), signature.sign());
    }

    private static void write(String name, String content) throws Exception { Files.writeString(directory.resolve(name), content); }
}
