package ai.treinai.api.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {
    @Bean
    OpenAPI treinaiOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("TreinAi API")
                        .version("v1")
                        .description("API privada para histórico de sessões de treino e medições corporais."))
                .components(new Components().addSecuritySchemes("bearerAuth",
                        new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("opaque token")));
    }

    @Bean
    OpenApiCustomizer bearerAuthenticationForProtectedOperations() {
        return openApi -> openApi.getPaths().forEach((path, pathItem) ->
                pathItem.readOperationsMap().forEach((method, operation) -> {
                    boolean publicLogin = "/api/v1/auth/login".equals(path) && method == PathItem.HttpMethod.POST;
                    if (!publicLogin) {
                        operation.addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
                    }
                }));
    }
}
