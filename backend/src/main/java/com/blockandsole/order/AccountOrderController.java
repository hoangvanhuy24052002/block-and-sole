package com.blockandsole.order;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.order.OrderApi.OrderPage;
import com.blockandsole.order.OrderApi.OrderView;
import com.blockandsole.shared.error.ApiException;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in customer's own orders. Another account's order number answers 404, never 403. */
@RestController
@RequestMapping("/api/v1/account/orders")
@PreAuthorize("hasAuthority('account.manage')")
@Tag(name = "Orders")
class AccountOrderController {

    static final int MAX_PAGE_SIZE = 50;

    private final OrderService orders;
    private final InvoiceService invoices;

    AccountOrderController(OrderService orders, InvoiceService invoices) {
        this.orders = orders;
        this.invoices = invoices;
    }

    @GetMapping
    ResponseEntity<OrderPage> list(@RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int pageSize) {
        int p = Math.max(1, page);
        int size = Math.min(MAX_PAGE_SIZE, Math.max(1, pageSize));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(orders.customerOrders(CurrentUser.id(), p, size));
    }

    @GetMapping("/{orderNumber}")
    ResponseEntity<OrderView> get(@PathVariable String orderNumber) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(orders.view(own(orderNumber)));
    }

    @PostMapping("/{orderNumber}/cancel")
    ResponseEntity<OrderView> cancel(@PathVariable String orderNumber) {
        long id = own(orderNumber);
        orders.cancel(id, CurrentUser.id());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(orders.view(id));
    }

    @GetMapping(path = "/{orderNumber}/invoice", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> invoice(@PathVariable String orderNumber) {
        return pdf(orderNumber, invoices.invoice(own(orderNumber)));
    }

    private long own(String orderNumber) {
        return orders.userOrderId(orderNumber, CurrentUser.id()).orElseThrow(() -> ApiException.notFound("Order"));
    }

    static ResponseEntity<byte[]> pdf(String orderNumber, byte[] body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("invoice-" + orderNumber + ".pdf").build().toString())
                .body(body);
    }
}
