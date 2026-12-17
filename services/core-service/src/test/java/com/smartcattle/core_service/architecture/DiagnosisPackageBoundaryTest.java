package com.smartcattle.core_service.architecture;

import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

class DiagnosisPackageBoundaryTest {
    @Test void diagnosisUsesOnlyTheCattleApi() {
        noClasses().that().resideInAnyPackage("com.smartcattle.core_service.domain.diagnosis..")
                .should().dependOnClassesThat(resideInAPackage("com.smartcattle.core_service.domain.cattle..")
                        .and(not(resideInAPackage("com.smartcattle.core_service.domain.cattle.api.."))))
                .check(new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("com.smartcattle.core_service.domain.diagnosis"));
    }

    @Test void publicValuesAndStoragePortDoNotReachWorkflowOrStreamingImplementations() {
        noClasses().that().resideInAnyPackage("com.smartcattle.core_service.domain.diagnosis.api..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.smartcattle.core_service.domain.diagnosis.workflow..",
                        "com.smartcattle.core_service.domain.diagnosis.image..",
                        "com.smartcattle.core_service.domain.diagnosis.cleanup..")
                .check(new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("com.smartcattle.core_service.domain.diagnosis"));
    }

    @Test void streamingLifetimeAndObjectKeyHelpersRemainUnexported() {
        var classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.smartcattle.core_service.domain.diagnosis");
        for (String type : new String[] {"image.DiagnosisDownloadScope", "image.DiagnosisDownloadSlots", "workflow.DiagnosisImageObjectKeys"})
            assertThat(classes.get("com.smartcattle.core_service.domain.diagnosis." + type).getModifiers())
                    .as(type).doesNotContain(JavaModifier.PUBLIC, JavaModifier.PROTECTED);
    }
}
