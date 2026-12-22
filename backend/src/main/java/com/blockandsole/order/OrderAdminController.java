package com.blockandsole.order;

import com.blockandsole.notification.OutboxTaskHandler;
import com.blockandsole.order.OrderAdminApi.CancelInput;
import com.blockandsole.order.OrderAdminApi.CollectInput;
import com.blockandsole.order.OrderAdminApi.NoteInput;
import com.blockandsole.order.OrderAdminApi.OrderRow;
import com.blockandsole.order.OrderAdminApi.OrderView;
import com.blockandsole.order.OrderAdminApi.Page;
import com.blockandsole.order.OrderAdminApi.Queue;
import com.blockandsole.order.OrderAdminApi.RefundInput;
import com.blockandsole.order.OrderAdminApi.ShipInput;
import com.blockandsole.order.OrderAdminApi.ShipmentStatusInput;
import com.blockandsole.payment.PaymentProvider;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
 * Orders for staff. Reading needs {@code order.view}, or {@code pickup.manage} for the pickup orders of the
 * assigned store; the service checks each step's own permission ({@code order.manage}, {@code refund.issue}).
 */
@RestController
@RequestMapping("/api/v1/admin/orders")
@Tag(name = "Admin: orders")
@PreAuthorize("hasAnyAuthority('order.view', 'pickup.manage')")
class OrderAdminController {

    private final OrderAdminService orders;
    private final PackingSlipPdf slips;
    private final InvoiceService invoices;

    OrderAdminController(OrderAdminService orders, PackingSlipPdf slips, InvoiceService invoices) {
        this.orders = orders;
        this.slips = slips;
        this.invoices = invoices;
    }

    @GetMapping
    ResponseEntity<Page<OrderRow>> list(@RequestParam(required = false) String q,
                                        @RequestParam(required = false) String status,
                                        @RequestParam(required = false) String payment,
                                        @RequestParam(required = false) String delivery,
                                        @RequestParam(required = false) Long storeId,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                        @RequestParam(defaultValue = "1") int page,
                                        @RequestParam(defaultValue = "25") int pageSize) {
        return noStore(orders.list(new OrderAdminService.Filters(q, status, payment, delivery, storeId, from, to, page, pageSize)));
    }

    @GetMapping("/queue")
    ResponseEntity<Queue> queue() {
        return noStore(orders.queue());
    }

    @GetMapping("/{number}")
    ResponseEntity<OrderView> get(@PathVariable String number) {
        return noStore(orders.get(number));
    }

    @PostMapping("/{number}/start")
    OrderView start(@PathVariable String number) {
        return orders.start(number);
    }

    @PostMapping("/{number}/pack")
    OrderView pack(@PathVariable String number) {
        return orders.pack(number);
    }

    @PostMapping("/{number}/shipments")
    ResponseEntity<OrderView> ship(@PathVariable String number, @Valid @RequestBody ShipInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(orders.ship(number, body));
    }

    @PostMapping("/{number}/shipments/{shipmentId}/status")
    OrderView shipmentStatus(@PathVariable String number, @PathVariable long shipmentId,
                             @Valid @RequestBody ShipmentStatusInput body) {
        return orders.shipmentStatus(number, shipmentId, body.status());
    }

    @PostMapping("/{number}/ready")
    OrderView ready(@PathVariable String number) {
        return orders.ready(number);
    }

    @PostMapping("/{number}/collect")
    OrderView collect(@PathVariable String number, @Valid @RequestBody CollectInput body) {
        return orders.collect(number);
    }

    @PostMapping("/{number}/cancel")
    OrderView cancel(@PathVariable String number, @Valid @RequestBody CancelInput body) {
        return orders.cancel(number, body);
    }

    @PostMapping("/{number}/cancel-items")
    OrderView cancelItems(@PathVariable String number, @Valid @RequestBody OrderAdminApi.CancelItemsInput body) {
        return orders.cancelItems(number, body);
    }

    @PostMapping("/{number}/refunds")
    ResponseEntity<OrderView> refund(@PathVariable String number, @Valid @RequestBody RefundInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(orders.refund(number, body));
    }

    @PostMapping("/{number}/refunds/{refundId}/retry")
    OrderView retryRefund(@PathVariable String number, @PathVariable long refundId) {
        return orders.retryRefund(number, refundId);
    }

    @PostMapping("/{number}/notes")
    ResponseEntity<OrderView> note(@PathVariable String number, @Valid @RequestBody NoteInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(orders.note(number, body));
    }

    @GetMapping(path = "/{number}/packing-slip", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> packingSlip(@PathVariable String number) {
        OrderView order = orders.get(number);
        return pdf(slips.render(order), "packing-slip-" + order.orderNumber() + ".pdf");
    }

    @GetMapping(path = "/{number}/invoice", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasAuthority('order.view')")
    ResponseEntity<byte[]> invoice(@PathVariable String number) {
        OrderAdminService.Head head = orders.head(number);
        return pdf(invoices.invoice(head.id()), "invoice-" + head.number() + ".pdf");
    }

    private static ResponseEntity<byte[]> pdf(byte[] body, String filename) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        headers.setCacheControl(CacheControl.noStore());
        return new ResponseEntity<>(body, headers, HttpStatus.OK);
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    /** Sends a staff refund to the provider, retried by the outbox until it succeeds. Never in a transaction. */
    @Configuration
    static class RefundHandler {

        @Bean
        OutboxTaskHandler staffRefundHandler(PaymentProvider provider, OrderAdminService orders) {
            return new OutboxTaskHandler() {
                public String kind() {
                    return "REFUND";
                }

                public void handle(String target, String reference) {
                    long id = Long.parseLong(target);
                    var refund = orders.pendingRefund(id).orElseThrow(() -> new IllegalStateException("Refund " + id + " is gone"));
                    if ("SUCCEEDED".equals(refund.status())) {
                        return;
                    }
                    provider.refund(refund.paymentRef(), refund.amount(), "bs-refund-" + id);
                    orders.refundCompleted(id);
                }
            };
        }
    }
}
