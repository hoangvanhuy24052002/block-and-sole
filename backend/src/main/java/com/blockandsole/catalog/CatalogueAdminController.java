package com.blockandsole.catalog;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.catalog.CatalogueAdminApi.AdminBrand;
import com.blockandsole.catalog.CatalogueAdminApi.AdminCategory;
import com.blockandsole.catalog.CatalogueAdminApi.BrandInput;
import com.blockandsole.catalog.CatalogueAdminApi.BrandPage;
import com.blockandsole.catalog.CatalogueAdminApi.CategoryInput;
import com.blockandsole.catalog.CatalogueAdminApi.MoveInput;
import com.blockandsole.catalog.CatalogueAdminApi.VersionInput;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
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

/** Brands and categories for staff with {@code product.manage}. */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAuthority('product.manage')")
@Tag(name = "Admin: brands and categories")
class CatalogueAdminController {

    private final BrandAdminService brands;
    private final CategoryAdminService categories;

    CatalogueAdminController(BrandAdminService brands, CategoryAdminService categories) {
        this.brands = brands;
        this.categories = categories;
    }

    @GetMapping("/brands")
    ResponseEntity<BrandPage> brands(@RequestParam(required = false) String q,
                                     @RequestParam(defaultValue = "1") int page,
                                     @RequestParam(defaultValue = "25") int pageSize) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(brands.list(q, page, pageSize));
    }

    @GetMapping("/brands/{id}")
    ResponseEntity<AdminBrand> brand(@PathVariable long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(brands.get(id));
    }

    @PostMapping("/brands")
    ResponseEntity<AdminBrand> createBrand(@Valid @RequestBody BrandInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(brands.create(body, CurrentUser.id()));
    }

    @PutMapping("/brands/{id}")
    AdminBrand updateBrand(@PathVariable long id, @Valid @RequestBody BrandInput body) {
        return brands.update(id, body, CurrentUser.id());
    }

    /** The version goes in the body: a delete is refused if someone changed the brand since it was loaded. */
    @DeleteMapping("/brands/{id}")
    ResponseEntity<Void> deleteBrand(@PathVariable long id, @Valid @RequestBody VersionInput body) {
        brands.delete(id, body.version(), CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    /** Adds or replaces the logo. {@code permission} records who allowed us to show it (required). */
    @PostMapping(path = "/brands/{id}/logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    AdminBrand uploadLogo(@PathVariable long id, @RequestPart("file") MultipartFile file,
                          @RequestParam String permission) throws IOException {
        if (file.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose an image to upload.");
        }
        return brands.uploadLogo(id, file.getBytes(), permission, CurrentUser.id());
    }

    @DeleteMapping("/brands/{id}/logo")
    AdminBrand removeLogo(@PathVariable long id) {
        return brands.removeLogo(id, CurrentUser.id());
    }

    @GetMapping("/categories")
    ResponseEntity<List<AdminCategory>> categories() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(categories.tree());
    }

    @PostMapping("/categories")
    ResponseEntity<AdminCategory> createCategory(@Valid @RequestBody CategoryInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(categories.create(body, CurrentUser.id()));
    }

    @PutMapping("/categories/{id}")
    AdminCategory updateCategory(@PathVariable long id, @Valid @RequestBody CategoryInput body) {
        return categories.update(id, body, CurrentUser.id());
    }

    /** Moves the category one place up or down among its siblings; returns the whole tree. */
    @PostMapping("/categories/{id}/move")
    List<AdminCategory> moveCategory(@PathVariable long id, @Valid @RequestBody MoveInput body) {
        return categories.move(id, body.direction(), CurrentUser.id());
    }

    @DeleteMapping("/categories/{id}")
    ResponseEntity<Void> deleteCategory(@PathVariable long id, @Valid @RequestBody VersionInput body) {
        categories.delete(id, body.version(), CurrentUser.id());
        return ResponseEntity.noContent().build();
    }
}
