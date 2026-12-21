package com.blockandsole.support;

import static com.blockandsole.support.SupportController.bytes;
import static com.blockandsole.support.SupportController.noStore;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import com.blockandsole.support.SupportApi.ContactForm;
import com.blockandsole.support.SupportApi.ContactOptions;
import com.blockandsole.support.SupportApi.ContactResult;
import com.blockandsole.support.SupportApi.GuestReply;
import com.blockandsole.support.SupportApi.GuestToken;
import com.blockandsole.support.SupportApi.TicketView;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * The public contact form and guest tickets (D94). The form is rate limited per network address and per email
 * address. A guest's ticket opens only with a private link token, sent in the body (never in the URL).
 */
@RestController
@RequestMapping("/api/v1/support")
@Tag(name = "Support")
class ContactController {

    static final Limit CONTACT_PER_IP = new Limit("support-contact-ip", 5, Duration.ofHours(1));
    static final Limit CONTACT_PER_EMAIL = new Limit("support-contact-email", 5, Duration.ofHours(1));
    static final Limit GUEST_PER_IP = new Limit("support-guest-ip", 60, Duration.ofMinutes(10));
    static final String TOO_MANY = "Too many messages from here. Try again in an hour.";

    private final SupportService support;
    private final RateLimiter limiter;

    ContactController(SupportService support, RateLimiter limiter) {
        this.support = support;
        this.limiter = limiter;
    }

    @GetMapping("/contact-options")
    ResponseEntity<ContactOptions> options() {
        return noStore(support.options());
    }

    @PostMapping(path = "/contact", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<ContactResult> contact(@Valid @RequestPart("data") ContactForm data,
                                          @RequestPart(name = "files", required = false) List<MultipartFile> files,
                                          HttpServletRequest request) throws IOException {
        limiter.acquire(CONTACT_PER_IP, request.getRemoteAddr(), TOO_MANY);
        var account = CurrentUser.optionalId();
        if (account.isPresent() && CurrentUser.has("support.use")) {
            limiter.acquire(SupportController.MESSAGES_PER_ACCOUNT, String.valueOf(account.getAsLong()), TOO_MANY);
            TicketView view = support.openForAccount(account.getAsLong(), data.ticket(), support.check(bytes(files)));
            return created(new ContactResult(view.number(), true));
        }
        List<FieldErrorDto> missing = new ArrayList<>();
        if (data.name() == null || data.name().isBlank()) {
            missing.add(new FieldErrorDto("name", "REQUIRED", "Enter your name."));
        }
        if (data.email() == null || data.email().isBlank()) {
            missing.add(new FieldErrorDto("email", "REQUIRED", "Enter your email so we can reply."));
        }
        if (!missing.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Check the highlighted fields.", missing);
        }
        limiter.acquire(CONTACT_PER_EMAIL, data.email().strip().toLowerCase(Locale.ROOT), TOO_MANY);
        String number = support.openForGuest(data.name(), data.email(), data.ticket(), support.check(bytes(files)));
        return created(new ContactResult(number, false));
    }

    @PostMapping("/guest/ticket")
    ResponseEntity<TicketView> guestTicket(@Valid @RequestBody GuestToken body, HttpServletRequest request) {
        limiter.acquire(GUEST_PER_IP, request.getRemoteAddr(), "Too many tries. Try again in a few minutes.");
        return noStore(support.get(support.guest(body.token())));
    }

    @PostMapping(path = "/guest/messages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<TicketView> guestReply(@Valid @RequestPart("data") GuestReply data,
                                          @RequestPart(name = "files", required = false) List<MultipartFile> files,
                                          HttpServletRequest request) throws IOException {
        limiter.acquire(GUEST_PER_IP, request.getRemoteAddr(), "Too many tries. Try again in a few minutes.");
        long ticket = support.guest(data.token());
        limiter.acquire(SupportController.MESSAGES_PER_ACCOUNT, "guest-" + ticket, TOO_MANY);
        return noStore(support.reply(ticket, null, data.message(), support.check(bytes(files))));
    }

    @PostMapping("/guest/attachments/{id}")
    ResponseEntity<byte[]> guestAttachment(@PathVariable long id, @Valid @RequestBody GuestToken body,
                                           HttpServletRequest request) {
        limiter.acquire(GUEST_PER_IP, request.getRemoteAddr(), "Too many tries. Try again in a few minutes.");
        return SupportController.file(support.attachment(support.guest(body.token()), id));
    }

    private static <T> ResponseEntity<T> created(T body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(body);
    }
}
