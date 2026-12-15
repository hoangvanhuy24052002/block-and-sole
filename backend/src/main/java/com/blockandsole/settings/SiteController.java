package com.blockandsole.settings;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/site")
@Tag(name = "site", description = "Public store details")
class SiteController {

    private final SettingService settingService;

    SiteController(SettingService settingService) {
        this.settingService = settingService;
    }

    @GetMapping
    @Operation(summary = "Store name, slogan, announcement and locale for the storefront shell")
    SiteInfo siteInfo() {
        return settingService.siteInfo();
    }
}
