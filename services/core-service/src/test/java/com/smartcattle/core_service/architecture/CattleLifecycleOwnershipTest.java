package com.smartcattle.core_service.architecture;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class CattleLifecycleOwnershipTest {
    @Test void cattlePublishesIntakeEffectsWithoutDependingOnOperationsImplementations() {
        noClasses().that().resideInAnyPackage("com.smartcattle.core_service.domain.cattle..")
                .should().dependOnClassesThat().resideInAnyPackage("com.smartcattle.core_service.domain.operations..")
                .check(new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("com.smartcattle.core_service.domain"));
    }
}
