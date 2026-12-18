package com.blockandsole.returns;

import com.blockandsole.returns.ReturnApi.AdminPage;
import com.blockandsole.returns.ReturnApi.AdminView;
import com.blockandsole.returns.ReturnApi.Counts;
import com.blockandsole.returns.ReturnApi.ReceiveInput;
import com.blockandsole.returns.ReturnApi.RefundInput;
import com.blockandsole.returns.ReturnApi.RejectInput;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Returns for staff. Reading needs {@code returns.manage}, or {@code returns.receive} for drop-off returns at
 * the assigned store; the service checks each step's own permission ({@code refund.issue} for refunds).
 */
@RestController
@RequestMapping("/api/v1/admin/returns")
@Tag(name = "Admin: returns")
@PreAuthorize("hasAnyAuthority('returns.manage', 'returns.receive')")
class ReturnAdminController {

    private final ReturnAdminService returns;

    ReturnAdminController(ReturnAdminService returns) {
        this.returns = returns;
    }

    @GetMapping
    ResponseEntity<AdminPage> list(@RequestParam(required = false) String status, @RequestParam(required = false) String q,
                                   @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "25") int pageSize) {
        return ReturnController.noStore(returns.list(status, q, page, pageSize));
    }

    @GetMapping("/counts")
    ResponseEntity<Counts> counts() {
        return ReturnController.noStore(returns.counts());
    }

    @GetMapping("/{number}")
    ResponseEntity<AdminView> get(@PathVariable String number) {
        return ReturnController.noStore(returns.get(number));
    }

    @PostMapping("/{number}/approve")
    AdminView approve(@PathVariable String number) {
        return returns.approve(number);
    }

    @PostMapping("/{number}/reject")
    AdminView reject(@PathVariable String number, @Valid @RequestBody RejectInput body) {
        return returns.reject(number, body);
    }

    @PostMapping("/{number}/receive")
    AdminView receive(@PathVariable String number, @Valid @RequestBody ReceiveInput body) {
        return returns.receive(number, body);
    }

    @PostMapping("/{number}/refund")
    AdminView refund(@PathVariable String number, @Valid @RequestBody RefundInput body) {
        return returns.refund(number, body);
    }
}
