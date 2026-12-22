package com.blockandsole.devseed;

import com.blockandsole.catalog.CatalogueCache;
import com.blockandsole.content.MediaAssetService;
import com.blockandsole.content.MediaAssetService.NewAsset;
import com.blockandsole.shared.storage.ImageRejectedException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Development-only homepage sections from {@code seed/content.json}. Campaign photos come from
 * {@code seed-images/campaign/}, each listed with its licence and credit in {@code credits.json}.
 * A photo without a credit entry is not used. Sections keep admin edits: existing rows are not overwritten.
 */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
class ContentSeeder {

    private static final Logger log = LoggerFactory.getLogger(ContentSeeder.class);

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final MediaAssetService media;
    private final CatalogueCache cache;
    private final Path campaignDir;

    ContentSeeder(JdbcClient jdbc, ObjectMapper json, MediaAssetService media, CatalogueCache cache,
                  SeedProperties properties) {
        this.jdbc = jdbc;
        this.json = json;
        this.media = media;
        this.cache = cache;
        this.campaignDir = Path.of(properties.imagesDir()).toAbsolutePath().normalize().resolve("campaign");
    }

    record Seed(List<SectionSeed> sections) {
    }

    record SectionSeed(String key, String type, int position, String eyebrow, String headline, String verticalText,
                       String panelTitle, String body, String ctaLabel, String ctaHref, String primaryImage,
                       String secondaryImage, String eyebrowFr, String headlineFr, String verticalTextFr,
                       String panelTitleFr, String bodyFr, String ctaLabelFr) {
    }

    /** One entry per photo in {@code seed-images/campaign/credits.json}. */
    record Credit(String file, String alt, String source, String licence, String credit, String creditUrl) {
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(20)
    void onReady() {
        Seed seed = readClasspath();
        Map<String, Credit> credits = readCredits();
        for (SectionSeed s : seed.sections()) {
            jdbc.sql("""
                    INSERT INTO content_section (section_key, section_type, position, eyebrow, headline, vertical_text,
                        panel_title, body, cta_label, cta_href)
                    VALUES (:key, :type, :position, :eyebrow, :headline, :vertical, :panel, :body, :ctaLabel, :ctaHref)
                    ON CONFLICT (section_key) DO NOTHING
                    """)
                    .param("key", s.key()).param("type", s.type()).param("position", s.position())
                    .param("eyebrow", s.eyebrow()).param("headline", s.headline()).param("vertical", s.verticalText())
                    .param("panel", s.panelTitle()).param("body", s.body()).param("ctaLabel", s.ctaLabel())
                    .param("ctaHref", s.ctaHref()).update();
            // French drafts (D111) fill only a section whose French is still empty.
            jdbc.sql("""
                    UPDATE content_section SET eyebrow_fr = :eyebrow, headline_fr = :headline, vertical_text_fr = :vertical,
                        panel_title_fr = :panel, body_fr = :body, cta_label_fr = :ctaLabel
                    WHERE section_key = :key AND headline_fr IS NULL
                    """)
                    .param("key", s.key()).param("eyebrow", s.eyebrowFr()).param("headline", s.headlineFr())
                    .param("vertical", s.verticalTextFr()).param("panel", s.panelTitleFr()).param("body", s.bodyFr())
                    .param("ctaLabel", s.ctaLabelFr()).update();
            attach(s.key(), "primary_asset_id", s.primaryImage(), credits);
            attach(s.key(), "secondary_asset_id", s.secondaryImage(), credits);
        }
        cache.evictAll();
    }

    /** {@code column} is one of two fixed names, never input. */
    private void attach(String sectionKey, String column, String file, Map<String, Credit> credits) {
        if (file == null) {
            return;
        }
        Credit credit = credits.get(file);
        Path path = campaignDir.resolve(file).normalize();
        if (credit == null || !path.startsWith(campaignDir) || !Files.isRegularFile(path)) {
            log.info("Campaign photo {} not available yet (needs the file and a credits.json entry)", file);
            return;
        }
        try {
            long assetId = media.addOrFind(Files.readAllBytes(path),
                    new NewAsset(credit.alt(), credit.source(), credit.licence(), credit.credit(), credit.creditUrl()));
            jdbc.sql("UPDATE content_section SET " + column + " = :asset, updated_at = now() WHERE section_key = :key AND "
                            + column + " IS NULL")
                    .param("asset", assetId).param("key", sectionKey).update();
        } catch (IOException | ImageRejectedException e) {
            log.warn("Campaign photo {} not used: {}", file, e.getMessage());
        }
    }

    private Seed readClasspath() {
        try (InputStream in = new ClassPathResource("seed/content.json").getInputStream()) {
            return json.readValue(in, Seed.class);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read seed/content.json", e);
        }
    }

    private Map<String, Credit> readCredits() {
        Path file = campaignDir.resolve("credits.json");
        Map<String, Credit> out = new HashMap<>();
        if (!Files.isRegularFile(file)) {
            return out;
        }
        try {
            for (Credit c : json.readValue(file.toFile(), Credit[].class)) {
                if (c.licence() != null && !c.licence().isBlank() && c.alt() != null && !c.alt().isBlank()) {
                    out.put(c.file(), c);
                }
            }
        } catch (JacksonException e) {
            log.warn("Could not read {}: {}", file, e.getMessage());
        }
        return out;
    }
}
