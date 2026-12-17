package com.blockandsole.analytics;

import com.blockandsole.analytics.AnalyticsApi.Range;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * A date range in the store time zone: from the start of {@code from} to the end of {@code to}, both included,
 * plus the previous period of the same length that ends the day before {@code from}.
 */
record Period(LocalDate from, LocalDate to, ZoneId zone) {

    static final int MAX_DAYS = 731;

    static Period parse(String from, String to, ZoneId zone, Clock clock) {
        LocalDate today = LocalDate.now(clock.withZone(zone));
        LocalDate end = to == null || to.isBlank() ? today : date(to, "to");
        LocalDate start = from == null || from.isBlank() ? end.minusDays(29) : date(from, "from");
        if (start.isAfter(end)) {
            throw invalid("from", "The start date must be on or before the end date.");
        }
        if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_DAYS) {
            throw invalid("from", "Choose a range of at most two years.");
        }
        return new Period(start, end, zone);
    }

    private static LocalDate date(String value, String field) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw invalid(field, "Use a date like 2026-12-31.");
        }
    }

    private static ApiException invalid(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message, List.of(new FieldErrorDto(field, "INVALID", message)));
    }

    long days() {
        return ChronoUnit.DAYS.between(from, to) + 1;
    }

    Period previous() {
        return new Period(from.minusDays(days()), from.minusDays(1), zone);
    }

    Timestamp start() {
        return Timestamp.from(from.atStartOfDay(zone).toInstant());
    }

    Timestamp end() {
        return Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant());
    }

    Range range() {
        Period p = previous();
        return new Range(from, to, p.from(), p.to(), zone.getId());
    }
}
