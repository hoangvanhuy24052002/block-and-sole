package com.blockandsole.inventory;

import static com.blockandsole.inventory.InventoryAdminService.invalid;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.CatalogueCache;
import com.blockandsole.inventory.InventoryAdminApi.LocationInput;
import com.blockandsole.inventory.InventoryAdminApi.LocationView;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Warehouses and stores. A code never changes once created (it appears on labels and in integrations). A
 * location can be switched off only when it holds no stock and no open transfer or purchase order uses it, and
 * at least one active location must keep shipping online orders.
 */
@Service
public class LocationAdminService {

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final CatalogueCache cache;
    private final Clock clock;

    LocationAdminService(JdbcClient jdbc, AuditService audit, CatalogueCache cache, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.cache = cache;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<LocationView> list() {
        return jdbc.sql("""
                        SELECT l.*, COALESCE(SUM(i.on_hand), 0) AS units, COALESCE(SUM(i.reserved), 0) AS held
                        FROM location l LEFT JOIN inventory i ON i.location_id = l.id
                        GROUP BY l.id ORDER BY l.active DESC, l.ships_online DESC, l.type, l.name
                        """)
                .query((rs, n) -> new LocationView(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                        rs.getString("type"), rs.getBoolean("ships_online"), rs.getString("city"),
                        rs.getString("province"), rs.getBoolean("active"), rs.getInt("units"), rs.getInt("held"),
                        rs.getLong("version")))
                .list();
    }

    @Transactional
    public LocationView create(LocationInput in, long actorId) {
        if (codeTaken(in.code(), null)) {
            throw invalid("code", "Another location uses this code.");
        }
        boolean active = in.active();
        boolean ships = in.shipsOnline() && active;
        long id = jdbc.sql("""
                        INSERT INTO location (code, name, type, ships_online, city, province, active)
                        VALUES (:code, :name, :type, :ships, :city, :province, :active) RETURNING id
                        """)
                .param("code", in.code()).param("name", in.name().trim()).param("type", in.type())
                .param("ships", ships).param("city", blankToNull(in.city())).param("province", blankToNull(in.province()))
                .param("active", active).query(Long.class).single();
        audit.record(actorId, new Change("location.create", "location", id, "Added location " + in.name().trim(), null,
                snapshot(in.code(), in.name().trim(), in.type(), ships, blankToNull(in.city()), blankToNull(in.province()), active)));
        cache.evictAll();
        return find(id);
    }

    @Transactional
    public LocationView update(long id, LocationInput in, long actorId) {
        var row = jdbc.sql("SELECT * FROM location WHERE id = :id FOR UPDATE").param("id", id)
                .query((rs, n) -> new Object[] {rs.getString("code"), rs.getString("name"), rs.getString("type"),
                        rs.getBoolean("ships_online"), rs.getString("city"), rs.getString("province"),
                        rs.getBoolean("active"), rs.getLong("version")})
                .optional().orElseThrow(() -> ApiException.notFound("Location"));
        if (in.version() == null || in.version() != (long) row[7]) {
            throw new ApiException(ErrorCode.STALE_VERSION, "Someone else changed this since you opened it. Reload and try again.");
        }
        if (!row[0].equals(in.code())) {
            throw invalid("code", "A location's code cannot change.");
        }
        boolean active = in.active();
        boolean ships = in.shipsOnline() && active;
        if ((boolean) row[6] && !active) {
            int[] held = jdbc.sql("SELECT COALESCE(SUM(on_hand), 0), COALESCE(SUM(reserved), 0) FROM inventory WHERE location_id = :id")
                    .param("id", id).query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)}).single();
            if (held[0] > 0) {
                throw new ApiException(ErrorCode.IN_USE, "This location still holds " + held[0]
                        + " unit(s). Transfer or adjust them away before switching it off.");
            }
            boolean open = jdbc.sql("""
                            SELECT EXISTS (SELECT 1 FROM stock_transfer WHERE status IN ('DRAFT', 'IN_TRANSIT')
                                             AND (from_location_id = :id OR to_location_id = :id))
                                OR EXISTS (SELECT 1 FROM purchase_order WHERE status IN ('DRAFT', 'SENT', 'PARTLY_RECEIVED')
                                             AND location_id = :id)
                            """).param("id", id).query(Boolean.class).single();
            if (open) {
                throw new ApiException(ErrorCode.IN_USE, "Open transfers or purchase orders use this location. Finish or cancel them first.");
            }
        }
        if ((boolean) row[3] && !ships) {
            int others = jdbc.sql("SELECT count(*) FROM location WHERE active AND ships_online AND id <> :id")
                    .param("id", id).query(Integer.class).single();
            if (others == 0) {
                throw invalid("shipsOnline", "At least one active location must ship online orders.");
            }
        }
        jdbc.sql("""
                        UPDATE location SET name = :name, type = :type, ships_online = :ships, city = :city,
                            province = :province, active = :active, version = version + 1, updated_at = :now
                        WHERE id = :id
                        """)
                .param("name", in.name().trim()).param("type", in.type()).param("ships", ships)
                .param("city", blankToNull(in.city())).param("province", blankToNull(in.province()))
                .param("active", active).param("now", Timestamp.from(clock.instant())).param("id", id).update();
        Map<String, Object> before = snapshot((String) row[0], (String) row[1], (String) row[2], (boolean) row[3],
                (String) row[4], (String) row[5], (boolean) row[6]);
        Map<String, Object> after = snapshot(in.code(), in.name().trim(), in.type(), ships, blankToNull(in.city()),
                blankToNull(in.province()), active);
        if (!before.equals(after)) {
            audit.record(actorId, new Change("location.update", "location", id, "Changed location " + in.name().trim(), before, after));
        }
        cache.evictAll();
        return find(id);
    }

    private LocationView find(long id) {
        return list().stream().filter(l -> l.id() == id).findFirst().orElseThrow();
    }

    private boolean codeTaken(String code, Long except) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM location WHERE code = :code AND id IS DISTINCT FROM :id)")
                .param("code", code).param("id", except, java.sql.Types.BIGINT).query(Boolean.class).single();
    }

    private static Map<String, Object> snapshot(String code, String name, String type, boolean ships, String city,
                                                String province, boolean active) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("name", name);
        m.put("type", type);
        m.put("shipsOnline", ships);
        m.put("city", city);
        m.put("province", province);
        m.put("active", active);
        return m;
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
