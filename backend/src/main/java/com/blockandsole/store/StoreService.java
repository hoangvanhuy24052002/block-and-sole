package com.blockandsole.store;

import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.storage.StorageProperties;
import com.blockandsole.shared.storage.StorageService;
import com.blockandsole.store.StoreApi.ColourStock;
import com.blockandsole.store.StoreApi.DayHours;
import com.blockandsole.store.StoreApi.HolidayHours;
import com.blockandsole.store.StoreApi.Image;
import com.blockandsole.store.StoreApi.SizeStock;
import com.blockandsole.store.StoreApi.StoreDetail;
import com.blockandsole.store.StoreApi.StoreSearch;
import com.blockandsole.store.StoreApi.StoreStock;
import com.blockandsole.store.StoreApi.StoreSummary;
import com.blockandsole.store.StoreApi.Today;
import com.blockandsole.store.StoreHours.Holiday;
import com.blockandsole.store.StoreHours.Span;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The public store locator (D93): listed, active stores with today's hours in their own time zone, search by
 * name, city, province or postal code, and stock by store for a product. No map provider is called.
 */
@Service
public class StoreService {

    static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final Pattern POSTAL = Pattern.compile("^([A-Za-z][0-9][A-Za-z])\\s?([0-9][A-Za-z][0-9])?$");
    static final Map<String, String> PROVINCES = Map.ofEntries(Map.entry("AB", "Alberta"),
            Map.entry("BC", "British Columbia"), Map.entry("MB", "Manitoba"), Map.entry("NB", "New Brunswick"),
            Map.entry("NL", "Newfoundland and Labrador"), Map.entry("NS", "Nova Scotia"),
            Map.entry("NT", "Northwest Territories"), Map.entry("NU", "Nunavut"), Map.entry("ON", "Ontario"),
            Map.entry("PE", "Prince Edward Island"), Map.entry("QC", "Quebec"), Map.entry("SK", "Saskatchewan"),
            Map.entry("YT", "Yukon"));
    /** Written as folded: without accents and hyphens. Only names that differ from the English one. */
    private static final Map<String, String> PROVINCES_FR = Map.of("BC", "colombie britannique", "NB", "nouveau brunswick",
            "NL", "terre neuve et labrador", "NS", "nouvelle ecosse", "NT", "territoires du nord ouest",
            "PE", "ile du prince edouard");
    /** The same folding as {@link #fold} for a column. */
    private static final String FOLDED = "translate(lower(%s), 'àâäçéèêëîïôöùûüÿ-’', 'aaaceeeeiioouuuy ''')";

    /** Lower case without accents, and spaces for hyphens: "Trois-Rivières" is found as "trois rivieres". */
    static String fold(String text) {
        return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replace('-', ' ').replace('’', '\'');
    }

    private final JdbcClient jdbc;
    private final StorageService storage;
    private final List<Integer> widths;
    private final Clock clock;

    StoreService(JdbcClient jdbc, StorageService storage, StorageProperties storageProperties, Clock clock) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.widths = storageProperties.limits().responsiveWidths();
        this.clock = clock;
    }

    // --- rows ------------------------------------------------------------------------------------

    record Row(long id, String slug, String name, String line1, String line2, String city, String province,
               String postalCode, String phone, String description, String timeZone, boolean pickup) {
    }

    private static final String COLUMNS = """
            SELECT id, slug, name, address_line1, address_line2, city, province, postal_code, phone, description,
                   time_zone, offers_pickup FROM location
            """;

    private static Row row(ResultSet rs) throws SQLException {
        return new Row(rs.getLong("id"), rs.getString("slug"), rs.getString("name"), rs.getString("address_line1"),
                rs.getString("address_line2"), rs.getString("city"), rs.getString("province"), rs.getString("postal_code"),
                rs.getString("phone"), rs.getString("description"), rs.getString("time_zone"), rs.getBoolean("offers_pickup"));
    }

    private List<Row> listed(String where, Map<String, Object> params) {
        var q = jdbc.sql(COLUMNS + " WHERE listed AND active AND type = 'STORE' " + where + " ORDER BY province, city, name");
        for (var e : params.entrySet()) {
            q = q.param(e.getKey(), e.getValue());
        }
        return q.query((rs, n) -> row(rs)).list();
    }

    // --- search ----------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public StoreSearch search(String query) {
        String q = query == null ? "" : query.strip();
        if (q.isEmpty()) {
            return new StoreSearch(summaries(listed("", Map.of())), "ALL");
        }
        var postal = POSTAL.matcher(q);
        if (postal.matches()) {
            String area = postal.group(1).toUpperCase(Locale.ROOT);
            List<Row> same = listed("AND left(postal_code, 3) = :area", Map.of("area", area));
            if (!same.isEmpty()) {
                return new StoreSearch(summaries(same), "POSTAL_AREA");
            }
            List<Row> region = listed("AND left(postal_code, 1) = :region", Map.of("region", area.substring(0, 1)));
            return new StoreSearch(summaries(region), region.isEmpty() ? "NONE" : "POSTAL_REGION");
        }
        String text = fold(q);
        List<String> provinceCodes = PROVINCES.entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase(q) || fold(e.getValue()).startsWith(text)
                        || PROVINCES_FR.getOrDefault(e.getKey(), "").startsWith(text))
                .map(Map.Entry::getKey).toList();
        String like = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        Map<String, Object> p = new HashMap<>();
        p.put("like", like);
        String where = "AND (" + FOLDED.formatted("city") + " LIKE :like OR " + FOLDED.formatted("name") + " LIKE :like";
        if (!provinceCodes.isEmpty()) {
            where += " OR province IN (:provinces)";
            p.put("provinces", provinceCodes);
        }
        List<Row> found = listed(where + ")", p);
        return new StoreSearch(summaries(found), found.isEmpty() ? "NONE" : "TEXT");
    }

    @Transactional(readOnly = true)
    public StoreDetail detail(String slug) {
        Row r = listed("AND slug = :slug", Map.of("slug", slug)).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Store"));
        Map<DayOfWeek, Span> weekly = weekly(r.id());
        LocalDate today = clock.instant().atZone(zone(r)).toLocalDate();
        List<HolidayHours> upcoming = holidays(r.id(), today, today.plusDays(60));
        return new StoreDetail(summary(r, weekly, holidayMap(upcoming)), r.description(), week(weekly), upcoming, images(r.id()));
    }

    // --- stock by store ----------------------------------------------------------------------------

    /** Sizes of a live product at this store: in stock, low (1 or 2 left) or out. */
    @Transactional(readOnly = true)
    public StoreStock stock(String slug, String productSlug) {
        Row store = listed("AND slug = :slug", Map.of("slug", slug)).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Store"));
        var product = jdbc.sql("""
                        SELECT p.id, p.slug, p.name, b.name AS brand FROM product p JOIN brand b ON b.id = p.brand_id
                        WHERE p.slug = :p AND p.status = 'ACTIVE'
                        """)
                .param("p", productSlug)
                .query((rs, n) -> new Object[] {rs.getLong("id"), rs.getString("slug"), rs.getString("name"), rs.getString("brand")})
                .optional().orElseThrow(() -> ApiException.notFound("Product"));
        Map<String, ColourStockBuilder> colours = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT c.name AS colour, c.style_code, v.sku, v.size_label,
                               COALESCE(i.on_hand - i.reserved, 0) AS available
                        FROM colourway c JOIN product_variant v ON v.colourway_id = c.id AND v.active
                        LEFT JOIN inventory i ON i.variant_id = v.id AND i.location_id = :loc
                        WHERE c.product_id = :p AND c.active
                        ORDER BY c.position, c.id, v.size_sort, v.id
                        """)
                .param("loc", store.id()).param("p", (long) product[0])
                .query((rs, n) -> {
                    int available = rs.getInt("available");
                    colours.computeIfAbsent(rs.getString("style_code"), k -> {
                        try {
                            return new ColourStockBuilder(rs.getString("colour"), k);
                        } catch (SQLException e) {
                            throw new IllegalStateException(e);
                        }
                    }).sizes.add(new SizeStock(rs.getString("sku"), rs.getString("size_label"),
                            available <= 0 ? "OUT" : available <= 2 ? "LOW" : "IN_STOCK"));
                    return null;
                })
                .list();
        return new StoreStock((String) product[1], (String) product[2], (String) product[3],
                colours.values().stream().map(b -> new ColourStock(b.name, b.styleCode, b.sizes)).toList());
    }

    private static final class ColourStockBuilder {
        final String name;
        final String styleCode;
        final List<SizeStock> sizes = new ArrayList<>();

        ColourStockBuilder(String name, String styleCode) {
            this.name = name;
            this.styleCode = styleCode;
        }
    }

    // --- building views ---------------------------------------------------------------------------

    private List<StoreSummary> summaries(List<Row> rows) {
        List<StoreSummary> out = new ArrayList<>();
        for (Row r : rows) {
            LocalDate today = clock.instant().atZone(zone(r)).toLocalDate();
            out.add(summary(r, weekly(r.id()), holidayMap(holidays(r.id(), today, today))));
        }
        return out;
    }

    private StoreSummary summary(Row r, Map<DayOfWeek, Span> weekly, Map<LocalDate, Holiday> holidays) {
        StoreHours.Day day = StoreHours.today(zone(r), clock.instant(), weekly, holidays);
        Today today = new Today(day.date(), day.span() == null ? null : HH_MM.format(day.span().opens()),
                day.span() == null ? null : HH_MM.format(day.span().closes()), day.openNow(), day.note());
        List<Image> images = images(r.id());
        return new StoreSummary(r.slug(), r.name(), r.line1(), r.line2(), r.city(), r.province(), r.postalCode(), r.phone(),
                r.pickup(), r.timeZone(), today, directions(r), images.isEmpty() ? null : images.get(0));
    }

    static ZoneId zone(Row r) {
        return ZoneId.of(r.timeZone());
    }

    /** A plain maps address link: the visitor's device opens it in its own map app (D93). */
    static String directions(Row r) {
        String address = String.join(", ", r.line1(), r.city() + " " + r.province(), r.postalCode(), "Canada");
        return "https://www.google.com/maps/dir/?api=1&destination=" + URLEncoder.encode(address, StandardCharsets.UTF_8);
    }

    Map<DayOfWeek, Span> weekly(long locationId) {
        Map<DayOfWeek, Span> out = new EnumMap<>(DayOfWeek.class);
        jdbc.sql("SELECT day_of_week, opens_at, closes_at FROM store_hours WHERE location_id = :l").param("l", locationId)
                .query((rs, n) -> out.put(DayOfWeek.of(rs.getInt("day_of_week")),
                        new Span(rs.getTime("opens_at").toLocalTime(), rs.getTime("closes_at").toLocalTime())))
                .list();
        return out;
    }

    static List<DayHours> week(Map<DayOfWeek, Span> weekly) {
        List<DayHours> out = new ArrayList<>();
        for (DayOfWeek d : DayOfWeek.values()) {
            Span s = weekly.get(d);
            out.add(new DayHours(d.getValue(), s == null ? null : HH_MM.format(s.opens()), s == null ? null : HH_MM.format(s.closes())));
        }
        return out;
    }

    List<HolidayHours> holidays(long locationId, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                        SELECT id, on_date, opens_at, closes_at, note FROM store_holiday_hours
                        WHERE location_id = :l AND on_date BETWEEN :from AND :to ORDER BY on_date
                        """)
                .param("l", locationId).param("from", Date.valueOf(from)).param("to", Date.valueOf(to))
                .query((rs, n) -> new HolidayHours(rs.getLong("id"), rs.getDate("on_date").toLocalDate(),
                        rs.getTime("opens_at") == null ? null : HH_MM.format(rs.getTime("opens_at").toLocalTime()),
                        rs.getTime("closes_at") == null ? null : HH_MM.format(rs.getTime("closes_at").toLocalTime()),
                        rs.getString("note")))
                .list();
    }

    static Map<LocalDate, Holiday> holidayMap(List<HolidayHours> list) {
        Map<LocalDate, Holiday> out = new HashMap<>();
        for (HolidayHours h : list) {
            Span span = h.opensAt() == null ? null : new Span(LocalTime.parse(h.opensAt()), LocalTime.parse(h.closesAt()));
            out.put(h.date(), new Holiday(h.date(), span, h.note()));
        }
        return out;
    }

    List<Image> images(long locationId) {
        return jdbc.sql("""
                        SELECT id, storage_provider, storage_key, url, width, height, alt_text FROM store_image
                        WHERE location_id = :l ORDER BY position, id
                        """)
                .param("l", locationId)
                .query((rs, n) -> {
                    boolean same = storage.provider().name().equals(rs.getString("storage_provider"));
                    String key = rs.getString("storage_key");
                    int width = rs.getInt("width");
                    return new Image(rs.getLong("id"), same ? storage.url(key) : rs.getString("url"),
                            same ? storage.srcSet(key, width, widths) : rs.getString("url") + " " + width + "w",
                            width, rs.getInt("height"), rs.getString("alt_text"));
                })
                .list();
    }
}
