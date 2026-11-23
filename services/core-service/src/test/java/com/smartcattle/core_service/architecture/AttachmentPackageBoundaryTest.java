package com.smartcattle.core_service.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

class AttachmentPackageBoundaryTest {
    private static final String ROOT = "com.smartcattle.core_service.domain.attachment";
    private static final JavaClasses APPLICATION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.smartcattle.core_service.domain");

    @Test void bindingAndReadLifecycleDoNotDependOnHttpIdentityParsing() {
        for (String owner : new String[] {"AttachmentBindingService", "AttachmentReadService", "TicketAttachmentBindings"})
            noClasses().that().haveSimpleName(owner).should().dependOnClassesThat()
                    .haveSimpleName("AttachmentHttpSupport").check(APPLICATION);
    }

    @Test void messageDomainsUseAttachmentPortsInsteadOfLifecycleImplementations() {
        for (String implementation : new String[] {"AttachmentBindingService", "AttachmentAuthorizer"})
            noClasses().that().resideOutsideOfPackage("com.smartcattle.core_service.domain.attachment..")
                    .should().dependOnClassesThat().haveSimpleName(implementation).check(APPLICATION);
        noClasses().that().resideOutsideOfPackage(ROOT + "..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT + ".internal..", ROOT + ".web..")
                .check(APPLICATION);
    }

    @Test void publicContractsDoNotDependOnLifecycleOrHttpImplementations() {
        noClasses().that().resideInAnyPackage(ROOT + ".api..", ROOT + ".spi..")
                .should().dependOnClassesThat().resideInAnyPackage(ROOT + ".internal..", ROOT + ".web..")
                .check(APPLICATION);
    }

    @Test void packageMovesDoNotExportPrivateLifecycleAndHttpHelpers() {
        for (String name : new String[] {"internal.AttachmentDownloadScope", "internal.AttachmentDownloadSlots",
                "internal.AttachmentMessageRegistry", "internal.TicketAttachmentBindings",
                "web.AttachmentHttpSupport", "web.AttachmentHttpRateLimiter"})
            assertThat(APPLICATION.get(ROOT + "." + name).getModifiers()).as(name)
                    .doesNotContain(JavaModifier.PUBLIC, JavaModifier.PROTECTED);
    }
}
