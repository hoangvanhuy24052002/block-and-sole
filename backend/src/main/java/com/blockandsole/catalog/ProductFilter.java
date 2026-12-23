package com.blockandsole.catalog;

import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.math.BigDecimal;
import java.util.ArrayList;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.springframework.util.MultiValueMap;

/**
 * Product list filters, parsed from the query string (filters live in the URL). Every value is
 * checked against a pattern or a fixed list; anything else is a 400 with a field error.
 *
 * <p>URL format: {@code ?category=men/running&slug=a,b&brand=northline,vantor&size=US_M:10&colour=black
 * &price=0-100&sale=true&available=true&collection=new&q=trail&sort=price-asc&page=2}
 */
public record ProductFilter(
        String category,
        List<String> slugs,
        List<String> brands,
        List<String> genders,
        List<String> sizes,
        List<String> widths,
        List<String> colours,
        List<String> materials,
        List<String> activities,
        BigDecimal priceMin,
        BigDecimal priceMax,
        boolean sale,
        boolean available,
        String collection,
        String query,
        ProductSort sort,
        int page,
        int pageSize) {

    public static final int DEFAULT_PAGE_SIZE = 24;
    public static final int MAX_PAGE_SIZE = 48;
    static final int MAX_VALUES = 30;
    static final int MAX_PAGE = 200;

    static final Pattern SLUG = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*$");
    static final Pattern PATH = Pattern.compile("^[a-z0-9-]+(/[a-z0-9-]+){0,3}$");
    static final Pattern SIZE = Pattern.compile("^[A-Z_]{2,16}:[A-Za-z0-9. ]{1,12}$");
    static final Pattern WORD = Pattern.compile("^[\\p{L}0-9 &'-]{1,40}$");
    static final Pattern PRICE = Pattern.compile("^(\\d{1,5})?-(\\d{1,5})?$");
    static final Set<String> GENDERS = Set.of("MEN", "WOMEN", "UNISEX", "KIDS");
    static final Set<String> WIDTHS = Set.of("NARROW", "STANDARD", "WIDE", "EXTRA_WIDE");
    static final Set<String> COLOURS = Set.of("black", "white", "grey", "beige", "brown", "red", "orange", "yellow",
            "green", "blue", "navy", "purple", "pink", "multi");
    static final Set<String> COLLECTIONS = Set.of("new", "sale", "under-100", "coming-soon");

    public static ProductFilter from(MultiValueMap<String, String> params) {
        Errors errors = new Errors();
        String category = single(params, "category");
        if (category != null && !PATH.matcher(category).matches()) {
            errors.add("category", "Unknown category.");
        }
        List<String> slugs = list(params, "slug", SLUG, errors, false);
        List<String> brands = list(params, "brand", SLUG, errors, false);
        List<String> genders = upper(list(params, "gender", null, errors, false), GENDERS, "gender", errors);
        List<String> sizes = list(params, "size", SIZE, errors, false);
        List<String> widths = upper(list(params, "width", null, errors, false), WIDTHS, "width", errors);
        List<String> colours = list(params, "colour", null, errors, true).stream()
                .peek(c -> {
                    if (!COLOURS.contains(c)) {
                        errors.add("colour", "Unknown colour: " + c);
                    }
                }).toList();
        List<String> materials = list(params, "material", WORD, errors, false);
        List<String> activities = list(params, "activity", WORD, errors, false);

        BigDecimal priceMin = null;
        BigDecimal priceMax = null;
        String price = single(params, "price");
        if (price != null) {
            var m = PRICE.matcher(price);
            if (!m.matches() || price.equals("-")) {
                errors.add("price", "Use a range such as 50-100, -100 or 200-.");
            } else {
                priceMin = m.group(1) == null ? null : new BigDecimal(m.group(1));
                priceMax = m.group(2) == null ? null : new BigDecimal(m.group(2));
                if (priceMin != null && priceMax != null && priceMin.compareTo(priceMax) > 0) {
                    errors.add("price", "The lowest price must not be above the highest.");
                }
            }
        }

        String collection = single(params, "collection");
        if (collection != null && !COLLECTIONS.contains(collection)) {
            errors.add("collection", "Unknown collection.");
        }
        String query = normaliseQuery(single(params, "q"));
        ProductSort sort = ProductSort.parse(single(params, "sort"), query != null, errors);
        int page = integer(params, "page", 1, 1, MAX_PAGE, errors);
        int pageSize = integer(params, "pageSize", DEFAULT_PAGE_SIZE, 1, MAX_PAGE_SIZE, errors);
        errors.throwIfAny();

        return new ProductFilter(category, slugs, brands, genders, sizes, widths, colours, materials, activities,
                priceMin, priceMax, bool(params, "sale"), bool(params, "available"), collection, query, sort, page,
                pageSize);
    }

    /** Lower-cases, trims and collapses spaces; null when empty. At most 100 characters. */
    public static String normaliseQuery(String raw) {
        if (raw == null) {
            return null;
        }
        String q = raw.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return null;
        }
        return q.length() > 100 ? q.substring(0, 100).strip() : q;
    }

    public ProductFilter withPage(int newPage, int newPageSize) {
        return new ProductFilter(category, slugs, brands, genders, sizes, widths, colours, materials, activities, priceMin,
                priceMax, sale, available, collection, query, sort, newPage, newPageSize);
    }

    /**
     * Stable cache key: the same filters in any order give the same key, and different filters never do. "Not set" is
     * {@code -}; anything typed by a visitor starts with {@code =} and has the separators escaped, so a search for
     * "null" or "a|b" can't be taken for another list (I25).
     */
    public String cacheKey() {
        return String.join("|", part(category), sorted(slugs), sorted(brands), sorted(genders), sorted(sizes),
                sorted(widths), sorted(colours), sorted(materials), sorted(activities), part(priceMin),
                part(priceMax), part(sale), part(available), part(collection),
                part(query), sort.name(), String.valueOf(page), String.valueOf(pageSize));
    }

    private static String part(Object value) {
        return value == null ? "-" : "=" + escape(value.toString());
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("|", "\\p").replace(",", "\\c");
    }

    private static String sorted(List<String> values) {
        return new TreeSet<>(values).stream().map(ProductFilter::escape).collect(java.util.stream.Collectors.joining(","));
    }

    private static String single(MultiValueMap<String, String> params, String name) {
        String value = params.getFirst(name);
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static List<String> list(MultiValueMap<String, String> params, String name, Pattern pattern, Errors errors,
                                     boolean lowerCase) {
        List<String> raw = params.getOrDefault(name, List.of());
        List<String> out = new ArrayList<>();
        for (String entry : raw) {
            for (String part : entry.split(",")) {
                String v = part.strip();
                if (v.isEmpty()) {
                    continue;
                }
                if (lowerCase) {
                    v = v.toLowerCase(Locale.ROOT);
                }
                if (pattern != null && !pattern.matcher(v).matches()) {
                    errors.add(name, "Invalid value.");
                    continue;
                }
                if (!out.contains(v)) {
                    out.add(v);
                }
            }
        }
        if (out.size() > MAX_VALUES) {
            errors.add(name, "Too many values (max " + MAX_VALUES + ").");
        }
        return out;
    }

    private static List<String> upper(List<String> values, Set<String> allowed, String field, Errors errors) {
        List<String> out = values.stream().map(v -> v.toUpperCase(Locale.ROOT).replace('-', '_')).toList();
        out.stream().filter(v -> !allowed.contains(v)).findFirst()
                .ifPresent(v -> errors.add(field, "Unknown value: " + v));
        return out;
    }

    private static boolean bool(MultiValueMap<String, String> params, String name) {
        return "true".equalsIgnoreCase(params.getFirst(name));
    }

    private static int integer(MultiValueMap<String, String> params, String name, int fallback, int min, int max,
                               Errors errors) {
        String raw = params.getFirst(name);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            int v = Integer.parseInt(raw.strip());
            if (v < min || v > max) {
                errors.add(name, "Must be between " + min + " and " + max + ".");
                return fallback;
            }
            return v;
        } catch (NumberFormatException e) {
            errors.add(name, "Must be a whole number.");
            return fallback;
        }
    }

    /** Collects every field problem so the client sees them all at once. */
    static final class Errors {
        private final List<FieldErrorDto> errors = new ArrayList<>();

        void add(String field, String message) {
            errors.add(new FieldErrorDto(field, "INVALID", message));
        }

        void throwIfAny() {
            if (!errors.isEmpty()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some filters are not valid.", errors);
            }
        }
    }
}
