package com.blockandsole.catalog;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.catalog.CatalogueAdminApi.VersionInput;
import com.blockandsole.catalog.ProductAdminApi.AdminProduct;
import com.blockandsole.catalog.ProductAdminApi.BulkPriceInput;
import com.blockandsole.catalog.ProductAdminApi.BulkPriceResult;
import com.blockandsole.catalog.ProductAdminApi.ColourwayInput;
import com.blockandsole.catalog.ProductAdminApi.ImageInput;
import com.blockandsole.catalog.ProductAdminApi.ImageIssuePage;
import com.blockandsole.catalog.ProductAdminApi.ImageOrderInput;
import com.blockandsole.catalog.ProductAdminApi.ImageTransferInput;
import com.blockandsole.catalog.ProductAdminApi.ImportResult;
import com.blockandsole.catalog.ProductAdminApi.Location;
import com.blockandsole.catalog.ProductAdminApi.ProductInput;
import com.blockandsole.catalog.ProductAdminApi.ProductPage;
import com.blockandsole.catalog.ProductAdminApi.SizeRunInput;
import com.blockandsole.catalog.ProductAdminApi.SizeSystem;
import com.blockandsole.catalog.ProductAdminApi.StatusInput;
import com.blockandsole.catalog.ProductAdminApi.StockInput;
import com.blockandsole.catalog.ProductAdminApi.VariantInput;
import com.blockandsole.catalog.ProductAdminService.Access;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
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

/**
 * Admin products for staff with {@code product.manage}: the add-a-shoe flow, image manager, bulk prices and CSV.
 * Price changes on saved colours also need {@code pricing.manage}, stock needs {@code stock.manage}, and cost
 * prices are shown only with {@code cost.view}. Changes answer with the whole updated product.
 */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAuthority('product.manage')")
@Tag(name = "Admin: products")
class ProductAdminController {

    private final ProductAdminService products;
    private final ColourwayAdminService colours;
    private final ProductImageAdminService images;
    private final BulkPriceService prices;
    private final ProductCsvService csv;
    private final ProductAdminSupport support;
    private final JdbcClient jdbc;

    ProductAdminController(ProductAdminService products, ColourwayAdminService colours, ProductImageAdminService images,
                           BulkPriceService prices, ProductCsvService csv, ProductAdminSupport support, JdbcClient jdbc) {
        this.products = products;
        this.colours = colours;
        this.images = images;
        this.prices = prices;
        this.csv = csv;
        this.support = support;
        this.jdbc = jdbc;
    }

    // --- products -------------------------------------------------------------------------------

    @GetMapping("/products")
    ResponseEntity<ProductPage> list(@RequestParam(required = false) String q,
                                     @RequestParam(required = false) String status,
                                     @RequestParam(required = false) Long brandId,
                                     @RequestParam(defaultValue = "1") int page,
                                     @RequestParam(defaultValue = "25") int pageSize) {
        return noStore(products.list(q, status, brandId, page, pageSize));
    }

    @GetMapping("/products/{id}")
    ResponseEntity<AdminProduct> get(@PathVariable long id) {
        return noStore(products.get(id, access()));
    }

    @PostMapping("/products")
    ResponseEntity<AdminProduct> create(@Valid @RequestBody ProductInput body) {
        long id = products.create(body, CurrentUser.id());
        return ResponseEntity.status(HttpStatus.CREATED).body(products.get(id, access()));
    }

    @PutMapping("/products/{id}")
    AdminProduct update(@PathVariable long id, @Valid @RequestBody ProductInput body) {
        return products.get(products.update(id, body, CurrentUser.id()), access());
    }

    /** Publish (checked against the publish rules), unpublish, discontinue or archive. */
    @PostMapping("/products/{id}/status")
    AdminProduct status(@PathVariable long id, @Valid @RequestBody StatusInput body) {
        return products.get(products.changeStatus(id, body.status(), body.version(), CurrentUser.id()), access());
    }

    @PostMapping("/products/{id}/duplicate")
    ResponseEntity<AdminProduct> duplicate(@PathVariable long id) {
        long copy = products.duplicate(id, CurrentUser.id());
        return ResponseEntity.status(HttpStatus.CREATED).body(products.get(copy, access()));
    }

    @DeleteMapping("/products/{id}")
    ResponseEntity<Void> delete(@PathVariable long id, @Valid @RequestBody VersionInput body) {
        products.delete(id, body.version(), CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    // --- colours, sizes and stock ---------------------------------------------------------------

    @PostMapping("/products/{id}/colourways")
    ResponseEntity<AdminProduct> addColour(@PathVariable long id, @Valid @RequestBody ColourwayInput body) {
        long product = colours.create(id, body, access(), CurrentUser.id());
        return ResponseEntity.status(HttpStatus.CREATED).body(products.get(product, access()));
    }

    @PutMapping("/colourways/{id}")
    AdminProduct updateColour(@PathVariable long id, @Valid @RequestBody ColourwayInput body) {
        return products.get(colours.update(id, body, access(), CurrentUser.id()), access());
    }

    @DeleteMapping("/colourways/{id}")
    AdminProduct deleteColour(@PathVariable long id, @Valid @RequestBody VersionInput body) {
        return products.get(colours.delete(id, body.version(), CurrentUser.id()), access());
    }

    /** The size-run generator: adds every size in a range with a generated SKU. */
    @PostMapping("/colourways/{id}/sizes")
    AdminProduct generateSizes(@PathVariable long id, @Valid @RequestBody SizeRunInput body) {
        return products.get(colours.generateSizes(id, body, CurrentUser.id()), access());
    }

    @PutMapping("/variants/{id}")
    AdminProduct updateVariant(@PathVariable long id, @Valid @RequestBody VariantInput body) {
        return products.get(colours.updateVariant(id, body, CurrentUser.id()), access());
    }

    @DeleteMapping("/variants/{id}")
    AdminProduct deleteVariant(@PathVariable long id, @Valid @RequestBody VersionInput body) {
        return products.get(colours.deleteVariant(id, body.version(), CurrentUser.id()), access());
    }

    @PutMapping("/colourways/{id}/stock")
    @PreAuthorize("hasAuthority('product.manage') and hasAuthority('stock.manage')")
    AdminProduct setStock(@PathVariable long id, @Valid @RequestBody StockInput body) {
        return products.get(colours.setStock(id, body, CurrentUser.id()), access());
    }

    @GetMapping("/size-systems")
    List<SizeSystem> sizeSystems() {
        return support.sizeSystems();
    }

    @GetMapping("/locations")
    List<Location> locations() {
        return jdbc.sql("SELECT id, code, name, type, ships_online FROM location WHERE active ORDER BY ships_online DESC, name")
                .query((rs, n) -> new Location(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5)))
                .list();
    }

    // --- images ---------------------------------------------------------------------------------

    @PostMapping(path = "/colourways/{id}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<AdminProduct> upload(@PathVariable long id, @RequestPart("file") MultipartFile file,
                                        @RequestParam(required = false) String imageType) throws IOException {
        if (imageType != null && !imageType.matches(ProductAdminApi.IMAGE_TYPES)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Unknown image type.");
        }
        long product = images.upload(id, bytes(file), imageType, CurrentUser.id());
        return ResponseEntity.status(HttpStatus.CREATED).body(products.get(product, access()));
    }

    @PutMapping("/images/{id}")
    AdminProduct updateImage(@PathVariable long id, @Valid @RequestBody ImageInput body) {
        return products.get(images.update(id, body, CurrentUser.id()), access());
    }

    @PostMapping("/images/{id}/primary")
    AdminProduct makePrimary(@PathVariable long id) {
        return products.get(images.makePrimary(id, CurrentUser.id()), access());
    }

    @PutMapping("/colourways/{id}/images/order")
    AdminProduct reorder(@PathVariable long id, @Valid @RequestBody ImageOrderInput body) {
        return products.get(images.reorder(id, body.imageIds(), CurrentUser.id()), access());
    }

    @PostMapping(path = "/images/{id}/replace", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    AdminProduct replace(@PathVariable long id, @RequestPart("file") MultipartFile file) throws IOException {
        return products.get(images.replace(id, bytes(file), CurrentUser.id()), access());
    }

    @DeleteMapping("/images/{id}")
    AdminProduct deleteImage(@PathVariable long id, @Valid @RequestBody VersionInput body) {
        return products.get(images.delete(id, body.version(), CurrentUser.id()), access());
    }

    @PostMapping("/images/{id}/transfer")
    AdminProduct transfer(@PathVariable long id, @Valid @RequestBody ImageTransferInput body) {
        return products.get(images.transfer(id, body.colourwayId(), body.mode(), CurrentUser.id()), access());
    }

    /** Colours with a missing primary image, missing alt text or failed images. */
    @GetMapping("/image-issues")
    ResponseEntity<ImageIssuePage> imageIssues(@RequestParam(defaultValue = "1") int page,
                                               @RequestParam(defaultValue = "25") int pageSize) {
        return noStore(images.issues(page, pageSize));
    }

    // --- bulk prices and CSV --------------------------------------------------------------------

    @PostMapping("/products/bulk-price")
    @PreAuthorize("hasAuthority('product.manage') and hasAuthority('pricing.manage')")
    BulkPriceResult bulkPrice(@Valid @RequestBody BulkPriceInput body) {
        return prices.run(body, CurrentUser.id());
    }

    @GetMapping(path = "/products/export.csv", produces = "text/csv")
    ResponseEntity<byte[]> export() {
        String name = "products-" + LocalDate.now(ZoneId.of("America/Toronto")) + ".csv";
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .body(csv.export(access().costView()).getBytes(StandardCharsets.UTF_8));
    }

    /** {@code apply=false} (default) previews; {@code apply=true} saves when the file has no errors. */
    @PostMapping(path = "/products/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ImportResult importCsv(@RequestPart("file") MultipartFile file,
                           @RequestParam(defaultValue = "false") boolean apply) throws IOException {
        if (file.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose a CSV file to import.");
        }
        if (file.getSize() > ProductCsvService.MAX_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "The file is larger than 2 MB. Split it into smaller files.");
        }
        return csv.importCsv(file.getBytes(), apply, access(), CurrentUser.id());
    }

    // ---------------------------------------------------------------------------------------------

    private static byte[] bytes(MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose an image to upload.");
        }
        return file.getBytes();
    }

    /** What this admin may see and change beyond {@code product.manage}, from the session's permissions. */
    static Access access() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        Set<String> granted = auth == null ? Set.of()
                : auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        return new Access(granted.contains("cost.view"), granted.contains("pricing.manage"));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
