package com.blockandsole.notification;

import java.util.List;

/**
 * The words of one service email. {@link EmailRenderer} turns it into branded HTML and plain text,
 * escaping every value, so callers pass plain text only.
 *
 * @param actionLabel button text, or {@code null} for no button
 * @param actionUrl   button link, or {@code null}
 * @param footnote    small print under the button, or {@code null}
 */
public record EmailContent(String subject, String greeting, List<String> paragraphs, String actionLabel,
                           String actionUrl, String footnote) {

    public EmailContent {
        paragraphs = List.copyOf(paragraphs);
    }
}
