package com.blockandsole.support;

import static com.blockandsole.support.SupportController.bytes;
import static com.blockandsole.support.SupportController.noStore;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.support.SupportAdminService.Filter;
import com.blockandsole.support.SupportApi.AdminPage;
import com.blockandsole.support.SupportApi.AdminView;
import com.blockandsole.support.SupportApi.Counts;
import com.blockandsole.support.SupportApi.StaffReply;
import com.blockandsole.support.SupportApi.TicketUpdate;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** The staff support inbox (D97). Needs {@code support.manage}. */
@RestController
@RequestMapping("/api/v1/admin/support")
@PreAuthorize("hasAuthority('support.manage')")
@Tag(name = "Support (staff)")
class SupportAdminController {

    static final int MAX_PAGE_SIZE = 100;

    private final SupportAdminService support;
    private final SupportService customer;

    SupportAdminController(SupportAdminService support, SupportService customer) {
        this.support = support;
        this.customer = customer;
    }

    @GetMapping("/tickets")
    ResponseEntity<AdminPage> list(@RequestParam(required = false) String status,
                                   @RequestParam(required = false) String category,
                                   @RequestParam(required = false) String priority,
                                   @RequestParam(required = false) Long storeId,
                                   @RequestParam(required = false) String assigned,
                                   @RequestParam(required = false) String q,
                                   @RequestParam(defaultValue = "1") int page,
                                   @RequestParam(defaultValue = "25") int pageSize) {
        check(status, "ACTIVE|" + SupportApi.STATUSES);
        check(category, SupportApi.CATEGORIES);
        check(priority, SupportApi.PRIORITIES);
        check(assigned, "me|none");
        if (q != null && q.length() > 100) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Search with at most 100 characters.");
        }
        return noStore(support.list(new Filter(status, category, priority, storeId, assigned, q), CurrentUser.id(),
                Math.max(1, page), Math.min(MAX_PAGE_SIZE, Math.max(1, pageSize))));
    }

    @GetMapping("/counts")
    ResponseEntity<Counts> counts() {
        return noStore(support.counts());
    }

    @GetMapping("/tickets/{number}")
    ResponseEntity<AdminView> get(@PathVariable String number) {
        return noStore(support.get(number));
    }

    @PostMapping(path = "/tickets/{number}/messages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<AdminView> reply(@PathVariable String number, @Valid @RequestPart("data") StaffReply data,
                                    @RequestPart(name = "files", required = false) List<MultipartFile> files) throws IOException {
        return noStore(support.reply(number, data.message(), data.internal(), customer.check(bytes(files)), CurrentUser.id()));
    }

    @PutMapping("/tickets/{number}")
    ResponseEntity<AdminView> update(@PathVariable String number, @Valid @RequestBody TicketUpdate body) {
        return noStore(support.update(number, body, CurrentUser.id()));
    }

    @GetMapping("/tickets/{number}/attachments/{id}")
    ResponseEntity<byte[]> attachment(@PathVariable String number, @PathVariable long id) {
        return SupportController.file(support.attachment(number, id));
    }

    private static void check(String value, String allowed) {
        if (value != null && !value.matches(allowed)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Unknown filter value.");
        }
    }
}
