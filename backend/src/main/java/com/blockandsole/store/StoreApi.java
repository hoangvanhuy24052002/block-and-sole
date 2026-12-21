package com.blockandsole.store;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

/** The store locator and its staff editor (spec section 18, D93). Times are local to each store ("HH:mm"). */
public final class StoreApi {

    private StoreApi() {
    }

    static final String PLAIN = "^[^<>]*$";
    static final String PLAIN_MESSAGE = "Use plain text without < or >.";
    static final String TIME = "^([01][0-9]|2[0-3]):[0-5][0-9]$";
    static final String TIME_MESSAGE = "Use a time like 09:30.";

    // --- public ----------------------------------------------------------------------------------

    public record Image(long id, String url, String srcSet, int width, int height, String alt) {
    }

    /** Today's hours in the store's time zone. {@code opensAt} null: closed today. {@code note}: holiday name. */
    public record Today(LocalDate date, String opensAt, String closesAt, boolean openNow, String note) {
    }

    /** One day of the week, ISO numbering (1 = Monday). {@code opensAt} null: closed. */
    public record DayHours(int day, String opensAt, String closesAt) {
    }

    public record HolidayHours(long id, LocalDate date, String opensAt, String closesAt, String note) {
    }

    /** {@code directionsUrl}: opens the address in the visitor's own map app; no map key needed. */
    public record StoreSummary(String slug, String name, String addressLine1, String addressLine2, String city,
                               String province, String postalCode, String phone, boolean offersPickup, String timeZone,
                               Today today, String directionsUrl, Image image) {
    }

    /**
     * {@code matchedBy}: ALL (no search), TEXT (name, city or province), POSTAL_AREA (same first three
     * characters), POSTAL_REGION (same first letter: no store in that area, these are the nearest region's), NONE.
     */
    public record StoreSearch(List<StoreSummary> stores, String matchedBy) {
    }

    public record StoreDetail(StoreSummary store, String description, List<DayHours> week,
                              List<HolidayHours> upcomingHolidays, List<Image> images) {
    }

    /** {@code level}: IN_STOCK, LOW (1 or 2 left) or OUT at this store. */
    public record SizeStock(String sku, String size, String level) {
    }

    public record ColourStock(String name, String styleCode, List<SizeStock> sizes) {
    }

    public record StoreStock(String productSlug, String productName, String brand, List<ColourStock> colours) {
    }

    // --- staff -----------------------------------------------------------------------------------

    public record AdminStoreRow(long id, String code, String name, String city, String province, String slug,
                                boolean listed, boolean offersPickup, boolean active, int images) {
    }

    public record AdminStore(long id, String code, String name, boolean active, String slug, String addressLine1,
                             String addressLine2, String city, String province, String postalCode, String phone,
                             String description, String timeZone, boolean offersPickup, boolean listed,
                             List<DayHours> week, List<HolidayHours> holidays, List<Image> images, long version) {
    }

    public record DetailsInput(
            @NotBlank(message = "Add a web address name.") @Size(max = 80)
            @Pattern(regexp = "^[a-z0-9]+(-[a-z0-9]+)*$", message = "Use lower-case letters, numbers and dashes.") String slug,
            @NotBlank(message = "Add the street address.") @Size(max = 120) @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE)
            String addressLine1,
            @Size(max = 120) @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String addressLine2,
            @NotBlank(message = "Add the city.") @Size(max = 80) @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String city,
            @NotBlank(message = "Choose a province.")
            @Pattern(regexp = "AB|BC|MB|NB|NL|NS|NT|NU|ON|PE|QC|SK|YT", message = "Choose a province.") String province,
            @NotBlank(message = "Add the postal code.")
            @Pattern(regexp = "^\\s*[A-Za-z][0-9][A-Za-z] ?[0-9][A-Za-z][0-9]\\s*$", message = "Enter a postal code like M5V 2T6.")
            String postalCode,
            @Size(max = 20) @Pattern(regexp = "^[0-9 ()+.-]*$", message = "Use digits, spaces and ( ) + - only.") String phone,
            @Size(max = 500) @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String description,
            @NotBlank @Pattern(regexp = "America/(St_Johns|Halifax|Moncton|Toronto|Winnipeg|Regina|Edmonton|Vancouver|Whitehorse)",
                    message = "Choose a time zone.") String timeZone,
            boolean offersPickup,
            boolean listed,
            @NotNull Long version) {
    }

    public record DayInput(@NotNull Integer day,
                           @Pattern(regexp = TIME, message = TIME_MESSAGE) String opensAt,
                           @Pattern(regexp = TIME, message = TIME_MESSAGE) String closesAt) {
    }

    /** All seven days; a day with no times is closed. */
    public record HoursInput(@NotNull @Size(min = 7, max = 7) List<@Valid DayInput> days, @NotNull Long version) {
    }

    public record HolidayInput(@NotNull LocalDate date,
                               @Pattern(regexp = TIME, message = TIME_MESSAGE) String opensAt,
                               @Pattern(regexp = TIME, message = TIME_MESSAGE) String closesAt,
                               @NotBlank(message = "Name the day, like Boxing Day.") @Size(max = 80)
                               @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String note) {
    }

    public record ImageAlt(@NotBlank(message = "Describe the photo.") @Size(max = 200)
                           @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String alt) {
    }

}
