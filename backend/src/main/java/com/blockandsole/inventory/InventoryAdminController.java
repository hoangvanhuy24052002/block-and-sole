package com.blockandsole.inventory;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.auth.StaffScope;
import com.blockandsole.inventory.InventoryAdminApi.AdjustInput;
import com.blockandsole.inventory.InventoryAdminApi.Alerts;
import com.blockandsole.inventory.InventoryAdminApi.Level;
import com.blockandsole.inventory.InventoryAdminApi.LocationInput;
import com.blockandsole.inventory.InventoryAdminApi.LocationView;
import com.blockandsole.inventory.InventoryAdminApi.MovementRow;
import com.blockandsole.inventory.InventoryAdminApi.Page;
import com.blockandsole.inventory.InventoryAdminApi.ReceiveInput;
import com.blockandsole.inventory.InventoryAdminApi.StockReport;
import com.blockandsole.inventory.InventoryAdminApi.StockRow;
import com.blockandsole.inventory.InventoryAdminApi.TransferInput;
import com.blockandsole.inventory.InventoryAdminApi.TransferRow;
import com.blockandsole.inventory.InventoryAdminApi.TransferView;
import com.blockandsole.inventory.InventoryAdminApi.Version;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stock, locations and transfers for staff. Reading stock needs {@code stock.view}; adjusting needs
 * {@code stock.manage}; locations need {@code warehouse.manage} to change; transfers need {@code transfer.manage}.
 */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Admin: inventory")
class InventoryAdminController {

    private final InventoryAdminService stock;
    private final LocationAdminService locations;
    private final TransferService transfers;
    private final StaffScope scope;

    InventoryAdminController(InventoryAdminService stock, LocationAdminService locations, TransferService transfers,
                             StaffScope scope) {
        this.stock = stock;
        this.locations = locations;
        this.transfers = transfers;
        this.scope = scope;
    }

    // --- stock ----------------------------------------------------------------------------------

    @GetMapping("/inventory")
    @PreAuthorize("hasAuthority('stock.view')")
    ResponseEntity<Page<StockRow>> list(@RequestParam(required = false) String q,
                                        @RequestParam(required = false) String status,
                                        @RequestParam(required = false) Long brandId,
                                        @RequestParam(defaultValue = "1") int page,
                                        @RequestParam(defaultValue = "25") int pageSize) {
        Page<StockRow> result = stock.list(q, status, brandId, null, page, pageSize);
        Optional<Long> only = scope.stockLimit();
        if (only.isEmpty()) {
            return noStore(result);
        }
        // Store staff (stock.view without stock.manage) see their own store's numbers only (spec section 5).
        long store = only.get();
        return noStore(new Page<>(result.items().stream().map(r -> {
            List<Level> mine = r.levels().stream().filter(l -> l.locationId() == store).toList();
            Level own = mine.isEmpty() ? new Level(store, 0, 0, 0) : mine.get(0);
            return new StockRow(r.variantId(), r.sku(), r.productId(), r.productName(), r.productStatus(), r.brandName(),
                    r.colourName(), r.styleCode(), r.sizeLabel(), r.active(), r.thumbnailUrl(), mine, own.onHand(),
                    own.reserved(), own.available(), r.status());
        }).toList(), result.page(), result.pageSize(), result.total()));
    }

    @GetMapping("/inventory/alerts")
    @PreAuthorize("hasAuthority('stock.view')")
    ResponseEntity<Alerts> alerts() {
        return noStore(stock.alerts());
    }

    @GetMapping("/inventory/report")
    @PreAuthorize("hasAuthority('stock.view')")
    ResponseEntity<StockReport> report() {
        StockReport report = stock.report(CurrentUser.has("cost.view"));
        Optional<Long> only = scope.stockLimit();
        if (only.isEmpty()) {
            return noStore(report);
        }
        return noStore(new StockReport(report.locations().stream().filter(l -> l.locationId() == only.get()).toList(),
                report.alerts(), report.inTransit(), report.onOrder(), report.stockValue(), report.costVisible()));
    }

    @PostMapping("/inventory/adjustments")
    @PreAuthorize("hasAuthority('stock.manage')")
    StockRow adjust(@Valid @RequestBody AdjustInput body) {
        return stock.adjust(body, CurrentUser.id());
    }

    @GetMapping("/inventory/movements")
    @PreAuthorize("hasAuthority('stock.view')")
    ResponseEntity<Page<MovementRow>> movements(@RequestParam(required = false) Long variantId,
                                                @RequestParam(required = false) Long locationId,
                                                @RequestParam(required = false) String reason,
                                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam(defaultValue = "25") int pageSize) {
        Optional<Long> only = scope.stockLimit();
        if (only.isPresent() && locationId != null && !locationId.equals(only.get())) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "You can look up stock for your own store only.");
        }
        return noStore(stock.movements(variantId, only.orElse(locationId), reason, from, to, page, pageSize));
    }

    @GetMapping(path = "/inventory/export.csv", produces = "text/csv")
    @PreAuthorize("hasAuthority('stock.view')")
    ResponseEntity<byte[]> export() {
        if (scope.stockLimit().isPresent()) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "The export covers every location. Ask an inventory manager.");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.setContentDisposition(ContentDisposition.attachment().filename("stock-" + LocalDate.now() + ".csv").build());
        headers.setCacheControl(CacheControl.noStore());
        return new ResponseEntity<>(stock.export().getBytes(StandardCharsets.UTF_8), headers, HttpStatus.OK);
    }

    // --- locations ------------------------------------------------------------------------------

    @GetMapping("/inventory/locations")
    @PreAuthorize("hasAuthority('stock.view') or hasAuthority('warehouse.manage')")
    ResponseEntity<List<LocationView>> locations() {
        Optional<Long> only = CurrentUser.has("warehouse.manage") ? Optional.empty() : scope.stockLimit();
        return noStore(only.map(id -> locations.list().stream().filter(l -> l.id() == id).toList())
                .orElseGet(locations::list));
    }

    @PostMapping("/inventory/locations")
    @PreAuthorize("hasAuthority('warehouse.manage')")
    ResponseEntity<LocationView> createLocation(@Valid @RequestBody LocationInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(locations.create(body, CurrentUser.id()));
    }

    @PutMapping("/inventory/locations/{id}")
    @PreAuthorize("hasAuthority('warehouse.manage')")
    LocationView updateLocation(@PathVariable long id, @Valid @RequestBody LocationInput body) {
        return locations.update(id, body, CurrentUser.id());
    }

    // --- transfers ------------------------------------------------------------------------------

    @GetMapping("/transfers")
    @PreAuthorize("hasAuthority('transfer.manage')")
    ResponseEntity<Page<TransferRow>> transfers(@RequestParam(required = false) String status,
                                                @RequestParam(required = false) Long locationId,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam(defaultValue = "25") int pageSize) {
        return noStore(transfers.list(status, locationId, page, pageSize));
    }

    @GetMapping("/transfers/{id}")
    @PreAuthorize("hasAuthority('transfer.manage')")
    ResponseEntity<TransferView> transfer(@PathVariable long id) {
        return noStore(transfers.get(id));
    }

    @PostMapping("/transfers")
    @PreAuthorize("hasAuthority('transfer.manage')")
    ResponseEntity<TransferView> createTransfer(@Valid @RequestBody TransferInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(transfers.get(transfers.create(body, CurrentUser.id())));
    }

    @PutMapping("/transfers/{id}")
    @PreAuthorize("hasAuthority('transfer.manage')")
    TransferView updateTransfer(@PathVariable long id, @Valid @RequestBody TransferInput body) {
        return transfers.get(transfers.update(id, body, CurrentUser.id()));
    }

    @PostMapping("/transfers/{id}/send")
    @PreAuthorize("hasAuthority('transfer.manage')")
    TransferView send(@PathVariable long id, @Valid @RequestBody Version body) {
        return transfers.get(transfers.send(id, body.version(), CurrentUser.id()));
    }

    @PostMapping("/transfers/{id}/receive")
    @PreAuthorize("hasAuthority('transfer.manage')")
    TransferView receive(@PathVariable long id, @Valid @RequestBody ReceiveInput body) {
        return transfers.get(transfers.receive(id, body, CurrentUser.id()));
    }

    @PostMapping("/transfers/{id}/cancel")
    @PreAuthorize("hasAuthority('transfer.manage')")
    TransferView cancel(@PathVariable long id, @Valid @RequestBody Version body) {
        return transfers.get(transfers.cancel(id, body.version(), CurrentUser.id()));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
