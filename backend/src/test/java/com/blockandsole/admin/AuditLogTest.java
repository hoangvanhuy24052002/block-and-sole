package com.blockandsole.admin;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.auth.AuthTestSupport;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class AuditLogTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired AuditService audit;
    @Autowired TransactionTemplate tx;

    @Test
    void entriesCannotBeChangedOrDeleted() throws Exception {
        Browser admin = new Browser(mvc);
        long adminId = AuthTestSupport.signInStaff(admin, jdbc, newEmail(), "ADMIN");
        tx.executeWithoutResult(s -> audit.record(adminId,
                new Change("brand.update", "brand", 42, "Edited brand", Map.of("name", "A"), Map.of("name", "B"))));
        long id = jdbc.sql("SELECT max(id) FROM audit_log WHERE actor_id = :a").param("a", adminId).query(Long.class).single();

        assertThatThrownBy(() -> jdbc.sql("UPDATE audit_log SET summary = 'changed' WHERE id = :id").param("id", id).update())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM audit_log WHERE id = :id").param("id", id).update())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        // There is no API that writes to it either.
        admin.perform(post("/api/v1/admin/audit").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void recordingNeedsTheChangesTransaction() {
        assertThatThrownBy(() -> audit.record(1, new Change("brand.update", "brand", 1, "x", null, null)))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void theLogIsReadableOnlyWithAuditPermissionAndFilters() throws Exception {
        Browser admin = new Browser(mvc);
        long adminId = AuthTestSupport.signInStaff(admin, jdbc, newEmail(), "ADMIN");
        String entity = "e" + System.nanoTime();
        tx.executeWithoutResult(s -> {
            audit.record(adminId, new Change("category.create", "category", entity, "Created category x", null,
                    Map.of("name", "X")));
            audit.record(adminId, new Change("category.update", "category", entity, "Edited category x",
                    Map.of("name", "X"), Map.of("name", "Y")));
        });

        admin.perform(get("/api/v1/admin/audit").param("entityType", "category").param("entityId", entity))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                // Newest first; the actor is named, never by email.
                .andExpect(jsonPath("$.items[0].action").value("category.update"))
                .andExpect(jsonPath("$.items[0].before.name").value("X"))
                .andExpect(jsonPath("$.items[0].after.name").value("Y"))
                .andExpect(jsonPath("$.items[0].actorName").value("Avery Stone"))
                .andExpect(jsonPath("$.items[1].before").doesNotExist());
        admin.perform(get("/api/v1/admin/audit").param("from", "2026-12-20").param("to", "2026-12-01"))
                .andExpect(status().isBadRequest());
        admin.perform(get("/api/v1/admin/audit/entity-types"))
                .andExpect(jsonPath("$[?(@ == 'category')]").exists());

        Browser orderManager = new Browser(mvc);
        AuthTestSupport.signInStaff(orderManager, jdbc, newEmail(), "ORDER_MANAGER");
        orderManager.perform(get("/api/v1/admin/audit")).andExpect(status().isForbidden());
    }
}
