package com.blockandsole.admin;

import java.time.Instant;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** Shapes of the audit log API. */
public final class AuditApi {

    private AuditApi() {
    }

    /** One entry. {@code before} is absent for creations, {@code after} for deletions. */
    public record AuditEntryView(long id, Instant occurredAt, long actorId, String actorName, String action,
                                 String entityType, String entityId, String summary, JsonNode before, JsonNode after) {
    }

    public record AuditPage(List<AuditEntryView> items, int page, int pageSize, long total) {
    }
}
