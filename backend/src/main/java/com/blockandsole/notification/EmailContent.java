package com.blockandsole.notification;

import com.blockandsole.shared.i18n.Lang;
import java.util.List;

/**
 * The words of one service email. {@link EmailRenderer} turns it into branded HTML and plain text,
 * escaping every value, so callers pass plain text only.
 *
 * @param actionLabel button text, or {@code null} for no button
 * @param actionUrl   button link, or {@code null}
 * @param footnote    small print under the button, or {@code null}
 * @param lang        the language the words are in; the frame (footer, link help) follows it (D110)
 */
public record EmailContent(String subject, String greeting, List<String> paragraphs, String actionLabel,
                           String actionUrl, String footnote, Lang lang) {

    public EmailContent {
        paragraphs = List.copyOf(paragraphs);
        lang = lang == null ? Lang.EN : lang;
    }

    /** Staff email (English only, D110). */
    public EmailContent(String subject, String greeting, List<String> paragraphs, String actionLabel,
                        String actionUrl, String footnote) {
        this(subject, greeting, paragraphs, actionLabel, actionUrl, footnote, Lang.EN);
    }

    /** "Hi Sam," or "Bonjour Sam,". */
    public static String hi(Lang lang, String firstName) {
        return lang.t("Hi " + firstName + ",", "Bonjour " + firstName + ",");
    }
}
