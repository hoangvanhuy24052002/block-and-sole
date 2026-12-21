package com.blockandsole.seo;

import com.blockandsole.shared.i18n.Lang;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

/**
 * Page tags for crawlers (D115). nginx puts {@code /head} into every page it serves (a server-side include in
 * {@code index.html}); {@code /sitemap.xml} and {@code /robots.txt} are served at the site root.
 */
@RestController
@RequestMapping("/api/v1/seo")
class SeoController {

    static final MediaType HTML = new MediaType("text", "html", java.nio.charset.StandardCharsets.UTF_8);
    private static final MediaType XML = new MediaType("application", "xml", java.nio.charset.StandardCharsets.UTF_8);
    private static final MediaType TEXT = new MediaType("text", "plain", java.nio.charset.StandardCharsets.UTF_8);
    private static final String BRAND = "Block & Sole";

    private final SeoService seo;
    private final ObjectMapper json;

    SeoController(SeoService seo, ObjectMapper json) {
        this.seo = seo;
        this.json = json;
    }

    /** The head tags for one address, as HTML. */
    @GetMapping("/head")
    ResponseEntity<String> head(@RequestParam(defaultValue = "/") String path) throws JsonProcessingException {
        return ResponseEntity.ok().contentType(HTML).cacheControl(CacheControl.noStore()).body(render(seo.head(path)));
    }

    /** Where an old product, brand or category address lives now; 404 when it is not an old address. */
    @GetMapping("/redirect")
    ResponseEntity<Map<String, String>> redirect(@RequestParam String path) {
        Lang l = SeoService.split(path).getKey();
        return seo.redirect(path)
                .map(to -> ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)))
                        .body(Map.of("path", l.path(to))))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/sitemap.xml")
    ResponseEntity<String> sitemap() {
        StringBuilder xml = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8"?>
                <urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:xhtml="http://www.w3.org/1999/xhtml">
                """);
        for (String path : seo.indexablePaths()) {
            for (Lang l : Lang.values()) {
                xml.append("  <url>\n    <loc>").append(escape(seo.url(l, path))).append("</loc>\n");
                for (Lang alt : Lang.values()) {
                    xml.append("    <xhtml:link rel=\"alternate\" hreflang=\"").append(alt.locale().toLanguageTag())
                            .append("\" href=\"").append(escape(seo.url(alt, path))).append("\"/>\n");
                }
                xml.append("  </url>\n");
            }
        }
        xml.append("</urlset>\n");
        return ResponseEntity.ok().contentType(XML).cacheControl(CacheControl.maxAge(Duration.ofHours(1)))
                .body(xml.toString());
    }

    @GetMapping("/robots.txt")
    ResponseEntity<String> robots() {
        StringBuilder txt = new StringBuilder("User-agent: *\n");
        for (String prefix : SeoPages.DISALLOW) {
            txt.append("Disallow: ").append(prefix).append('\n');
            txt.append("Disallow: /fr").append(prefix).append('\n');
        }
        txt.append("Disallow: /api/\n\nSitemap: ").append(seo.url(Lang.EN, "/sitemap.xml")).append('\n');
        return ResponseEntity.ok().contentType(TEXT).cacheControl(CacheControl.maxAge(Duration.ofHours(1)))
                .body(txt.toString());
    }

    String render(SeoService.Head h) throws JsonProcessingException {
        Lang l = h.lang();
        String title = h.title() == null ? BRAND : h.title() + " | " + BRAND;
        StringBuilder out = new StringBuilder();
        // data-seo: the page removes these once the visitor moves to another page (they describe this address only).
        out.append("<title>").append(escape(title)).append("</title>\n");
        meta(out, "name", "description", h.description());
        if (!h.indexable()) {
            meta(out, "name", "robots", "noindex");
        }
        if (h.redirectPath() != null) {
            String to = seo.url(l, h.redirectPath());
            out.append("<link rel=\"canonical\" href=\"").append(escape(to)).append("\" data-seo>\n");
            out.append("<meta http-equiv=\"refresh\" content=\"0; url=").append(escape(to)).append("\" data-seo>\n");
            return out.toString();
        }
        if (h.indexable()) {
            String url = seo.url(l, h.path());
            out.append("<link rel=\"canonical\" href=\"").append(escape(url)).append("\" data-seo>\n");
            if (h.alternates()) {
                for (Lang alt : Lang.values()) {
                    out.append("<link rel=\"alternate\" hreflang=\"").append(alt.locale().toLanguageTag())
                            .append("\" href=\"").append(escape(seo.url(alt, h.path()))).append("\" data-seo>\n");
                }
                out.append("<link rel=\"alternate\" hreflang=\"x-default\" href=\"")
                        .append(escape(seo.url(Lang.EN, h.path()))).append("\" data-seo>\n");
            }
            meta(out, "property", "og:type", h.ogType());
            meta(out, "property", "og:site_name", BRAND);
            meta(out, "property", "og:title", h.title() == null ? BRAND : h.title());
            meta(out, "property", "og:description", h.description());
            meta(out, "property", "og:url", url);
            meta(out, "property", "og:locale", l.fr() ? "fr_CA" : "en_CA");
            if (h.image() != null) {
                meta(out, "property", "og:image", h.image());
            }
        }
        if (h.product() != null) {
            // A data block, not a script: the Content Security Policy does not apply, and "<" is escaped so the
            // text can never close the element.
            String data = json.writeValueAsString(h.product()).replace("<", "\\u003c");
            out.append("<script type=\"application/ld+json\" data-seo>").append(data).append("</script>\n");
        }
        return out.toString();
    }

    private static void meta(StringBuilder out, String attribute, String name, String content) {
        out.append("<meta ").append(attribute).append("=\"").append(name).append("\" content=\"")
                .append(escape(content)).append("\" data-seo>\n");
    }

    private static String escape(String text) {
        return HtmlUtils.htmlEscape(text == null ? "" : text, "UTF-8");
    }
}
