package com.blockandsole.shared.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    OpenAPI blockAndSoleOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Block & Sole API")
                .version("v1")
                .description("REST API for the Block & Sole store. Errors use RFC 9457 Problem Details "
                        + "with a stable `code`; see docs/api.md."));
    }
}
