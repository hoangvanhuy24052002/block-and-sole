package com.blockandsole.content;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.content.ContentAdminApi.FaqInput;
import com.blockandsole.content.ContentAdminApi.FaqView;
import com.blockandsole.content.ContentAdminApi.FooterLinkInput;
import com.blockandsole.content.ContentAdminApi.FooterLinkView;
import com.blockandsole.content.ContentAdminApi.MediaView;
import com.blockandsole.content.ContentAdminApi.Order;
import com.blockandsole.content.ContentAdminApi.PageInput;
import com.blockandsole.content.ContentAdminApi.PageView;
import com.blockandsole.content.ContentAdminApi.SectionInput;
import com.blockandsole.content.ContentAdminApi.SectionView;
import com.blockandsole.content.ContentAdminApi.Version;
import com.blockandsole.content.MediaAssetService.NewAsset;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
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

/**
 * Homepage sections, campaign photos, FAQ and footer links for staff with {@code content.manage}. Policy
 * pages belong to the Settings screen and need {@code settings.manage}.
 */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Admin: content")
class ContentAdminController {

    private final ContentAdminService sections;
    private final SiteContentService site;

    ContentAdminController(ContentAdminService sections, SiteContentService site) {
        this.sections = sections;
        this.site = site;
    }

    @GetMapping("/content/sections")
    @PreAuthorize("hasAuthority('content.manage')")
    ResponseEntity<List<SectionView>> sections() {
        return noStore(sections.sections());
    }

    @PostMapping("/content/sections")
    @PreAuthorize("hasAuthority('content.manage')")
    ResponseEntity<SectionView> createSection(@Valid @RequestBody SectionInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(sections.create(body, CurrentUser.id()));
    }

    @PutMapping("/content/sections/{id}")
    @PreAuthorize("hasAuthority('content.manage')")
    SectionView updateSection(@PathVariable long id, @Valid @RequestBody SectionInput body) {
        return sections.update(id, body, CurrentUser.id());
    }

    @DeleteMapping("/content/sections/{id}")
    @PreAuthorize("hasAuthority('content.manage')")
    ResponseEntity<Void> deleteSection(@PathVariable long id, @Valid @RequestBody Version body) {
        sections.delete(id, body.version(), CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/content/sections/order")
    @PreAuthorize("hasAuthority('content.manage')")
    List<SectionView> orderSections(@Valid @RequestBody Order body) {
        return sections.order(body.ids(), CurrentUser.id());
    }

    @GetMapping("/content/media")
    @PreAuthorize("hasAuthority('content.manage')")
    ResponseEntity<List<MediaView>> media() {
        return noStore(sections.mediaLibrary());
    }

    @PostMapping(path = "/content/media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('content.manage')")
    ResponseEntity<MediaView> upload(@RequestPart("file") MultipartFile file, @RequestParam(required = false) String alt,
                                     @RequestParam(required = false) String source,
                                     @RequestParam(required = false) String licence,
                                     @RequestParam(required = false) String credit,
                                     @RequestParam(required = false) String creditUrl) throws IOException {
        if (file.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose an image to upload.");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(sections.upload(file.getBytes(),
                new NewAsset(alt, source, licence, credit, creditUrl), CurrentUser.id()));
    }

    @GetMapping("/content/faq")
    @PreAuthorize("hasAuthority('content.manage')")
    ResponseEntity<List<FaqView>> faq() {
        return noStore(site.faqEntries());
    }

    @PostMapping("/content/faq")
    @PreAuthorize("hasAuthority('content.manage')")
    ResponseEntity<FaqView> createFaq(@Valid @RequestBody FaqInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(site.createFaq(body, CurrentUser.id()));
    }

    @PutMapping("/content/faq/{id}")
    @PreAuthorize("hasAuthority('content.manage')")
    FaqView updateFaq(@PathVariable long id, @Valid @RequestBody FaqInput body) {
        return site.updateFaq(id, body, CurrentUser.id());
    }

    @DeleteMapping("/content/faq/{id}")
    @PreAuthorize("hasAuthority('content.manage')")
    ResponseEntity<Void> deleteFaq(@PathVariable long id, @Valid @RequestBody Version body) {
        site.deleteFaq(id, body.version(), CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/content/faq/order")
    @PreAuthorize("hasAuthority('content.manage')")
    List<FaqView> orderFaq(@Valid @RequestBody Order body) {
        return site.orderFaq(body.ids(), CurrentUser.id());
    }

    @GetMapping("/content/footer-links")
    @PreAuthorize("hasAuthority('content.manage')")
    ResponseEntity<List<FooterLinkView>> links() {
        return noStore(site.footerLinks());
    }

    @PostMapping("/content/footer-links")
    @PreAuthorize("hasAuthority('content.manage')")
    ResponseEntity<FooterLinkView> createLink(@Valid @RequestBody FooterLinkInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(site.createLink(body, CurrentUser.id()));
    }

    @PutMapping("/content/footer-links/{id}")
    @PreAuthorize("hasAuthority('content.manage')")
    FooterLinkView updateLink(@PathVariable long id, @Valid @RequestBody FooterLinkInput body) {
        return site.updateLink(id, body, CurrentUser.id());
    }

    @DeleteMapping("/content/footer-links/{id}")
    @PreAuthorize("hasAuthority('content.manage')")
    ResponseEntity<Void> deleteLink(@PathVariable long id, @Valid @RequestBody Version body) {
        site.deleteLink(id, body.version(), CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/content/footer-links/order")
    @PreAuthorize("hasAuthority('content.manage')")
    List<FooterLinkView> orderLinks(@Valid @RequestBody Order body) {
        return site.orderLinks(body.ids(), CurrentUser.id());
    }

    @GetMapping("/pages")
    @PreAuthorize("hasAuthority('settings.manage')")
    ResponseEntity<List<PageView>> pages() {
        return noStore(site.pages());
    }

    @PutMapping("/pages/{slug}")
    @PreAuthorize("hasAuthority('settings.manage')")
    PageView updatePage(@PathVariable String slug, @Valid @RequestBody PageInput body) {
        return site.updatePage(slug, body, CurrentUser.id());
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
