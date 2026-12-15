package com.blockandsole.shared.storage;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class StorageConfig implements WebMvcConfigurer {

    private final StorageProperties properties;

    public StorageConfig(StorageProperties properties) {
        this.properties = properties;
    }

    @Bean
    StorageService storageService(ImageResizer resizer, RestClient.Builder restClient, Clock clock) {
        return switch (properties.provider()) {
            case LOCAL -> new LocalStorageService(properties, resizer);
            case CLOUDINARY -> {
                if (properties.cloudinaryUrl().isBlank()) {
                    throw new IllegalStateException("STORAGE_PROVIDER=CLOUDINARY needs the CLOUDINARY_URL environment variable.");
                }
                yield new CloudinaryStorageService(properties.cloudinaryUrl(), restClient, clock);
            }
        };
    }

    /** Local files never change once written (keys contain a content hash), so browsers may cache them for a year. */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (properties.provider() != StorageProvider.LOCAL) {
            return;
        }
        String location = Path.of(properties.local().root()).toAbsolutePath().normalize().toUri().toString();
        registry.addResourceHandler(properties.local().publicPath().replaceAll("/+$", "") + "/**")
                .addResourceLocations(location.endsWith("/") ? location : location + "/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
    }
}
