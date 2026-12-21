package com.blockandsole.seo;

import com.blockandsole.shared.i18n.Lang;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The shop's fixed addresses for search engines (D115): which pages may be indexed, with their titles and
 * descriptions in both languages, and which are private. Titles match what the page sets once it has loaded.
 */
final class SeoPages {

    private SeoPages() {
    }

    /** A page's English and French title and description. */
    record Text(String titleEn, String titleFr, String descriptionEn, String descriptionFr) {
        String title(Lang l) {
            return l.t(titleEn, titleFr);
        }

        String description(Lang l) {
            return l.t(descriptionEn, descriptionFr);
        }
    }

    static final String SITE_DESCRIPTION_EN = "Block & Sole: sneakers and footwear for Canada. The culture. The comfort. The sole.";
    static final String SITE_DESCRIPTION_FR = "Block & Sole : espadrilles et chaussures pour le Canada. La culture. Le confort. La semelle.";

    /** Indexable pages with fixed text, in the order the sitemap lists them. */
    static final Map<String, Text> PUBLIC = publicPages();

    private static Map<String, Text> publicPages() {
        Map<String, Text> pages = new java.util.LinkedHashMap<>();
        pages.put("/", new Text("Sneakers and footwear for Canada", "Chaussures et espadrilles pour le Canada",
                    SITE_DESCRIPTION_EN, SITE_DESCRIPTION_FR));
        pages.put("/new-arrivals", new Text("New arrivals", "Nouveautés",
                "The latest pairs and pieces, added in the last 60 days.",
                "Les dernières paires et pièces, ajoutées depuis 60 jours."));
        pages.put("/sale", new Text("Sale", "Soldes", "Marked-down styles while sizes last.",
                "Des styles à prix réduit, jusqu’à épuisement des pointures."));
        pages.put("/under-100", new Text("Under $100", "Moins de 100 $", "Everyday favourites for less than $100.",
                "Des favoris de tous les jours à moins de 100 $."));
        pages.put("/releases", new Text("Release calendar", "Calendrier des lancements",
                "Upcoming drops and limited releases, with dates, draws and reminders.",
                "Les sorties à venir et les éditions limitées : dates, tirages et rappels."));
        pages.put("/brands", new Text("Brands A–Z", "Marques de A à Z", "Every brand Block & Sole carries, from A to Z.",
                "Toutes les marques offertes chez Block & Sole, de A à Z."));
        pages.put("/stores", new Text("Find a store", "Trouver un magasin",
                "Block & Sole stores across Canada: addresses, hours and in-store pickup.",
                "Les magasins Block & Sole au Canada : adresses, heures d’ouverture et ramassage en magasin."));
        pages.put("/gift-cards", new Text("Gift cards", "Cartes-cadeaux", "Block & Sole gift cards, sent by email.",
                "Des cartes-cadeaux Block & Sole envoyées par courriel."));
        pages.put("/gift-cards/balance", new Text("Gift card balance", "Solde de carte-cadeau",
                "Check what is left on a Block & Sole gift card.",
                "Vérifiez le solde d’une carte-cadeau Block & Sole."));
        pages.put("/rewards", new Text("Block & Sole Rewards", "Récompenses Block & Sole",
                "Earn points on every order and trade them for rewards.",
                "Accumulez des points à chaque commande et échangez-les contre des récompenses."));
        pages.put("/size-guide", new Text("Size guide", "Guide des pointures",
                "Convert US, UK, EU and centimetre sizes for men, women and kids.",
                "Convertissez les pointures américaines, britanniques, européennes et en centimètres."));
        pages.put("/help/faq", new Text("Frequently asked questions", "Foire aux questions",
                "Answers about orders, shipping, returns, sizing and payment.",
                "Réponses sur les commandes, la livraison, les retours, les pointures et le paiement."));
        pages.put("/help/contact", new Text("Contact us", "Nous joindre", "Get help from the Block & Sole team.",
                "Obtenez de l’aide de l’équipe Block & Sole."));
        pages.put("/track-order", new Text("Track your order", "Suivre votre commande",
                "Follow an order with its number and email address.",
                "Suivez une commande avec son numéro et votre adresse courriel."));
        return java.util.Collections.unmodifiableMap(pages);
    }

    /** Pages for one person (an account, a bag, a link from an email): never indexed. */
    private static final List<Pattern> PRIVATE = List.of(
            Pattern.compile("^/(account|admin|checkout|gift-cards/purchase)(/.*)?$"),
            Pattern.compile("^/(bag|search|sign-in|sign-in/two-step|register|forgot-password|reset-password"
                    + "|accept-invitation|verify-email|confirm-email|newsletter/confirm|unsubscribe|help/contact/ticket"
                    + "|design-system)$"));

    static boolean isPrivate(String path) {
        return PRIVATE.stream().anyMatch(p -> p.matcher(path).matches());
    }

    /** Address prefixes robots.txt keeps crawlers out of, in both languages. */
    static final List<String> DISALLOW = List.of("/account", "/admin", "/checkout", "/bag", "/search", "/sign-in",
            "/register", "/forgot-password", "/reset-password", "/accept-invitation", "/verify-email", "/confirm-email",
            "/newsletter/", "/unsubscribe", "/gift-cards/purchase/", "/help/contact/ticket");
}
