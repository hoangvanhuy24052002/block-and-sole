package com.blockandsole.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockandsole.store.StoreHours.Day;
import com.blockandsole.store.StoreHours.Holiday;
import com.blockandsole.store.StoreHours.Span;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Opening hours in each store's own time zone, with holidays winning over the weekly hours (D93). */
class StoreHoursTest {

    private static final ZoneId TORONTO = ZoneId.of("America/Toronto");
    private static final ZoneId VANCOUVER = ZoneId.of("America/Vancouver");
    private static final Map<DayOfWeek, Span> WEEK = Map.of(
            DayOfWeek.MONDAY, new Span(LocalTime.of(10, 0), LocalTime.of(20, 0)),
            DayOfWeek.FRIDAY, new Span(LocalTime.of(10, 0), LocalTime.of(21, 0)),
            DayOfWeek.SATURDAY, new Span(LocalTime.of(10, 0), LocalTime.of(19, 0)));

    @Test
    void theSameMomentIsOpenInTorontoAndClosedInVancouver() {
        // Monday 2026-12-21 at 15:30 UTC: 10:30 in Toronto, 07:30 in Vancouver.
        Instant now = Instant.parse("2026-12-21T15:30:00Z");
        assertThat(StoreHours.today(TORONTO, now, WEEK, Map.of()).openNow()).isTrue();
        Day vancouver = StoreHours.today(VANCOUVER, now, WEEK, Map.of());
        assertThat(vancouver.openNow()).isFalse();
        assertThat(vancouver.span().opens()).isEqualTo(LocalTime.of(10, 0));
    }

    @Test
    void theDateIsTheStoresOwnDate() {
        // 2026-12-26 03:00 UTC is still Friday 25 December in Vancouver (19:00).
        Instant now = Instant.parse("2026-12-26T03:00:00Z");
        assertThat(StoreHours.today(VANCOUVER, now, WEEK, Map.of()).date()).isEqualTo(LocalDate.of(2026, 12, 25));
        assertThat(StoreHours.today(TORONTO, now, WEEK, Map.of()).date()).isEqualTo(LocalDate.of(2026, 12, 25));
        assertThat(StoreHours.today(ZoneId.of("America/Halifax"), now, WEEK, Map.of()).date())
                .isEqualTo(LocalDate.of(2026, 12, 25));
    }

    @Test
    void aHolidayWinsOverTheWeeklyHours() {
        LocalDate christmas = LocalDate.of(2026, 12, 25); // a Friday
        LocalDate boxing = LocalDate.of(2026, 12, 26);    // a Saturday
        Map<LocalDate, Holiday> holidays = Map.of(
                christmas, new Holiday(christmas, null, "Christmas Day"),
                boxing, new Holiday(boxing, new Span(LocalTime.of(12, 0), LocalTime.of(17, 0)), "Boxing Day"));

        Day closed = StoreHours.today(TORONTO, Instant.parse("2026-12-25T17:00:00Z"), WEEK, holidays);
        assertThat(closed.span()).isNull();
        assertThat(closed.openNow()).isFalse();
        assertThat(closed.note()).isEqualTo("Christmas Day");

        // 11:00 in Toronto on Boxing Day: the weekly Saturday hours say open, the holiday says not yet.
        Day boxingMorning = StoreHours.today(TORONTO, Instant.parse("2026-12-26T16:00:00Z"), WEEK, holidays);
        assertThat(boxingMorning.openNow()).isFalse();
        assertThat(boxingMorning.span().opens()).isEqualTo(LocalTime.of(12, 0));
        assertThat(StoreHours.today(TORONTO, Instant.parse("2026-12-26T18:00:00Z"), WEEK, holidays).openNow()).isTrue();
    }

    @Test
    void aDayWithoutHoursIsClosedAndClosingTimeIsExclusive() {
        // Sunday: no weekly row.
        assertThat(StoreHours.today(TORONTO, Instant.parse("2026-12-20T17:00:00Z"), WEEK, Map.of()).span()).isNull();
        // Monday 20:00 in Toronto is closing time.
        assertThat(StoreHours.today(TORONTO, Instant.parse("2026-12-22T01:00:00Z"), WEEK, Map.of()).openNow()).isFalse();
        assertThat(StoreHours.today(TORONTO, Instant.parse("2026-12-22T00:59:00Z"), WEEK, Map.of()).openNow()).isTrue();
    }
}
