package com.blockandsole.analytics;

import com.blockandsole.analytics.AnalyticsApi.Dashboard;
import com.blockandsole.analytics.AnalyticsApi.Report;
import com.blockandsole.analytics.AnalyticsApi.ReportInfo;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The admin dashboard and sales reports for staff with {@code analytics.view}. Dates are YYYY-MM-DD, inclusive. */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAuthority('analytics.view')")
@Tag(name = "Admin: dashboard and analytics")
class AnalyticsController {

    private final DashboardService dashboard;
    private final AnalyticsService analytics;

    AnalyticsController(DashboardService dashboard, AnalyticsService analytics) {
        this.dashboard = dashboard;
        this.analytics = analytics;
    }

    @GetMapping("/dashboard")
    ResponseEntity<Dashboard> dashboard(@RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(dashboard.dashboard(from, to));
    }

    @GetMapping("/analytics")
    List<ReportInfo> reports() {
        return analytics.reports();
    }

    @GetMapping("/analytics/{key}")
    ResponseEntity<Report> report(@PathVariable String key, @RequestParam(required = false) String from,
                                  @RequestParam(required = false) String to, @RequestParam(required = false) String groupBy) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(analytics.report(key, from, to, groupBy));
    }

    /** The same table as CSV (UTF-8 with a byte-order mark for spreadsheets; formula guard on text cells). */
    @GetMapping(value = "/analytics/{key}.csv")
    ResponseEntity<byte[]> csv(@PathVariable String key, @RequestParam(required = false) String from,
                               @RequestParam(required = false) String to, @RequestParam(required = false) String groupBy) {
        Report report = analytics.report(key, from, to, groupBy);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.setContentDisposition(ContentDisposition.attachment().filename(AnalyticsService.fileName(report)).build());
        headers.setCacheControl(CacheControl.noStore());
        return ResponseEntity.ok().headers(headers).body(analytics.csv(report).getBytes(StandardCharsets.UTF_8));
    }
}
