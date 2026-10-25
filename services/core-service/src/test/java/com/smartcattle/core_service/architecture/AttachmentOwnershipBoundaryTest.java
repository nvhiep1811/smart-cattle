package com.smartcattle.core_service.architecture;

import com.smartcattle.core_service.domain.attachment.internal.AttachmentModels;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

class AttachmentOwnershipBoundaryTest {
    private static final String ROOT="com.smartcattle.core_service.";
    private static final JavaClasses APPLICATION=new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.smartcattle.core_service");

    @Test void attachmentUsesMessagePortsInsteadOfSupportAndChatImplementations() {
        noClasses().that().resideInAnyPackage(ROOT+"domain.attachment..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT+"domain.support..",ROOT+"domain.communication..")
                .check(APPLICATION);
    }

    @Test void manifestDraftAndReceiptAreNotPublicMessageIntegrationContracts() {
        var privateState=Arrays.stream(AttachmentModels.class.getDeclaredClasses())
                .filter(type->Arrays.asList("Manifest","Draft","Receipt").contains(type.getSimpleName())).toList();
        assertThat(privateState).hasSize(3);
        assertThat(privateState).allMatch(type->!Modifier.isPublic(type.getModifiers()));
    }
}
