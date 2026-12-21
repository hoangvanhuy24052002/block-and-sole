package com.blockandsole.support;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import com.blockandsole.support.SupportApi.NewTicket;
import com.blockandsole.support.SupportApi.Reply;
import com.blockandsole.support.SupportApi.TicketPage;
import com.blockandsole.support.SupportApi.TicketView;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** The signed-in customer's support tickets. Another account's ticket is a 404, never 403. */
@RestController
@RequestMapping("/api/v1/account/support")
@PreAuthorize("hasAuthority('support.use')")
@Tag(name = "Support")
class SupportController {

    static final int MAX_PAGE_SIZE = 50;
    /** Messages from one account: generous for a conversation, tight enough to stop a flood. */
    static final Limit MESSAGES_PER_ACCOUNT = new Limit("support-message", 30, Duration.ofHours(1));

    private final SupportService support;
    private final RateLimiter limiter;

    SupportController(SupportService support, RateLimiter limiter) {
        this.support = support;
        this.limiter = limiter;
    }

    @GetMapping("/tickets")
    ResponseEntity<TicketPage> list(@RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int pageSize) {
        return noStore(support.list(CurrentUser.id(), Math.max(1, page), Math.min(MAX_PAGE_SIZE, Math.max(1, pageSize))));
    }

    @GetMapping("/tickets/{number}")
    ResponseEntity<TicketView> get(@PathVariable String number) {
        return noStore(support.get(support.own(number, CurrentUser.id())));
    }

    @PostMapping(path = "/tickets", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<TicketView> open(@Valid @RequestPart("data") NewTicket data,
                                    @RequestPart(name = "files", required = false) List<MultipartFile> files) throws IOException {
        long user = CurrentUser.id();
        limiter.acquire(MESSAGES_PER_ACCOUNT, String.valueOf(user), "You've sent a lot of messages. Try again in an hour.");
        TicketView view = support.openForAccount(user, data, support.check(bytes(files)));
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(view);
    }

    @PostMapping(path = "/tickets/{number}/messages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<TicketView> reply(@PathVariable String number, @Valid @RequestPart("data") Reply data,
                                     @RequestPart(name = "files", required = false) List<MultipartFile> files) throws IOException {
        long user = CurrentUser.id();
        long ticket = support.own(number, user);
        limiter.acquire(MESSAGES_PER_ACCOUNT, String.valueOf(user), "You've sent a lot of messages. Try again in an hour.");
        return noStore(support.reply(ticket, user, data.message(), support.check(bytes(files))));
    }

    @GetMapping("/tickets/{number}/attachments/{id}")
    ResponseEntity<byte[]> attachment(@PathVariable String number, @PathVariable long id) {
        return file(support.attachment(support.own(number, CurrentUser.id()), id));
    }

    // ---------------------------------------------------------------------------------------------

    static List<byte[]> bytes(List<MultipartFile> files) throws IOException {
        List<byte[]> out = new ArrayList<>();
        if (files == null) {
            return out;
        }
        for (MultipartFile f : files) {
            if (f.isEmpty()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "One of the files is empty.");
            }
            out.add(f.getBytes());
        }
        return out;
    }

    /** A private file: never cached by shared caches, never rendered as anything but the checked image type. */
    static ResponseEntity<byte[]> file(Tickets.File f) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .contentType(MediaType.parseMediaType(f.mediaType()))
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Disposition", "inline")
                .body(f.bytes());
    }

    static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
