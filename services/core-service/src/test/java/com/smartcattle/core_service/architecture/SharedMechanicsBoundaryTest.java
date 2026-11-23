package com.smartcattle.core_service.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

/** Ratchet only the ownership edges removed in P2, not every cross-domain collaboration. */
class SharedMechanicsBoundaryTest {
    private static final String ROOT="com.smartcattle.core_service.";
    private static final JavaClasses APPLICATION=new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.smartcattle.core_service");

    @Test void farmCommandPrimitiveIsNotOwnedByCattle() {
        assertThat(APPLICATION.contain(ROOT+"common.command.FarmCommandGuard")).isTrue();
        assertThat(APPLICATION.contain(ROOT+"domain.cattle.service.CattleCommandGuard")).isFalse();
        noClasses().that().resideInAnyPackage(ROOT+"common.command..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT+"domain.cattle..")
                .check(APPLICATION);
    }

    @Test void producersUseTheirOwnPublicationPortsInsteadOfConcreteSyncServices() {
        noClasses().that().resideInAnyPackage(ROOT+"domain.catalog..",ROOT+"domain.cattle..",
                        ROOT+"domain.sales..",ROOT+"domain.farm..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT+"domain.sync..")
                .check(APPLICATION);
    }

    @Test void notificationProducersDoNotReachNotificationPersistence() {
        noClasses().that().resideInAnyPackage(ROOT+"domain.operations..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT+"domain.notifications.repository..")
                .check(APPLICATION);
    }

    @Test void notificationClockDoesNotCreateReturnDependencyOnOperations() {
        noClasses().that().resideInAnyPackage(ROOT+"domain.notifications..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT+"domain.operations..")
                .check(APPLICATION);
    }

    @Test void catalogDoesNotBorrowCattleExceptionsMappingOrCommandHelpers() {
        noClasses().that().resideInAnyPackage(ROOT+"domain.catalog..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT+"domain.cattle..")
                .check(APPLICATION);
    }
}
