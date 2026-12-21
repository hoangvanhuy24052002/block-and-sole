package com.blockandsole.store;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;

/**
 * Opening hours worked out in the store's own time zone (D93). A holiday entry for a date wins over the weekly
 * hours of that day; a holiday with no times, or a day with no weekly row, is closed.
 */
final class StoreHours {

    private StoreHours() {
    }

    record Span(LocalTime opens, LocalTime closes) {
    }

    record Holiday(LocalDate date, Span span, String note) {
    }

    /**
     * One day's hours. {@code span} null means closed. {@code note}: the holiday name when holiday hours apply.
     * {@code openNow}: whether the store is open at the instant asked about (only meaningful for today).
     */
    record Day(LocalDate date, Span span, String note, boolean openNow) {
    }

    static Day day(ZoneId zone, Instant now, LocalDate date, Map<DayOfWeek, Span> weekly, Map<LocalDate, Holiday> holidays) {
        Holiday h = holidays.get(date);
        Span span = h != null ? h.span() : weekly.get(date.getDayOfWeek());
        ZonedDateTime local = now.atZone(zone);
        boolean open = span != null && local.toLocalDate().equals(date)
                && !local.toLocalTime().isBefore(span.opens()) && local.toLocalTime().isBefore(span.closes());
        return new Day(date, span, h == null ? null : h.note(), open);
    }

    static Day today(ZoneId zone, Instant now, Map<DayOfWeek, Span> weekly, Map<LocalDate, Holiday> holidays) {
        return day(zone, now, now.atZone(zone).toLocalDate(), weekly, holidays);
    }
}
