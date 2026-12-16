package com.blockandsole.supplier;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.inventory.InventoryAdminApi.SupplierInput;
import com.blockandsole.inventory.InventoryAdminApi.SupplierView;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Suppliers. One with purchase orders is never deleted, only switched off. */
@Service
public class SupplierService {

    private static final String SELECT = """
            SELECT s.*,
                   (SELECT count(*) FROM purchase_order po WHERE po.supplier_id = s.id) AS orders,
                   (SELECT count(*) FROM purchase_order po WHERE po.supplier_id = s.id
                      AND po.status IN ('DRAFT', 'SENT', 'PARTLY_RECEIVED')) AS open_orders
            FROM supplier s
            """;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final Clock clock;

    SupplierService(JdbcClient jdbc, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<SupplierView> list() {
        return jdbc.sql(SELECT + " ORDER BY s.active DESC, lower(s.name)").query((rs, n) -> view(rs)).list();
    }

    @Transactional(readOnly = true)
    public SupplierView get(long id) {
        return jdbc.sql(SELECT + " WHERE s.id = :id").param("id", id).query((rs, n) -> view(rs)).optional()
                .orElseThrow(() -> ApiException.notFound("Supplier"));
    }

    @Transactional
    public SupplierView create(SupplierInput in, long actorId) {
        checkName(in.name(), null);
        long id = jdbc.sql("""
                        INSERT INTO supplier (name, contact_name, email, phone, address, lead_time_days, notes, active)
                        VALUES (:name, :contact, :email, :phone, :address, :lead, :notes, :active) RETURNING id
                        """)
                .params(fields(in)).query(Long.class).single();
        audit.record(actorId, new Change("supplier.create", "supplier", id, "Added supplier " + in.name().trim(), null, fields(in)));
        return get(id);
    }

    @Transactional
    public SupplierView update(long id, SupplierInput in, long actorId) {
        Map<String, Object> before = lock(id, in.version());
        checkName(in.name(), id);
        Map<String, Object> after = fields(in);
        jdbc.sql("""
                        UPDATE supplier SET name = :name, contact_name = :contact, email = :email, phone = :phone,
                            address = :address, lead_time_days = :lead, notes = :notes, active = :active,
                            version = version + 1, updated_at = :now WHERE id = :id
                        """)
                .params(after).param("now", Timestamp.from(clock.instant())).param("id", id).update();
        if (!before.equals(after)) {
            audit.record(actorId, new Change("supplier.update", "supplier", id, "Changed supplier " + in.name().trim(), before, after));
        }
        return get(id);
    }

    @Transactional
    public void delete(long id, long version, long actorId) {
        Map<String, Object> before = lock(id, version);
        int orders = jdbc.sql("SELECT count(*) FROM purchase_order WHERE supplier_id = :id").param("id", id)
                .query(Integer.class).single();
        if (orders > 0) {
            throw new ApiException(ErrorCode.IN_USE, "This supplier has purchase orders. Switch it off instead.");
        }
        jdbc.sql("DELETE FROM supplier WHERE id = :id").param("id", id).update();
        audit.record(actorId, new Change("supplier.delete", "supplier", id, "Deleted supplier " + before.get("name"), before, null));
    }

    private Map<String, Object> lock(long id, Long version) {
        var row = jdbc.sql("SELECT * FROM supplier WHERE id = :id FOR UPDATE").param("id", id)
                .query((rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", rs.getString("name"));
                    m.put("contact", rs.getString("contact_name"));
                    m.put("email", rs.getString("email"));
                    m.put("phone", rs.getString("phone"));
                    m.put("address", rs.getString("address"));
                    m.put("lead", rs.getObject("lead_time_days"));
                    m.put("notes", rs.getString("notes"));
                    m.put("active", rs.getBoolean("active"));
                    return new Object[] {m, rs.getLong("version")};
                })
                .optional().orElseThrow(() -> ApiException.notFound("Supplier"));
        if (version == null || version != (long) row[1]) {
            throw new ApiException(ErrorCode.STALE_VERSION, "Someone else changed this supplier since you opened it. Reload and try again.");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> snapshot = (Map<String, Object>) row[0];
        return snapshot;
    }

    private void checkName(String name, Long except) {
        boolean taken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM supplier WHERE lower(name) = lower(:name) AND id IS DISTINCT FROM :id)")
                .param("name", name.trim()).param("id", except, java.sql.Types.BIGINT).query(Boolean.class).single();
        if (taken) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                    List.of(new FieldErrorDto("name", "Duplicate", "Another supplier has this name.")));
        }
    }

    private static Map<String, Object> fields(SupplierInput in) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", in.name().trim());
        m.put("contact", blank(in.contactName()));
        m.put("email", blank(in.email()));
        m.put("phone", blank(in.phone()));
        m.put("address", blank(in.address()));
        m.put("lead", in.leadTimeDays());
        m.put("notes", blank(in.notes()));
        m.put("active", in.active());
        return m;
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static SupplierView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new SupplierView(rs.getLong("id"), rs.getString("name"), rs.getString("contact_name"), rs.getString("email"),
                rs.getString("phone"), rs.getString("address"), (Integer) rs.getObject("lead_time_days"),
                rs.getString("notes"), rs.getBoolean("active"), rs.getInt("open_orders"), rs.getInt("orders"),
                rs.getLong("version"));
    }
}
