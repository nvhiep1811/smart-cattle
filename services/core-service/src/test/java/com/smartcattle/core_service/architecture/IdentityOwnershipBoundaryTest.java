package com.smartcattle.core_service.architecture;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class IdentityOwnershipBoundaryTest {
    @Test void farmUsesAccountUseCasesInsteadOfAuthPersistenceAndPasswordImplementations() {
        noClasses().that().resideInAnyPackage("com.smartcattle.core_service.domain.farm..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.smartcattle.core_service.domain.auth.repository..",
                        "com.smartcattle.core_service.domain.auth.service..")
                .check(new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("com.smartcattle.core_service.domain"));
    }

    @Test void farmDoesNotOwnSubscriptionEnrollmentOrCapacityImplementations() {
        noClasses().that().resideInAnyPackage("com.smartcattle.core_service.domain.farm..")
                .should().dependOnClassesThat().resideInAnyPackage("com.smartcattle.core_service.domain.subscription..")
                .check(new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("com.smartcattle.core_service.domain"));
    }

    @Test void authConsumesItsOwnMembershipProjectionInsteadOfFarmImplementations() {
        noClasses().that().resideInAnyPackage("com.smartcattle.core_service.domain.auth..")
                .should().dependOnClassesThat().resideInAnyPackage("com.smartcattle.core_service.domain.farm..")
                .check(new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("com.smartcattle.core_service.domain"));
    }
}
