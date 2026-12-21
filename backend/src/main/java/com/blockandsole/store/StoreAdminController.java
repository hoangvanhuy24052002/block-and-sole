package com.blockandsole.store;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.store.StoreApi.AdminStore;
import com.blockandsole.store.StoreApi.AdminStoreRow;
import com.blockandsole.store.StoreApi.DetailsInput;
import com.blockandsole.store.StoreApi.HolidayInput;
import com.blockandsole.store.StoreApi.HoursInput;
import com.blockandsole.store.StoreApi.ImageAlt;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import org.springframework.http.CacheControl;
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
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Store details for the locator (D93). Needs {@code warehouse.manage}, like the locations they belong to. */
@RestController
@RequestMapping("/api/v1/admin/stores")
@PreAuthorize("hasAuthority('warehouse.manage')")
@Tag(name = "Stores (staff)")
class StoreAdminController {

    private final StoreAdminService stores;

    StoreAdminController(StoreAdminService stores) {
        this.stores = stores;
    }

    @GetMapping
    ResponseEntity<List<AdminStoreRow>> list() {
        return noStore(stores.list());
    }

    @GetMapping("/{id}")
    ResponseEntity<AdminStore> get(@PathVariable long id) {
        return noStore(stores.get(id));
    }

    @PutMapping("/{id}")
    ResponseEntity<AdminStore> details(@PathVariable long id, @Valid @RequestBody DetailsInput body) {
        return noStore(stores.updateDetails(id, body, CurrentUser.id()));
    }

    @PutMapping("/{id}/hours")
    ResponseEntity<AdminStore> hours(@PathVariable long id, @Valid @RequestBody HoursInput body) {
        return noStore(stores.updateHours(id, body, CurrentUser.id()));
    }

    @PostMapping("/{id}/holidays")
    ResponseEntity<AdminStore> addHoliday(@PathVariable long id, @Valid @RequestBody HolidayInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(stores.addHoliday(id, body, CurrentUser.id()));
    }

    @DeleteMapping("/{id}/holidays/{holidayId}")
    ResponseEntity<AdminStore> removeHoliday(@PathVariable long id, @PathVariable long holidayId) {
        return noStore(stores.removeHoliday(id, holidayId, CurrentUser.id()));
    }

    @PostMapping(path = "/{id}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<AdminStore> addImage(@PathVariable long id, @RequestPart("file") MultipartFile file,
                                        @RequestParam String alt) throws IOException {
        if (file.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose a photo to upload.");
        }
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(stores.addImage(id, file.getBytes(), alt, CurrentUser.id()));
    }

    @PutMapping("/{id}/images/{imageId}")
    ResponseEntity<AdminStore> updateImage(@PathVariable long id, @PathVariable long imageId, @Valid @RequestBody ImageAlt body) {
        return noStore(stores.updateImage(id, imageId, body.alt(), CurrentUser.id()));
    }

    @DeleteMapping("/{id}/images/{imageId}")
    ResponseEntity<AdminStore> removeImage(@PathVariable long id, @PathVariable long imageId) {
        return noStore(stores.removeImage(id, imageId, CurrentUser.id()));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
