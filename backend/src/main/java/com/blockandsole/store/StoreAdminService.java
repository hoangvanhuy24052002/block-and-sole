package com.blockandsole.store;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shared.storage.ImageInspector;
import com.blockandsole.shared.storage.ImageInspector.InspectedImage;
import com.blockandsole.shared.storage.ImageRejectedException;
import com.blockandsole.shared.storage.StorageService;
import com.blockandsole.shared.storage.StorageService.StoredFile;
import com.blockandsole.store.StoreApi.AdminStore;
import com.blockandsole.store.StoreApi.AdminStoreRow;
import com.blockandsole.store.StoreApi.DayInput;
import com.blockandsole.store.StoreApi.DetailsInput;
import com.blockandsole.store.StoreApi.HolidayInput;
import com.blockandsole.store.StoreApi.HoursInput;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Store details for the locator (D93), edited by staff with {@code warehouse.manage}: address, phone, hours,
 * holiday hours, photos and the pickup and "listed" switches. Codes, names and switching a location off stay in
 * Inventory → Locations. Every change is audited and version-checked.
 */
@Service
public class StoreAdminService {

    static final int MAX_IMAGES = 4;
    static final int MIN_IMAGE_SIDE = 600;

    private final JdbcClient jdbc;
    private final StoreService stores;
    private final AuditService audit;
    private final ImageInspector inspector;
    private final StorageService storage;
    private final Clock clock;

    StoreAdminService(JdbcClient jdbc, StoreService stores, AuditService audit, ImageInspector inspector,
                      StorageService storage, Clock clock) {
        this.jdbc = jdbc;
        this.stores = stores;
        this.audit = audit;
        this.inspector = inspector;
        this.storage = storage;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<AdminStoreRow> list() {
        return jdbc.sql("""
                        SELECT l.id, l.code, l.name, l.city, l.province, l.slug, l.listed, l.offers_pickup, l.active,
                               (SELECT count(*) FROM store_image i WHERE i.location_id = l.id) AS images
                        FROM location l WHERE l.type = 'STORE' ORDER BY l.active DESC, l.province, l.city, l.name
                        """)
                .query((rs, n) -> new AdminStoreRow(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                        rs.getString("city"), rs.getString("province"), rs.getString("slug"), rs.getBoolean("listed"),
                        rs.getBoolean("offers_pickup"), rs.getBoolean("active"), rs.getInt("images")))
                .list();
    }

    @Transactional(readOnly = true)
    public AdminStore get(long id) {
        var r = jdbc.sql("""
                        SELECT id, code, name, active, slug, address_line1, address_line2, city, province, postal_code, phone,
                               description, time_zone, offers_pickup, listed, version
                        FROM location WHERE id = :id AND type = 'STORE'
                        """)
                .param("id", id)
                .query((rs, n) -> new AdminStore(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                        rs.getBoolean("active"), rs.getString("slug"), rs.getString("address_line1"),
                        rs.getString("address_line2"), rs.getString("city"), rs.getString("province"),
                        rs.getString("postal_code"), rs.getString("phone"), rs.getString("description"),
                        rs.getString("time_zone"), rs.getBoolean("offers_pickup"), rs.getBoolean("listed"),
                        null, null, null, rs.getLong("version")))
                .optional().orElseThrow(() -> ApiException.notFound("Store"));
        LocalDate today = clock.instant().atZone(java.time.ZoneId.of(r.timeZone())).toLocalDate();
        return new AdminStore(r.id(), r.code(), r.name(), r.active(), r.slug(), r.addressLine1(), r.addressLine2(), r.city(),
                r.province(), r.postalCode(), r.phone(), r.description(), r.timeZone(), r.offersPickup(), r.listed(),
                StoreService.week(stores.weekly(id)), stores.holidays(id, today.minusDays(7), today.plusYears(1)),
                stores.images(id), r.version());
    }

    /** Locks the store row and checks the version the editor loaded. */
    private AdminStore lock(long id, Long version) {
        Long current = jdbc.sql("SELECT version FROM location WHERE id = :id AND type = 'STORE' FOR UPDATE").param("id", id)
                .query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Store"));
        if (version != null && !version.equals(current)) {
            throw new ApiException(ErrorCode.STALE_VERSION, "Someone else changed this store since you opened it. Reload and try again.");
        }
        return get(id);
    }

    private void bump(long id) {
        jdbc.sql("UPDATE location SET version = version + 1, updated_at = :now WHERE id = :id")
                .param("now", Timestamp.from(clock.instant())).param("id", id).update();
    }

    // --- details ---------------------------------------------------------------------------------

    @Transactional
    public AdminStore updateDetails(long id, DetailsInput in, long actorId) {
        AdminStore before = lock(id, in.version());
        String slug = in.slug().strip();
        boolean taken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM location WHERE slug = :s AND id <> :id)")
                .param("s", slug).param("id", id).query(Boolean.class).single();
        if (taken) {
            throw invalid("slug", "Another store uses this web address name.");
        }
        if (in.listed() && !before.active()) {
            throw invalid("listed", "Switch the location on in Inventory → Locations before listing it.");
        }
        String postal = in.postalCode().strip().toUpperCase(Locale.ROOT).replace(" ", "");
        postal = postal.substring(0, 3) + " " + postal.substring(3);
        jdbc.sql("""
                        UPDATE location SET slug = :slug, address_line1 = :l1, address_line2 = :l2, city = :city,
                            province = :prov, postal_code = :postal, phone = :phone, description = :desc, time_zone = :tz,
                            offers_pickup = :pickup, listed = :listed
                        WHERE id = :id
                        """)
                .param("slug", slug).param("l1", in.addressLine1().strip()).param("l2", blank(in.addressLine2()))
                .param("city", in.city().strip()).param("prov", in.province()).param("postal", postal)
                .param("phone", blank(in.phone())).param("desc", blank(in.description())).param("tz", in.timeZone())
                .param("pickup", in.offersPickup()).param("listed", in.listed()).param("id", id).update();
        bump(id);
        Map<String, Object> b = details(before.slug(), before.addressLine1(), before.city(), before.province(),
                before.postalCode(), before.phone(), before.timeZone(), before.offersPickup(), before.listed());
        Map<String, Object> a = details(slug, in.addressLine1().strip(), in.city().strip(), in.province(), postal,
                blank(in.phone()), in.timeZone(), in.offersPickup(), in.listed());
        audit.record(actorId, new Change("store.update", "location", id, "Changed store details of " + before.name(), b, a));
        return get(id);
    }

    private static Map<String, Object> details(String slug, String line1, String city, String province, String postal,
                                               String phone, String tz, boolean pickup, boolean listed) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("slug", slug);
        m.put("addressLine1", line1);
        m.put("city", city);
        m.put("province", province);
        m.put("postalCode", postal);
        m.put("phone", phone);
        m.put("timeZone", tz);
        m.put("offersPickup", pickup);
        m.put("listed", listed);
        return m;
    }

    // --- hours -----------------------------------------------------------------------------------

    @Transactional
    public AdminStore updateHours(long id, HoursInput in, long actorId) {
        AdminStore before = lock(id, in.version());
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < in.days().size(); i++) {
            DayInput d = in.days().get(i);
            if (d.day() < 1 || d.day() > 7 || !seen.add(d.day())) {
                throw invalid("days", "Give each day of the week once.");
            }
            span("days[" + i + "]", d.opensAt(), d.closesAt());
        }
        jdbc.sql("DELETE FROM store_hours WHERE location_id = :id").param("id", id).update();
        for (DayInput d : in.days()) {
            if (d.opensAt() == null || d.opensAt().isBlank()) {
                continue;
            }
            jdbc.sql("INSERT INTO store_hours (location_id, day_of_week, opens_at, closes_at) VALUES (:id, :d, :o, :c)")
                    .param("id", id).param("d", d.day()).param("o", Time.valueOf(LocalTime.parse(d.opensAt())))
                    .param("c", Time.valueOf(LocalTime.parse(d.closesAt()))).update();
        }
        bump(id);
        AdminStore after = get(id);
        audit.record(actorId, new Change("store.hours", "location", id, "Changed opening hours of " + before.name(),
                Map.of("week", before.week()), Map.of("week", after.week())));
        return after;
    }

    /** Both times or neither; opening before closing. */
    private static void span(String field, String opens, String closes) {
        boolean o = opens != null && !opens.isBlank();
        boolean c = closes != null && !closes.isBlank();
        if (o != c) {
            throw invalid(field, "Give both times, or neither for closed.");
        }
        if (o && !LocalTime.parse(opens).isBefore(LocalTime.parse(closes))) {
            throw invalid(field, "Opening time must be before closing time.");
        }
    }

    @Transactional
    public AdminStore addHoliday(long id, HolidayInput in, long actorId) {
        AdminStore store = lock(id, null);
        span("opensAt", in.opensAt(), in.closesAt());
        boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM store_holiday_hours WHERE location_id = :id AND on_date = :d)")
                .param("id", id).param("d", Date.valueOf(in.date())).query(Boolean.class).single();
        if (exists) {
            throw invalid("date", "This date already has holiday hours. Remove them first.");
        }
        boolean open = in.opensAt() != null && !in.opensAt().isBlank();
        long hid = jdbc.sql("""
                        INSERT INTO store_holiday_hours (location_id, on_date, opens_at, closes_at, note)
                        VALUES (:id, :d, :o, :c, :note) RETURNING id
                        """)
                .param("id", id).param("d", Date.valueOf(in.date()))
                .param("o", open ? Time.valueOf(LocalTime.parse(in.opensAt())) : null, java.sql.Types.TIME)
                .param("c", open ? Time.valueOf(LocalTime.parse(in.closesAt())) : null, java.sql.Types.TIME)
                .param("note", in.note().strip()).query(Long.class).single();
        bump(id);
        audit.record(actorId, new Change("store.holiday-add", "location", id,
                "Added holiday hours on " + in.date() + " at " + store.name(), null,
                Map.of("id", hid, "date", in.date().toString(), "open", open ? in.opensAt() + "–" + in.closesAt() : "closed",
                        "note", in.note().strip())));
        return get(id);
    }

    @Transactional
    public AdminStore removeHoliday(long id, long holidayId, long actorId) {
        AdminStore store = lock(id, null);
        int n = jdbc.sql("DELETE FROM store_holiday_hours WHERE id = :h AND location_id = :id")
                .param("h", holidayId).param("id", id).update();
        if (n == 0) {
            throw ApiException.notFound("Holiday hours");
        }
        bump(id);
        audit.record(actorId, new Change("store.holiday-remove", "location", id, "Removed holiday hours at " + store.name(),
                Map.of("id", holidayId), null));
        return get(id);
    }

    // --- photos ----------------------------------------------------------------------------------

    @Transactional
    public AdminStore addImage(long id, byte[] bytes, String alt, long actorId) {
        AdminStore store = lock(id, null);
        if (store.images().size() >= MAX_IMAGES) {
            throw new ApiException(ErrorCode.LIMIT_REACHED, "A store can have at most " + MAX_IMAGES + " photos.");
        }
        if (alt == null || alt.isBlank() || alt.length() > 200 || alt.contains("<") || alt.contains(">")) {
            throw invalid("alt", "Describe the photo in plain text (at most 200 characters).");
        }
        InspectedImage image;
        try {
            image = inspector.inspect(bytes, MIN_IMAGE_SIDE);
        } catch (ImageRejectedException e) {
            throw new ApiException(ErrorCode.IMAGE_REJECTED, e.getMessage());
        }
        String key = "stores/" + id + "/" + image.sha256().substring(0, 24) + "." + image.format().extension();
        boolean duplicate = jdbc.sql("SELECT EXISTS (SELECT 1 FROM store_image WHERE storage_key = :k)").param("k", key)
                .query(Boolean.class).single();
        if (duplicate) {
            throw invalid("file", "This photo is already on the store.");
        }
        StoredFile stored = storage.store(key, image.bytes(), image.format());
        long imageId = jdbc.sql("""
                        INSERT INTO store_image (location_id, storage_provider, storage_key, url, width, height, alt_text, position)
                        VALUES (:id, :p, :k, :url, :w, :h, :alt,
                                (SELECT COALESCE(MAX(position), -1) + 1 FROM store_image WHERE location_id = :id))
                        RETURNING id
                        """)
                .param("id", id).param("p", stored.provider().name()).param("k", stored.key()).param("url", stored.url())
                .param("w", image.width()).param("h", image.height()).param("alt", alt.strip()).query(Long.class).single();
        bump(id);
        audit.record(actorId, new Change("store.image-add", "location", id, "Added a photo to " + store.name(), null,
                Map.of("imageId", imageId, "alt", alt.strip())));
        return get(id);
    }

    @Transactional
    public AdminStore updateImage(long id, long imageId, String alt, long actorId) {
        AdminStore store = lock(id, null);
        String before = jdbc.sql("SELECT alt_text FROM store_image WHERE id = :i AND location_id = :id")
                .param("i", imageId).param("id", id).query(String.class).optional()
                .orElseThrow(() -> ApiException.notFound("Photo"));
        jdbc.sql("UPDATE store_image SET alt_text = :alt WHERE id = :i").param("alt", alt.strip()).param("i", imageId).update();
        bump(id);
        audit.record(actorId, new Change("store.image-update", "location", id, "Changed a photo description at " + store.name(),
                Map.of("alt", before), Map.of("alt", alt.strip())));
        return get(id);
    }

    @Transactional
    public AdminStore removeImage(long id, long imageId, long actorId) {
        AdminStore store = lock(id, null);
        var row = jdbc.sql("SELECT storage_provider, storage_key FROM store_image WHERE id = :i AND location_id = :id")
                .param("i", imageId).param("id", id).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)})
                .optional().orElseThrow(() -> ApiException.notFound("Photo"));
        jdbc.sql("DELETE FROM store_image WHERE id = :i").param("i", imageId).update();
        bump(id);
        audit.record(actorId, new Change("store.image-remove", "location", id, "Removed a photo from " + store.name(),
                Map.of("imageId", imageId), null));
        if (storage.provider().name().equals(row[0])) {
            String key = row[1];
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    storage.delete(key);
                }
            });
        }
        return get(id);
    }

    // ---------------------------------------------------------------------------------------------

    static ApiException invalid(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message, List.of(new FieldErrorDto(field, "INVALID", message)));
    }

    private static String blank(String v) {
        return v == null || v.isBlank() ? null : v.strip();
    }
}
