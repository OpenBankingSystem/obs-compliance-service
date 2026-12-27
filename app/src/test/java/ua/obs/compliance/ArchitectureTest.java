package ua.obs.compliance;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Layering of the service, checked on the compiled classes. */
@AnalyzeClasses(packages = "ua.obs.compliance", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {
    private static final String DOMAIN = "ua.obs.compliance.domain..";
    private static final String APPLICATION = "ua.obs.compliance.application..";
    private static final String INFRASTRUCTURE = "ua.obs.compliance.infrastructure..";
    private static final String INTERFACES = "ua.obs.compliance.interfaces..";

    @ArchTest static final ArchRule domainIsPlainJava = classes().that().resideInAPackage(DOMAIN)
            .should().onlyDependOnClassesThat().resideInAnyPackage(DOMAIN, "java..")
            .because("the domain model knows no framework, wire format, JSON or SQL");

    @ArchTest static final ArchRule applicationKnowsNoAdapter = noClasses().that().resideInAPackage(APPLICATION)
            .should().dependOnClassesThat().resideInAnyPackage(INFRASTRUCTURE, INTERFACES, "ua.obs.compliance.api..", "ua.obs.audit..",
                    "io.grpc..", "com.google.protobuf..", "tools.jackson..", "org.springframework.jdbc..", "org.springframework.kafka..",
                    "org.springframework.data..", "jakarta.persistence..")
            .because("use cases reach storage, Kafka and the audit only through ports");

    @ArchTest static final ArchRule infrastructureDoesNotCallAdapters = noClasses().that().resideInAPackage(INFRASTRUCTURE)
            .should().dependOnClassesThat().resideInAPackage(INTERFACES);

    @ArchTest static final ArchRule adaptersUseCasesNotInfrastructure = noClasses().that().resideInAPackage(INTERFACES)
            .should().dependOnClassesThat().resideInAPackage(INFRASTRUCTURE)
            .because("inbound adapters call use cases; storage and clients stay behind ports");
}
