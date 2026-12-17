package com.blockandsole.settings;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.settings.SettingsAdminApi.SettingsUpdate;
import com.blockandsole.settings.SettingsAdminApi.SettingsView;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/settings")
@PreAuthorize("hasAuthority('settings.manage')")
@Tag(name = "Admin: settings")
class SettingsAdminController {

    private final SettingsAdminService settings;

    SettingsAdminController(SettingsAdminService settings) {
        this.settings = settings;
    }

    @GetMapping
    ResponseEntity<SettingsView> view() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(settings.view());
    }

    @PutMapping
    SettingsView update(@Valid @RequestBody SettingsUpdate body) {
        return settings.update(body.changes(), CurrentUser.id());
    }
}
