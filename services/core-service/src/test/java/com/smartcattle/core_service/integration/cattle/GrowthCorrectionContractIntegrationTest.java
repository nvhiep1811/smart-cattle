package com.smartcattle.core_service.integration.cattle;

import com.smartcattle.core_service.domain.cattle.controller.GrowthCorrectionController;
import com.smartcattle.core_service.domain.cattle.dto.GrowthCorrectionDtos;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.YamlMapFactoryBean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.FileSystemResource;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"spring.flyway.default-schema=growth_correction_verify",
        "spring.jpa.properties.hibernate.default_schema=growth_correction_verify", "spring.datasource.hikari.schema=growth_correction_verify"})
@AutoConfigureMockMvc
class GrowthCorrectionContractIntegrationTest {
    private static final Path DOCS=Path.of("../../docs/api").toAbsolutePath().normalize();
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;
    @Test void documentsAllThreeOperationsAndIndexesBothPaths() {
        var paths=map(document("openapi-growth-corrections-v1.yaml").get("paths"));
        Set<String> published=new HashSet<>(),runtime=new HashSet<>();
        paths.forEach((path,item)->map(item).keySet().stream().filter(Set.of("get","patch")::contains)
                .forEach(verb->published.add(verb.toUpperCase()+" "+path)));
        mappings.getHandlerMethods().forEach((mapping,handler)->{
            if(handler.getBeanType()!=GrowthCorrectionController.class) return;
            for(String path:mapping.getPatternValues()) for(var verb:mapping.getMethodsCondition().getMethods())
                runtime.add(verb.name()+" "+path);
        });
        assertThat(published).hasSize(3).containsExactlyInAnyOrderElementsOf(runtime);
        var aggregate=map(document("openapi-core-v1.yaml").get("paths"));
        paths.keySet().forEach(path->assertThat(map(aggregate.get(path)).get("$ref"))
                .isEqualTo("./openapi-growth-corrections-v1.yaml#/paths/"+path.replace("~","~0").replace("/","~1")));
    }
    @Test void dtoFieldsAndReferencesMatchPublishedContract() {
        var spec=document("openapi-growth-corrections-v1.yaml");
        var schemas=map(map(spec.get("components")).get("schemas"));
        for(Class<?> type:GrowthCorrectionDtos.class.getDeclaredClasses()) {
            if(!type.isRecord()) continue;
            var fields=Arrays.stream(type.getRecordComponents()).map(field->field.getName()).toList();
            assertThat(map(map(schemas.get(type.getSimpleName())).get("properties")).keySet())
                    .containsExactlyInAnyOrderElementsOf(fields);
        }
        assertThat(map(schemas.get("CorrectRequest")).get("additionalProperties")).isEqualTo(false);
        references(spec,spec);
    }
    private void references(Object node,Map<String,Object> root) {
        if(node instanceof Map<?,?> values) {
            if(values.get("$ref") instanceof String ref) {
                var parts=ref.split("#",2);
                Object target=parts[0].isEmpty()?root:document(parts[0]);
                for(String token:parts[1].substring(1).split("/")) target=map(target).get(token.replace("~1","/").replace("~0","~"));
                assertThat(target).as(ref).isNotNull();
            }
            values.values().forEach(value->references(value,root));
        } else if(node instanceof Iterable<?> values) values.forEach(value->references(value,root));
    }
    private Map<String,Object> document(String name) {
        var loader=new YamlMapFactoryBean();loader.setResources(new FileSystemResource(DOCS.resolve(name)));return loader.getObject();
    }
    @SuppressWarnings("unchecked") private Map<String,Object> map(Object value) {
        assertThat(value).isInstanceOf(Map.class); return (Map<String,Object>)value;
    }
}
