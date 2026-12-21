package com.blockandsole.notification;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/** Renders {@link EmailContent} as simple, table-free branded HTML plus a plain-text part. */
@Component
class EmailRenderer {

    record Rendered(String text, String html) {
    }

    Rendered render(EmailContent content) {
        StringBuilder text = new StringBuilder();
        StringBuilder html = new StringBuilder();

        html.append("<!doctype html><html lang=\"").append(content.lang().fr() ? "fr-CA" : "en-CA")
                .append("\"><head><meta charset=\"utf-8\">")
                .append("""
                <meta name="viewport" content="width=device-width,initial-scale=1"><title>""")
                .append(esc(content.subject()))
                .append("""
                </title></head><body style="margin:0;background:#F4F4F1;color:#111214;\
                font-family:Helvetica,Arial,sans-serif;font-size:16px;line-height:1.5">\
                <div style="max-width:560px;margin:0 auto;background:#FFFFFF">\
                <div style="background:#111214;color:#FFFFFF;padding:20px 32px;font-weight:800;\
                letter-spacing:0.12em;font-size:18px">BLOCK <span style="background:#FFC400;color:#111214;\
                padding:0 6px">&amp;</span> SOLE</div><div style="padding:32px">""");

        text.append(content.greeting()).append("\n\n");
        html.append("<p style=\"margin:0 0 16px\">").append(esc(content.greeting())).append("</p>");

        for (String paragraph : content.paragraphs()) {
            text.append(paragraph).append("\n\n");
            html.append("<p style=\"margin:0 0 16px\">").append(esc(paragraph)).append("</p>");
        }

        if (content.actionLabel() != null && content.actionUrl() != null) {
            text.append(content.actionLabel()).append(": ").append(content.actionUrl()).append("\n\n");
            html.append("<p style=\"margin:24px 0\"><a href=\"").append(esc(content.actionUrl()))
                    .append("\" style=\"display:inline-block;background:#111214;color:#FFFFFF;")
                    .append("text-decoration:none;font-weight:700;padding:14px 24px;border-radius:4px\">")
                    .append(esc(content.actionLabel())).append("</a></p>")
                    .append("<p style=\"margin:0 0 16px;font-size:13px;color:#5B5E63\">")
                    .append(esc(content.lang().t("If the button does not work, copy this link into your browser:",
                            "Si le bouton ne fonctionne pas, copiez ce lien dans votre navigateur :"))).append("<br>")
                    .append("<span style=\"word-break:break-all\">").append(esc(content.actionUrl()))
                    .append("</span></p>");
        }

        if (content.footnote() != null) {
            text.append(content.footnote()).append("\n\n");
            html.append("<p style=\"margin:0 0 16px;font-size:13px;color:#5B5E63\">")
                    .append(esc(content.footnote())).append("</p>");
        }

        String slogan = content.lang().t("THE CULTURE. THE COMFORT. THE SOLE.", "LA CULTURE. LE CONFORT. LA SEMELLE.");
        text.append("Block & Sole\n").append(slogan).append("\n");
        html.append("""
                </div><div style="border-top:1px solid #D9DAD5;padding:20px 32px;font-size:12px;color:#5B5E63">\
                Block &amp; Sole · """).append(esc(slogan)).append("<br>").append(esc(content.lang().t(
                "This is a service email about your account. You receive it even if you do not get marketing email.",
                "Ce courriel de service concerne votre compte. Vous le recevez même si vous ne recevez pas nos courriels promotionnels.")))
                .append("</div></div></body></html>");
        return new Rendered(text.toString(), html.toString());
    }

    private static String esc(String value) {
        return HtmlUtils.htmlEscape(value, "UTF-8");
    }
}
