package com.blockandsole.admin;

import com.blockandsole.admin.AuditApi.AuditPage;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only audit log. There is no endpoint that edits or deletes an entry. */
@RestController
@RequestMapping("/api/v1/admin/audit")
@PreAuthorize("hasAuthority('audit.view')")
@Tag(name = "Admin: audit log")
class AuditController {

    private final AuditService audit;

    AuditController(AuditService audit) {
        this.audit = audit;
    }

    @GetMapping
    ResponseEntity<AuditPage> search(@RequestParam(required = false) String entityType,
                                     @RequestParam(required = false) String entityId,
                                     @RequestParam(required = false) Long actorId,
                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                     @RequestParam(defaultValue = "1") int page,
                                     @RequestParam(defaultValue = "25") int pageSize) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(audit.search(entityType, entityId, actorId, from, to, page, pageSize));
    }

    @GetMapping("/entity-types")
    ResponseEntity<List<String>> entityTypes() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(audit.entityTypes());
    }
}
