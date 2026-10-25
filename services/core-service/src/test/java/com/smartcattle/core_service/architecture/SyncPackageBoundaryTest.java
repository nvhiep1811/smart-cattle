package com.smartcattle.core_service.architecture;

import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SyncPackageBoundaryTest {
    @Test void tokenAndRetentionPoliciesRemainUnexported() {
        var classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.smartcattle.core_service.domain.sync");
        for (String type : new String[] {"bootstrap.SyncSnapshotTokens", "retention.SyncRetentionPolicy", "retention.SyncRetentionPolicy$Candidate"})
            assertThat(classes.get("com.smartcattle.core_service.domain.sync." + type).getModifiers())
                    .as(type).doesNotContain(JavaModifier.PUBLIC, JavaModifier.PROTECTED);
    }
}
