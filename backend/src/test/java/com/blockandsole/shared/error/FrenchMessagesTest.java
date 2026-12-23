package com.blockandsole.shared.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.IntegrationTest;
import com.blockandsole.Browser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** French pages get French error messages (I31): one list, used wherever an error answer is built. */
@IntegrationTest
class FrenchMessagesTest {

    @Autowired MockMvc mvc;

    @Test
    void frenchPagesGetFrenchErrors() throws Exception {
        Browser guest = new Browser(mvc);
        guest.perform(post("/api/v1/checkout/quote").header("Accept-Language", "fr-CA").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"delivery\":\"PICKUP\",\"storeId\":1}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.detail").value("Votre sac est vide."));
        guest.perform(post("/api/v1/checkout/quote").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"delivery\":\"PICKUP\",\"storeId\":1}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.detail").value("Your bag is empty."));
        // A form field with its own message, and the code box.
        guest.perform(post("/api/v1/orders/track").header("Accept-Language", "fr-CA").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderNumber\":\"nope\",\"email\":\"a@example.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Certains champs ne sont pas valides."))
                .andExpect(jsonPath("$.errors[0].message").value("Entrez un numéro de commande comme BS-7K2M9QXA."));
        guest.perform(put("/api/v1/cart/coupon").header("Accept-Language", "fr-CA").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"NOSUCHCODE\"}"))
                .andExpect(jsonPath("$.detail").value("Ajoutez un article à votre sac avant d’utiliser un code."));
    }

    @Test
    void numbersMoveIntoTheFrenchSentence() {
        assertThat(FrenchMessages.of("You can buy up to 10 of each size.")).isEqualTo("Vous pouvez acheter jusqu’à 10 paires de chaque pointure.");
        assertThat(FrenchMessages.of("The image is 80 x 60 px. The short side must be at least 1000 px."))
                .contains("80 x 60", "1000");
        assertThat(FrenchMessages.of("Not a message we have")).isEqualTo("Not a message we have");
    }

    /** Files whose sentences only staff, developers or bilingual pages use. */
    private static final Pattern NOT_CUSTOMER = Pattern.compile("Admin|Csv|Bulk|RoleAssignment|SiteContent|CampaignContent|MarketingApi"
            + "|Offer|Seeder|Verifier|MediaAsset|ProductImage|ProductionGuard|SeoPages|AuthController|AccountMailer|ProductListService"
            + "|PublishRule|StoreApi|RewardsViews|[\\\\/](devseed|inventory|analytics|supplier|admin|settings|media)[\\\\/]");
    private static final Pattern LITERAL = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");

    /** Reads the source code, so a new message without French fails here and not on a customer's screen. */
    @Test
    void everyMessageACustomerCanGetHasFrench() throws IOException {
        Map<String, String> missing = new TreeMap<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path p : files.filter(f -> f.toString().endsWith(".java") && !NOT_CUSTOMER.matcher(f.toString()).find()).toList()) {
                String source = Files.readString(p).replaceAll("(?s)\"\"\".*?\"\"\"", "\"\"").replaceAll("(?s)/\\*.*?\\*/", "")
                        .replaceAll("(?m)^\\s*//.*$", "");
                Matcher m = LITERAL.matcher(source);
                while (m.find()) {
                    String text = m.group(1);
                    if (!text.matches("[A-Z][^{}]*[a-z].* .*[.?!]")) {
                        continue;
                    }
                    String before = source.substring(Math.max(0, m.start() - 400), m.start());
                    String statement = before.substring(Math.max(before.lastIndexOf(';'),
                            Math.max(before.lastIndexOf('{'), before.lastIndexOf('}'))) + 1);
                    boolean bilingual = Pattern.compile("\\bt\\(").matcher(statement).find();
                    boolean internal = statement.contains("log.") || statement.contains("IllegalState") || statement.contains("IllegalArg");
                    if (!bilingual && !internal && FrenchMessages.of(text).equals(text)) {
                        missing.put(text, p.getFileName().toString());
                    }
                }
            }
        }
        assertThat(missing).isEmpty();
    }
}
