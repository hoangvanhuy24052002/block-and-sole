package com.blockandsole.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class CloudinaryStorageServiceTest {

    @Test
    void signsParametersTheWayCloudinaryDocuments() {
        // Example from Cloudinary's signature documentation.
        String signature = CloudinaryStorageService.sign(
                Map.of("timestamp", "1315060510", "public_id", "sample_image", "eager", "w_400,h_300,c_pad|w_260,h_200,c_crop"),
                "abcd");
        assertThat(signature).isEqualTo("bfd09f95f331f558cbd1320e67aa8d488770583e");
    }

    @Test
    void buildsResponsiveUrlsWithAutomaticFormat() {
        var service = new CloudinaryStorageService("cloudinary://key:secret@democloud", RestClient.builder(), Clock.systemUTC());
        assertThat(service.url("products/a/b.png")).isEqualTo("https://res.cloudinary.com/democloud/image/upload/f_auto,q_auto/products/a/b");
        assertThat(service.url("products/a/b.png", 640))
                .isEqualTo("https://res.cloudinary.com/democloud/image/upload/f_auto,q_auto,c_limit,w_640/products/a/b");
    }

    @Test
    void refusesAMalformedCloudinaryUrl() {
        assertThatThrownBy(() -> new CloudinaryStorageService("https://example.com", RestClient.builder(), Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class);
    }
}
