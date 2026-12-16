package com.blockandsole.supplier;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.inventory.InventoryAdminApi.Page;
import com.blockandsole.inventory.InventoryAdminApi.PurchaseOrderInput;
import com.blockandsole.inventory.InventoryAdminApi.PurchaseOrderRow;
import com.blockandsole.inventory.InventoryAdminApi.PurchaseOrderView;
import com.blockandsole.inventory.InventoryAdminApi.ReceiveInput;
import com.blockandsole.inventory.InventoryAdminApi.SupplierInput;
import com.blockandsole.inventory.InventoryAdminApi.SupplierView;
import com.blockandsole.inventory.InventoryAdminApi.Version;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Suppliers and purchase orders for staff with {@code supplier.manage}. Receiving goods also needs
 * {@code stock.manage}; unit costs are shown and saved only with {@code cost.view}.
 */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAuthority('supplier.manage')")
@Tag(name = "Admin: suppliers and purchase orders")
class SupplierAdminController {

    private final SupplierService suppliers;
    private final PurchaseOrderService orders;
    private final PurchaseOrderPdf pdf;

    SupplierAdminController(SupplierService suppliers, PurchaseOrderService orders, PurchaseOrderPdf pdf) {
        this.suppliers = suppliers;
        this.orders = orders;
        this.pdf = pdf;
    }

    @GetMapping("/suppliers")
    ResponseEntity<List<SupplierView>> suppliers() {
        return noStore(suppliers.list());
    }

    @PostMapping("/suppliers")
    ResponseEntity<SupplierView> createSupplier(@Valid @RequestBody SupplierInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(suppliers.create(body, CurrentUser.id()));
    }

    @PutMapping("/suppliers/{id}")
    SupplierView updateSupplier(@PathVariable long id, @Valid @RequestBody SupplierInput body) {
        return suppliers.update(id, body, CurrentUser.id());
    }

    @DeleteMapping("/suppliers/{id}")
    ResponseEntity<Void> deleteSupplier(@PathVariable long id, @Valid @RequestBody Version body) {
        suppliers.delete(id, body.version(), CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/purchase-orders")
    ResponseEntity<Page<PurchaseOrderRow>> orders(@RequestParam(required = false) String status,
                                                  @RequestParam(required = false) Long supplierId,
                                                  @RequestParam(defaultValue = "1") int page,
                                                  @RequestParam(defaultValue = "25") int pageSize) {
        return noStore(orders.list(status, supplierId, page, pageSize, cost()));
    }

    @GetMapping("/purchase-orders/{id}")
    ResponseEntity<PurchaseOrderView> order(@PathVariable long id) {
        return noStore(orders.get(id, cost()));
    }

    @PostMapping("/purchase-orders")
    ResponseEntity<PurchaseOrderView> create(@Valid @RequestBody PurchaseOrderInput body) {
        long id = orders.create(body, cost(), CurrentUser.id());
        return ResponseEntity.status(HttpStatus.CREATED).body(orders.get(id, cost()));
    }

    @PutMapping("/purchase-orders/{id}")
    PurchaseOrderView update(@PathVariable long id, @Valid @RequestBody PurchaseOrderInput body) {
        return orders.get(orders.update(id, body, cost(), CurrentUser.id()), cost());
    }

    @PostMapping("/purchase-orders/{id}/send")
    PurchaseOrderView send(@PathVariable long id, @Valid @RequestBody Version body) {
        return orders.get(orders.send(id, body.version(), CurrentUser.id()), cost());
    }

    @PostMapping("/purchase-orders/{id}/receive")
    @PreAuthorize("hasAuthority('supplier.manage') and hasAuthority('stock.manage')")
    PurchaseOrderView receive(@PathVariable long id, @Valid @RequestBody ReceiveInput body) {
        return orders.get(orders.receive(id, body, CurrentUser.id()), cost());
    }

    @PostMapping("/purchase-orders/{id}/cancel")
    PurchaseOrderView cancel(@PathVariable long id, @Valid @RequestBody Version body) {
        return orders.get(orders.cancel(id, body.version(), CurrentUser.id()), cost());
    }

    @GetMapping(path = "/purchase-orders/{id}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> pdf(@PathVariable long id) {
        PurchaseOrderView po = orders.get(id, cost());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition.attachment().filename(po.number() + ".pdf").build());
        headers.setCacheControl(CacheControl.noStore());
        return new ResponseEntity<>(pdf.render(po), headers, HttpStatus.OK);
    }

    private static boolean cost() {
        return CurrentUser.has("cost.view");
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
