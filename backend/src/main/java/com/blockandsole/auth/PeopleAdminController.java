package com.blockandsole.auth;

import com.blockandsole.admin.AuditApi.AuditPage;
import com.blockandsole.auth.PeopleAdminApi.CustomerRow;
import com.blockandsole.auth.PeopleAdminApi.CustomerView;
import com.blockandsole.auth.PeopleAdminApi.InviteInput;
import com.blockandsole.auth.PeopleAdminApi.NoteInput;
import com.blockandsole.auth.PeopleAdminApi.Page;
import com.blockandsole.auth.PeopleAdminApi.ReasonInput;
import com.blockandsole.auth.PeopleAdminApi.RoleView;
import com.blockandsole.auth.PeopleAdminApi.StaffInput;
import com.blockandsole.auth.PeopleAdminApi.StaffRow;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Customers ({@code customer.manage}) and staff ({@code staff.manage}) for the admin area. */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Admin: customers and staff")
class PeopleAdminController {

    private final CustomerAdminService customers;
    private final StaffAdminService staff;

    PeopleAdminController(CustomerAdminService customers, StaffAdminService staff) {
        this.customers = customers;
        this.staff = staff;
    }

    // --- customers ------------------------------------------------------------------------------

    @GetMapping("/customers")
    @PreAuthorize("hasAuthority('customer.manage')")
    ResponseEntity<Page<CustomerRow>> customers(@RequestParam(required = false) String q,
                                                @RequestParam(required = false) String status,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam(defaultValue = "25") int pageSize) {
        return noStore(customers.list(q, status, page, pageSize));
    }

    @GetMapping("/customers/{id}")
    @PreAuthorize("hasAuthority('customer.manage')")
    ResponseEntity<CustomerView> customer(@PathVariable long id) {
        return noStore(customers.get(id));
    }

    @PostMapping("/customers/{id}/suspend")
    @PreAuthorize("hasAuthority('customer.manage')")
    CustomerView suspend(@PathVariable long id, @Valid @RequestBody ReasonInput body) {
        return customers.suspend(id, body.reason());
    }

    @PostMapping("/customers/{id}/reinstate")
    @PreAuthorize("hasAuthority('customer.manage')")
    CustomerView reinstate(@PathVariable long id) {
        return customers.reinstate(id);
    }

    @PostMapping("/customers/{id}/notes")
    @PreAuthorize("hasAuthority('customer.manage')")
    ResponseEntity<CustomerView> customerNote(@PathVariable long id, @Valid @RequestBody NoteInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(customers.note(id, body.body()));
    }

    // --- staff ----------------------------------------------------------------------------------

    @GetMapping("/staff")
    @PreAuthorize("hasAuthority('staff.manage')")
    ResponseEntity<Page<StaffRow>> staff(@RequestParam(required = false) String q,
                                         @RequestParam(required = false) String status,
                                         @RequestParam(defaultValue = "1") int page,
                                         @RequestParam(defaultValue = "25") int pageSize) {
        return noStore(staff.list(q, status, page, pageSize));
    }

    @GetMapping("/staff/roles")
    @PreAuthorize("hasAuthority('staff.manage')")
    ResponseEntity<List<RoleView>> roles() {
        return noStore(staff.roles());
    }

    @GetMapping("/staff/{id}")
    @PreAuthorize("hasAuthority('staff.manage')")
    ResponseEntity<StaffRow> member(@PathVariable long id) {
        return noStore(staff.get(id));
    }

    @PostMapping("/staff/invitations")
    @PreAuthorize("hasAuthority('staff.manage')")
    ResponseEntity<StaffRow> invite(@Valid @RequestBody InviteInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(staff.invite(body));
    }

    @PostMapping("/staff/{id}/invitation")
    @PreAuthorize("hasAuthority('staff.manage')")
    StaffRow resend(@PathVariable long id) {
        return staff.resendInvitation(id);
    }

    @PutMapping("/staff/{id}")
    @PreAuthorize("hasAuthority('staff.manage')")
    StaffRow update(@PathVariable long id, @Valid @RequestBody StaffInput body) {
        return staff.update(id, body);
    }

    @PostMapping("/staff/{id}/disable")
    @PreAuthorize("hasAuthority('staff.manage')")
    StaffRow disable(@PathVariable long id, @Valid @RequestBody ReasonInput body) {
        return staff.disable(id, body.reason());
    }

    @PostMapping("/staff/{id}/enable")
    @PreAuthorize("hasAuthority('staff.manage')")
    StaffRow enable(@PathVariable long id) {
        return staff.enable(id);
    }

    @PostMapping("/staff/{id}/two-step/reset")
    @PreAuthorize("hasAuthority('staff.manage')")
    StaffRow resetTwoStep(@PathVariable long id, @Valid @RequestBody ReasonInput body) {
        return staff.resetTwoStep(id, body.reason());
    }

    @GetMapping("/staff/{id}/activity")
    @PreAuthorize("hasAuthority('staff.manage')")
    ResponseEntity<AuditPage> activity(@PathVariable long id, @RequestParam(defaultValue = "1") int page) {
        return noStore(staff.activity(id, page));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
