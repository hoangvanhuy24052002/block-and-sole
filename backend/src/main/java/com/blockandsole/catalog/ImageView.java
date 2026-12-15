package com.blockandsole.catalog;

/**
 * An image ready for {@code <img>}: fixed dimensions prevent layout shift; {@code srcSet} holds the
 * responsive copies. {@code illustrative} marks original AI images of invented demo products.
 */
public record ImageView(long id, String type, String url, String srcSet, int width, int height, String alt,
                        boolean illustrative, String credit) {
}
