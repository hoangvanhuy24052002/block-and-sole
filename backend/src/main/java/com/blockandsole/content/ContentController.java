package com.blockandsole.content;

import com.blockandsole.content.SiteContent.Faq;
import com.blockandsole.content.SiteContent.Footer;
import com.blockandsole.content.SiteContent.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/content")
class ContentController {

    private final ContentService content;
    private final SiteContentService site;

    ContentController(ContentService content, SiteContentService site) {
        this.content = content;
        this.site = site;
    }

    @GetMapping("/home")
    HomeContent home() {
        return content.home();
    }

    @GetMapping("/faq")
    Faq faq() {
        return site.faq();
    }

    @GetMapping("/footer")
    Footer footer() {
        return site.footer();
    }

    /** A policy page: shipping, returns, privacy or terms. */
    @GetMapping("/pages/{slug:[a-z]{1,30}}")
    Page page(@PathVariable String slug) {
        return site.page(slug);
    }
}
