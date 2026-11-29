package org.noep.arch;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

/**
 * Makes the logical application boundaries explicit and enforced:
 * SA1 (candidate portal + exam administration), SA2 (paper vault, strict layers), SA3 (exam delivery), SA4 (integration gateway).
 */
@AnalyzeClasses(packages = "org.noep", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule sa1UsesOnlyTheGatewayApi = noClasses().that().resideInAPackage("org.noep.sa1..")
            .should().dependOnClassesThat().resideInAnyPackage("org.noep.sa4.gateway.mock..", "org.noep.sa4.gateway.support..")
            .because("SA1 may reach external systems only through the SA4 gateway API contracts");

    @ArchTest
    static final ArchRule gatewayApiIsIndependent = noClasses().that().resideInAPackage("org.noep.sa4.gateway.api..")
            .should().dependOnClassesThat().resideInAnyPackage("org.noep.sa1..", "org.noep.sa2..", "org.noep.sa4.gateway.mock..");

    @ArchTest
    static final ArchRule gatewayDoesNotKnowApplications = noClasses().that().resideInAPackage("org.noep.sa4.gateway..")
            .should().dependOnClassesThat().resideInAnyPackage("org.noep.sa1..", "org.noep.sa2..", "org.noep.sa3..", "org.noep.sa4.evaluation..");

    @ArchTest
    static final ArchRule sa4UsesOnlySa1Contracts = noClasses().that().resideInAPackage("org.noep.sa4.evaluation..")
            .should().dependOnClassesThat(resideInAPackage("org.noep.sa1..").and(not(resideInAPackage("org.noep.sa1.candidate.api..")))
                    .and(not(resideInAPackage("org.noep.sa1.admin.api.."))))
            .because("SA4 reads candidates and staff accounts only through SA1's published contracts");

    @ArchTest
    static final ArchRule sa4DoesNotKnowSa2OrSa3 = noClasses().that().resideInAPackage("org.noep.sa4.evaluation..")
            .should().dependOnClassesThat().resideInAnyPackage("org.noep.sa2..", "org.noep.sa3..")
            .because("answer keys and answer sheets arrive through SA4's own intake contracts");

    @ArchTest
    static final ArchRule othersUseOnlySa4Contracts = noClasses().that().resideInAnyPackage("org.noep.sa1..", "org.noep.sa2..", "org.noep.sa3..")
            .should().dependOnClassesThat(resideInAPackage("org.noep.sa4.evaluation..").and(not(resideInAPackage("org.noep.sa4.evaluation.api.."))));

    @ArchTest
    static final ArchRule sa1DoesNotKnowSa2 = noClasses().that().resideInAPackage("org.noep.sa1..")
            .should().dependOnClassesThat().resideInAPackage("org.noep.sa2..")
            .because("SA1 is the source of exam configuration; SA2 pulls it through the published contract");

    @ArchTest
    static final ArchRule sa2UsesOnlyTheSa1Contract = noClasses().that().resideInAPackage("org.noep.sa2..")
            .should().dependOnClassesThat(resideInAPackage("org.noep.sa1..").and(not(resideInAPackage("org.noep.sa1.examconfig.api.."))))
            .because("SA2 never touches SA1 internals or tables: only the published contract org.noep.sa1.examconfig.api");

    @ArchTest
    static final ArchRule sa2UsesOnlyTheSa3Contract = noClasses().that().resideInAPackage("org.noep.sa2..")
            .should().dependOnClassesThat(resideInAPackage("org.noep.sa3..").and(not(resideInAPackage("org.noep.sa3.delivery.api.."))))
            .because("SA2 hands papers and keys to SA3 only through sa3.paper-intake.v1");

    @ArchTest
    static final ArchRule sa3UsesOnlySa1Contracts = noClasses().that().resideInAPackage("org.noep.sa3..")
            .should().dependOnClassesThat(resideInAPackage("org.noep.sa1..")
                    .and(not(resideInAPackage("org.noep.sa1.allocation.api..")))
                    .and(not(resideInAPackage("org.noep.sa1.examconfig.api.."))))
            .because("SA3 reads candidates, seats and admit cards only through SA1's published contracts");

    @ArchTest
    static final ArchRule sa3DoesNotKnowSa2 = noClasses().that().resideInAPackage("org.noep.sa3..")
            .should().dependOnClassesThat().resideInAPackage("org.noep.sa2..");

    @ArchTest
    static final ArchRule sa1DoesNotKnowSa3 = noClasses().that().resideInAPackage("org.noep.sa1..")
            .should().dependOnClassesThat().resideInAPackage("org.noep.sa3..");

    /** The national store is reached from the edge only through the NationalLink port. */
    @ArchTest
    static final ArchRule edgeDoesNotUseNationalInternals = noClasses().that().resideInAPackage("org.noep.sa3.delivery.edge..")
            .should().dependOnClassesThat().resideInAPackage("org.noep.sa3.delivery.cloud..");

    /** SA2 is a strict layered architecture: presentation → workflow → domain → security/infrastructure → data. */
    @ArchTest
    static final ArchRule sa2StrictLayers = layeredArchitecture().consideringOnlyDependenciesInLayers()
            .layer("Presentation").definedBy("org.noep.sa2.vault.web..")
            .layer("Workflow").definedBy("org.noep.sa2.vault.workflow..")
            .layer("Domain").definedBy("org.noep.sa2.vault.domain..")
            .layer("Security").definedBy("org.noep.sa2.vault.security..")
            .layer("Data").definedBy("org.noep.sa2.vault.data..")
            .whereLayer("Presentation").mayNotBeAccessedByAnyLayer()
            .whereLayer("Workflow").mayOnlyBeAccessedByLayers("Presentation")
            .whereLayer("Domain").mayOnlyBeAccessedByLayers("Workflow")
            .whereLayer("Security").mayOnlyBeAccessedByLayers("Workflow", "Domain")
            .whereLayer("Data").mayOnlyBeAccessedByLayers("Workflow", "Domain", "Security");
}
