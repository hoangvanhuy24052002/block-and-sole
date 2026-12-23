package com.blockandsole.campaign;

import com.blockandsole.campaign.MarketingApi.Block;
import com.blockandsole.campaign.MarketingApi.ProductPick;
import com.blockandsole.campaign.MarketingApi.Topic;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.settings.SettingService;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/**
 * Checks campaign blocks and renders them as branded HTML and plain text (D104). Staff write plain text only;
 * every value is escaped. Product blocks show the live name, price and photo when rendered.
 */
@Component
class CampaignContent {

    private static final Pattern STORE_PATH = Pattern.compile("^/(?!/)[A-Za-z0-9\\-._~/?#\\[\\]@!$&'()*+,;=%]*$");

    /**
     * A store page: starts with one slash, no scheme, no spaces or angle brackets, and an address a browser can open
     * (a {@code %} must be followed by its two digits, I46).
     */
    static boolean isStorePath(String path) {
        if (!STORE_PATH.matcher(path).matches()) {
            return false;
        }
        try {
            new java.net.URI(path);
            return true;
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }

    private final JdbcClient jdbc;
    private final MailSettings mail;
    private final SettingService settings;

    CampaignContent(JdbcClient jdbc, MailSettings mail, SettingService settings) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.settings = settings;
    }

    record Rendered(String html, String text, Set<String> paths) {
    }

    /** What the footer needs for one person: where to unsubscribe and which topic they get. */
    record Footer(Topic topic, String unsubscribeUrl, String leaveAllUrl, com.blockandsole.shared.i18n.Lang lang) {

        /** Previews and staff views: the English frame. */
        Footer(Topic topic, String unsubscribeUrl, String leaveAllUrl) {
            this(topic, unsubscribeUrl, leaveAllUrl, com.blockandsole.shared.i18n.Lang.EN);
        }
    }

    /** Everything wrong with the blocks, keyed {@code blocks[i].field}. Sending needs at least one block. */
    List<FieldErrorDto> check(List<Block> blocks, boolean forSending) {
        List<FieldErrorDto> errors = new ArrayList<>();
        if (forSending && blocks.isEmpty()) {
            errors.add(new FieldErrorDto("blocks", "REQUIRED", "Add at least one block."));
        }
        Set<Long> media = new LinkedHashSet<>();
        Set<Long> colours = new LinkedHashSet<>();
        for (int i = 0; i < blocks.size(); i++) {
            Block b = blocks.get(i);
            String at = "blocks[" + i + "].";
            switch (b.type()) {
                case "HEADING" -> require(errors, at + "text", b.text(), 150, "Write the heading.");
                case "TEXT" -> require(errors, at + "text", b.text(), 2000, "Write the text.");
                case "IMAGE" -> {
                    if (b.mediaId() == null) {
                        errors.add(new FieldErrorDto(at + "mediaId", "REQUIRED", "Choose a photo."));
                    } else {
                        media.add(b.mediaId());
                    }
                    require(errors, at + "alt", b.alt(), 300, "Describe the photo for people who can't see it.");
                }
                case "BUTTON" -> {
                    require(errors, at + "label", b.label(), 60, "Write the button text.");
                    if (b.path() == null || b.path().isBlank()) {
                        errors.add(new FieldErrorDto(at + "path", "REQUIRED", "Enter a store page, like /sale."));
                    } else if (!isStorePath(b.path().strip())) {
                        errors.add(new FieldErrorDto(at + "path", "PATTERN",
                                "Use a page of this store that starts with /, like /sale or /releases."));
                    }
                }
                case "PRODUCTS" -> {
                    if (b.colourwayIds() == null || b.colourwayIds().isEmpty()) {
                        errors.add(new FieldErrorDto(at + "colourwayIds", "REQUIRED", "Pick 1 to 4 products."));
                    } else {
                        colours.addAll(b.colourwayIds());
                    }
                }
                default -> errors.add(new FieldErrorDto(at + "type", "PATTERN", "Choose a block type."));
            }
        }
        if (!media.isEmpty()) {
            long found = jdbc.sql("SELECT count(*) FROM media_asset WHERE id IN (:ids)").param("ids", media)
                    .query(Long.class).single();
            if (found != media.size()) {
                errors.add(new FieldErrorDto("blocks", "NOT_FOUND", "A chosen photo no longer exists. Choose another."));
            }
        }
        if (!colours.isEmpty()) {
            Map<Long, ProductPick> picks = products(colours);
            if (picks.size() != colours.size()) {
                errors.add(new FieldErrorDto("blocks", "NOT_FOUND", "A picked product no longer exists. Pick another."));
            } else if (forSending && picks.values().stream().anyMatch(p -> !p.live())) {
                errors.add(new FieldErrorDto("blocks", "NOT_LIVE",
                        "A picked product isn't on sale in the shop now. Pick another or publish it first."));
            }
        }
        return errors;
    }

    /** The sender lines every marketing email must carry (D102); missing when Settings has no address. */
    List<String> sender() {
        String name = settings.text("store.name").filter(s -> !s.isBlank()).orElse("Block & Sole");
        String address = settings.text("store.address").filter(s -> !s.isBlank()).orElse(null);
        String email = settings.text("store.support-email").filter(s -> !s.isBlank()).orElse(null);
        if (address == null || email == null) {
            return List.of();
        }
        return List.of(name, address, email);
    }

    /**
     * Renders a campaign for one person. {@code link} turns a store path into the address to put in the email
     * (a click-counting link when sending, the store address for previews).
     */
    Rendered render(String subject, String preheader, List<Block> blocks, Footer footer, UnaryOperator<String> link) {
        Set<Long> colourIds = new LinkedHashSet<>();
        Set<Long> mediaIds = new LinkedHashSet<>();
        for (Block b : blocks) {
            if ("PRODUCTS".equals(b.type()) && b.colourwayIds() != null) {
                colourIds.addAll(b.colourwayIds());
            }
            if ("IMAGE".equals(b.type()) && b.mediaId() != null) {
                mediaIds.add(b.mediaId());
            }
        }
        Map<Long, ProductPick> products = colourIds.isEmpty() ? Map.of() : products(colourIds);
        Map<Long, String> images = mediaIds.isEmpty() ? Map.of() : images(mediaIds);
        Set<String> paths = new LinkedHashSet<>();
        StringBuilder html = new StringBuilder();
        StringBuilder text = new StringBuilder();

        html.append("<!doctype html><html lang=\"").append(footer.lang().fr() ? "fr-CA" : "en-CA")
                .append("\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>")
                .append(esc(subject)).append("</title></head><body style=\"margin:0;background:#F4F4F1;color:#111214;")
                .append("font-family:Helvetica,Arial,sans-serif;font-size:16px;line-height:1.5\">");
        if (preheader != null && !preheader.isBlank()) {
            html.append("<div style=\"display:none;max-height:0;overflow:hidden\">").append(esc(preheader)).append("</div>");
            text.append(preheader).append("\n\n");
        }
        html.append("<div style=\"max-width:600px;margin:0 auto;background:#FFFFFF\">")
                .append("<div style=\"background:#111214;color:#FFFFFF;padding:20px 32px;font-weight:800;")
                .append("letter-spacing:0.12em;font-size:18px\">BLOCK <span style=\"background:#FFC400;color:#111214;")
                .append("padding:0 6px\">&amp;</span> SOLE</div><div style=\"padding:32px\">");

        for (Block b : blocks) {
            switch (b.type()) {
                case "HEADING" -> {
                    html.append("<h1 style=\"margin:0 0 16px;font-size:30px;line-height:1.1;font-weight:900;")
                            .append("text-transform:uppercase;letter-spacing:0.02em\">").append(esc(b.text())).append("</h1>");
                    text.append(b.text().toUpperCase(Locale.ROOT)).append("\n\n");
                }
                case "TEXT" -> {
                    for (String para : b.text().split("\\R\\s*\\R")) {
                        html.append("<p style=\"margin:0 0 16px\">").append(esc(para.strip()).replace("\n", "<br>"))
                                .append("</p>");
                        text.append(para.strip()).append("\n\n");
                    }
                }
                case "IMAGE" -> {
                    String src = images.get(b.mediaId());
                    if (src != null) {
                        html.append("<p style=\"margin:0 0 16px\"><img src=\"").append(esc(src)).append("\" alt=\"")
                                .append(esc(b.alt())).append("\" width=\"536\" style=\"display:block;width:100%;")
                                .append("max-width:536px;height:auto;border:0\"></p>");
                    }
                }
                case "BUTTON" -> {
                    String path = b.path().strip();
                    paths.add(path);
                    String href = link.apply(path);
                    html.append("<p style=\"margin:24px 0\"><a href=\"").append(esc(href))
                            .append("\" style=\"display:inline-block;background:#111214;color:#FFFFFF;text-decoration:none;")
                            .append("font-weight:700;padding:14px 24px;border-radius:4px\">").append(esc(b.label()))
                            .append("</a></p>");
                    text.append(b.label()).append(": ").append(href).append("\n\n");
                }
                case "PRODUCTS" -> {
                    html.append("<div style=\"margin:8px 0 24px;font-size:0\">");
                    for (Long id : b.colourwayIds()) {
                        ProductPick p = products.get(id);
                        if (p == null || !p.live()) {
                            continue;
                        }
                        String path = productPath(id);
                        paths.add(path);
                        String href = link.apply(path);
                        html.append("<a href=\"").append(esc(href)).append("\" style=\"display:inline-block;")
                                .append("vertical-align:top;width:48%;margin:0 1% 16px;color:#111214;")
                                .append("text-decoration:none;font-size:14px\">");
                        if (p.imageUrl() != null) {
                            html.append("<img src=\"").append(esc(absolute(p.imageUrl()))).append("\" alt=\"\" width=\"260\" ")
                                    .append("style=\"display:block;width:100%;height:auto;background:#F4F4F1;border:0\">");
                        }
                        html.append("<span style=\"display:block;margin-top:8px;color:#5B5E63\">").append(esc(p.brandName()))
                                .append("</span><span style=\"display:block;font-weight:700\">").append(esc(p.productName()))
                                .append("</span><span style=\"display:block\">").append(esc(p.colourName()))
                                .append("</span><span style=\"display:block;font-weight:700\">").append(esc(footer.lang().money(p.price())))
                                .append("</span></a>");
                        text.append(p.brandName()).append(" ").append(p.productName()).append(", ").append(p.colourName())
                                .append(", ").append(footer.lang().money(p.price())).append(": ").append(href).append("\n");
                    }
                    html.append("</div>");
                    text.append("\n");
                }
                default -> {
                }
            }
        }

        List<String> sender = sender();
        html.append("</div><div style=\"border-top:1px solid #D9DAD5;padding:20px 32px;font-size:12px;color:#5B5E63\">");
        text.append("--\n");
        if (!sender.isEmpty()) {
            html.append(esc(String.join(" · ", sender))).append("<br>");
            text.append(String.join("\n", sender)).append("\n");
        }
        // The frame follows the reader's language (D110); the campaign's own words are as staff wrote them.
        com.blockandsole.shared.i18n.Lang l = footer.lang();
        String topicName = footer.topic().label(l).toLowerCase(l.locale());
        String why = l.t("You get this because you signed up for " + topicName + " from Block & Sole.",
                "Vous recevez ce courriel parce que vous êtes inscrit aux « " + topicName + " » de Block & Sole.");
        String unsubscribe = l.t("Unsubscribe", "Se désabonner");
        String leaveAll = l.t("Leave all marketing email", "Quitter tous les courriels promotionnels");
        html.append(esc(why)).append(" <a href=\"").append(esc(footer.unsubscribeUrl()))
                .append("\" style=\"color:#111214\">").append(esc(unsubscribe)).append("</a> · <a href=\"")
                .append(esc(footer.leaveAllUrl()))
                .append("\" style=\"color:#111214\">").append(esc(leaveAll)).append("</a></div></div></body></html>");
        text.append(why).append("\n").append(unsubscribe).append(": ").append(footer.unsubscribeUrl())
                .append("\n").append(leaveAll).append(": ").append(footer.leaveAllUrl()).append("\n");
        return new Rendered(html.toString(), text.toString(), paths);
    }

    /** The paths a campaign links to, in order (saved when sending starts so clicks can only go there, D105). */
    Set<String> paths(List<Block> blocks) {
        Set<String> paths = new LinkedHashSet<>();
        for (Block b : blocks) {
            if ("BUTTON".equals(b.type()) && b.path() != null) {
                paths.add(b.path().strip());
            }
            if ("PRODUCTS".equals(b.type()) && b.colourwayIds() != null) {
                for (Long id : b.colourwayIds()) {
                    paths.add(productPath(id));
                }
            }
        }
        paths.removeIf(p -> p == null || p.isBlank());
        return paths;
    }

    /** Colours by id with live details; {@code live}: on sale in the shop now. */
    Map<Long, ProductPick> products(Set<Long> ids) {
        Map<Long, ProductPick> map = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT c.id, p.name AS product, b.name AS brand, c.name AS colour, colourway_price_now(c.id) AS price,
                               (SELECT pi.url FROM product_image pi WHERE pi.colourway_id = c.id AND pi.is_primary
                                AND pi.deleted_at IS NULL AND pi.status = 'READY' LIMIT 1) AS image,
                               (l.id IS NOT NULL AND p.status IN ('ACTIVE', 'COMING_SOON')) AS live
                        FROM colourway c JOIN product p ON p.id = c.product_id JOIN brand b ON b.id = p.brand_id
                        LEFT JOIN colourway_listing l ON l.id = c.id
                        WHERE c.id IN (:ids)
                        """)
                .param("ids", ids)
                .query((rs, n) -> new ProductPick(rs.getLong("id"), rs.getString("product"), rs.getString("brand"),
                        rs.getString("colour"), rs.getBigDecimal("price"), rs.getString("image"), rs.getBoolean("live")))
                .list().forEach(p -> map.put(p.colourwayId(), p));
        return map;
    }

    String productPath(long colourwayId) {
        return jdbc.sql("""
                        SELECT '/products/' || p.slug || '?colour=' || c.style_code FROM colourway c
                        JOIN product p ON p.id = c.product_id WHERE c.id = :id
                        """)
                .param("id", colourwayId).query(String.class).optional().orElse("/");
    }

    private Map<Long, String> images(Set<Long> ids) {
        Map<Long, String> map = new LinkedHashMap<>();
        jdbc.sql("SELECT id, url FROM media_asset WHERE id IN (:ids)").param("ids", ids)
                .query((rs, n) -> map.put(rs.getLong(1), absolute(rs.getString(2)))).list();
        return map;
    }

    private String absolute(String url) {
        return url.startsWith("/") ? mail.link(url) : url;
    }

    static String money(BigDecimal amount) {
        return NumberFormat.getCurrencyInstance(Locale.CANADA).format(amount);
    }

    private static void require(List<FieldErrorDto> errors, String field, String value, int max, String message) {
        if (value == null || value.isBlank()) {
            errors.add(new FieldErrorDto(field, "REQUIRED", message));
        } else if (value.length() > max) {
            errors.add(new FieldErrorDto(field, "SIZE", "Use at most " + max + " characters."));
        }
    }

    private static String esc(String value) {
        return HtmlUtils.htmlEscape(value == null ? "" : value, "UTF-8");
    }
}
