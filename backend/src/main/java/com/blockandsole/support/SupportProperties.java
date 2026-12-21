package com.blockandsole.support;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * {@code app.support.*}: support tickets (D95). {@code attachmentRoot} must be a private folder, never
 * the public media folder.
 */
@Validated
@ConfigurationProperties(prefix = "app.support")
public record SupportProperties(
        @NotBlank @DefaultValue("./data/private/support") String attachmentRoot,
        @Min(0) @Max(3) @DefaultValue("3") int maxFiles,
        @NotNull @DefaultValue("5MB") DataSize maxFileSize) {
}
