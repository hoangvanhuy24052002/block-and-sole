package com.blockandsole.catalog;

import java.io.IOException;
import java.io.InputStream;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The standard categories, in both languages, for a new shop (owner's choice, D133). Same list as the demo
 * catalogue: the menu and homepage tiles look for these web names. Categories that exist are left as they are.
 */
@Service
public class StarterCategories {

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final CatalogueCache cache;

    StarterCategories(JdbcClient jdbc, ObjectMapper json, CatalogueCache cache) {
        this.jdbc = jdbc;
        this.json = json;
        this.cache = cache;
    }

    /** Returns how many were added. */
    @Transactional
    public int addMissing() {
        int added = 0;
        for (JsonNode c : read()) { // parents come before children in the file
            added += jdbc.sql("""
                            INSERT INTO category (parent_id, slug, path, name, name_fr, position)
                            VALUES ((SELECT id FROM category WHERE path = :parent), :slug, :path, :name, :nameFr, :position)
                            ON CONFLICT DO NOTHING
                            """)
                    .param("parent", c.path("parent").asString(null)).param("slug", c.path("slug").asString())
                    .param("path", c.path("path").asString()).param("name", c.path("name").asString())
                    .param("nameFr", c.path("nameFr").asString()).param("position", c.path("position").asInt()).update();
        }
        cache.evictAll();
        return added;
    }

    private JsonNode read() {
        try (InputStream in = new ClassPathResource("seed/catalogue.json").getInputStream()) {
            return json.readTree(in).path("categories");
        } catch (IOException e) {
            throw new IllegalStateException("Could not read seed/catalogue.json", e);
        }
    }
}
