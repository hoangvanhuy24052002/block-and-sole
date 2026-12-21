package com.blockandsole.catalog;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Rebuilds {@code product.search_text} from everything a shopper might type: name, brand, categories,
 * colours, style codes, SKUs, tags, attributes and description. The tsvector column is generated from it.
 * Call after any change to a product, its colours, variants, brand or categories.
 */
@Component
public class SearchTextIndexer {

    private final JdbcClient jdbc;

    public SearchTextIndexer(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void refresh(long productId) {
        jdbc.sql("""
                UPDATE product p SET search_text = lower(concat_ws(' ',
                    p.name, b.name,
                    CASE p.gender WHEN 'MEN' THEN 'men mens hommes homme' WHEN 'WOMEN' THEN 'women womens femmes femme'
                                  WHEN 'KIDS' THEN 'kids children youth enfants enfant'
                                  ELSE 'men women unisex hommes femmes mixte' END,
                    p.activity, p.material, p.upper_material, p.closure,
                    CASE WHEN p.waterproof THEN 'waterproof' END,
                    array_to_string(p.tags, ' '),
                    (SELECT string_agg(DISTINCT concat_ws(' ', c.name, c.name_fr), ' ') FROM product_category pc
                      JOIN category c ON c.id = pc.category_id WHERE pc.product_id = p.id),
                    (SELECT string_agg(cw.name || ' ' || cw.filter_colour || ' ' || cw.style_code, ' ')
                       FROM colourway cw WHERE cw.product_id = p.id AND cw.active),
                    (SELECT string_agg(v.sku, ' ') FROM product_variant v JOIN colourway cw ON cw.id = v.colourway_id
                      WHERE cw.product_id = p.id AND v.active),
                    p.description, p.description_fr))
                FROM brand b
                WHERE b.id = p.brand_id AND p.id = :id
                """).param("id", productId).update();
    }

    /** After a brand is renamed: every product of that brand. */
    public void refreshBrand(long brandId) {
        jdbc.sql("SELECT id FROM product WHERE brand_id = :id").param("id", brandId).query(Long.class).list()
                .forEach(this::refresh);
    }

    /** After a category is renamed: every product filed in it. */
    public void refreshCategory(long categoryId) {
        jdbc.sql("SELECT product_id FROM product_category WHERE category_id = :id").param("id", categoryId)
                .query(Long.class).list().forEach(this::refresh);
    }
}
