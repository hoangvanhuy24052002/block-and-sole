package com.blockandsole.shared.storage;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * Image storage settings ({@code app.storage.*}). The limits are settings (spec section 7) and apply
 * to every storage provider. The Cloudinary URL comes only from the {@code CLOUDINARY_URL} environment
 * variable and is never stored in the database or shown in the UI.
 */
@Validated
@ConfigurationProperties(prefix = "app.storage")
public record StorageProperties(
        @NotNull @DefaultValue("LOCAL") StorageProvider provider,
        @Valid @NotNull @DefaultValue Local local,
        @DefaultValue("") String cloudinaryUrl,
        @Valid @NotNull @DefaultValue Limits limits) {

    public record Local(
            @NotBlank @DefaultValue("./data/media") String root,
            @NotBlank @DefaultValue("/media") String publicPath) {
    }

    public record Limits(
            @NotNull @DefaultValue("10MB") DataSize maxFileSize,
            @Min(1) @DefaultValue("1000") int minShortSide,
            @Min(1) @DefaultValue("12") int maxImagesPerColourway,
            @NotEmpty @DefaultValue({"320", "640", "960", "1280", "1600"}) List<Integer> responsiveWidths) {
    }
}
