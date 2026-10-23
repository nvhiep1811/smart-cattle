package com.smartcattle.core_service.domain.attachment.web;

import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.DraftRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.DraftView;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.Metadata;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentReadinessService.Report;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlMapFactoryBean;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.FileSystemResource;
import org.springframework.web.bind.annotation.RequestMapping;
import static org.assertj.core.api.Assertions.assertThat;

/** Compare the handwritten contract to real controller annotations and DTO record fields. */
class AttachmentContractTest {
    private static final Path DOCS = Path.of("../../docs/api").toAbsolutePath().normalize();

    @Test void everyImplementedAttachmentOperationHasExactlyOneCanonicalPathItem() {
        Map<String, Object> spec = document("openapi-attachments-v1.yaml");
        Set<String> documented = new HashSet<>();
        Map<String, Object> paths = map(spec.get("paths"));
        Set<String> verbs = Set.of("get", "post", "put", "delete", "patch", "head", "options");
        paths.forEach((path, item) -> map(item).keySet().stream().filter(verbs::contains)
                .forEach(verb -> documented.add(verb.toUpperCase() + " " + path)));
        Set<String> implemented = new HashSet<>();
        for (Class<?> controller : new Class<?>[]{AttachmentController.class, AttachmentAdminController.class, AttachmentReadinessController.class}) {
            RequestMapping prefix = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            String root = prefix == null ? "" : prefix.value()[0];
            Arrays.stream(controller.getDeclaredMethods()).forEach(method -> {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) return;
                String[] suffixes = mapping.value().length == 0 ? new String[]{""} : mapping.value();
                for (var verb : mapping.method()) for (String suffix : suffixes) implemented.add(verb.name() + " " + root + suffix);
            });
        }
        assertThat(documented).hasSize(12).containsExactlyInAnyOrderElementsOf(implemented);
        Map<String, Object> index = map(document("openapi-core-v1.yaml").get("paths"));
        paths.keySet().forEach(path -> assertThat(map(index.get(path)).get("$ref"))
                .isEqualTo("./openapi-attachments-v1.yaml#/paths/" + path.replace("~", "~0").replace("/", "~1")));
    }

    @Test void schemasContainAllActualRecordFieldsWithoutInventedStorageFields() {
        Map<String, Object> schemas = map(map(document("openapi-attachments-v1.yaml").get("components")).get("schemas"));
        Map<Class<?>, String> types = Map.of(IntentRequest.class, "IntentRequest", DraftRequest.class, "DraftRequest",
                DraftView.class, "Draft", Metadata.class, "Metadata", FileSummary.class, "FileSummary", Report.class, "Readiness");
        types.forEach((type, name) -> {
            Set<String> fields = new HashSet<>();
            Arrays.stream(type.getRecordComponents()).forEach(field -> fields.add(field.getName()));
            assertThat(map(map(schemas.get(name)).get("properties")).keySet()).as(name)
                    .containsExactlyInAnyOrderElementsOf(fields);
        });
    }

    private Map<String, Object> document(String name) {
        var loader = new YamlMapFactoryBean();
        loader.setResources(new FileSystemResource(DOCS.resolve(name)));
        return loader.getObject();
    }
    @SuppressWarnings("unchecked")
    private Map<String, Object> map(Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<String, Object>) value;
    }
}
