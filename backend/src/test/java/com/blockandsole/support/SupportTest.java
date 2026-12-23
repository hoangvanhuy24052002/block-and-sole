package com.blockandsole.support;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.TestImages;
import com.blockandsole.auth.AuthTestSupport;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Support tickets (Phase 14, D94–D98): ownership, guest links, private attachments, staff replies and notes. */
@IntegrationTest
class SupportTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired SupportService support;

    private static MockMultipartFile data(String body) {
        return new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE, body.getBytes(StandardCharsets.UTF_8));
    }

    private static MockMultipartFile png() {
        return new MockMultipartFile("files", "photo.png", "image/png", TestImages.png(40, 30, Color.RED));
    }

    private static final String TICKET = """
            {"category":"%s","subject":"Sizing question","message":"Does the Runner fit narrow feet?\\n\\nThanks!"}""";

    private JsonNode read(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private Browser customer(String email) throws Exception {
        Browser b = new Browser(mvc);
        AuthTestSupport.signUp(b, jdbc, email);
        return b;
    }

    private Browser staff(String role) throws Exception {
        Browser b = new Browser(mvc);
        AuthTestSupport.signInStaff(b, jdbc, newEmail(), role);
        return b;
    }

    private String open(Browser b, String category, MockMultipartFile... files) throws Exception {
        MockMultipartHttpServletRequestBuilder req = multipart("/api/v1/account/support/tickets").file(data(TICKET.formatted(category)));
        for (MockMultipartFile f : files) {
            req.file(f);
        }
        return read(b.perform(req).andExpect(status().isCreated())).get("number").asString();
    }

    @Test
    void aCustomerOpensATicketAndStaffAnswerIt() throws Exception {
        String email = newEmail();
        Browser alice = customer(email);
        String number = open(alice, "PAYMENT", png());
        assertThat(number).matches("^SR-[0-9A-Z]{8}$");
        assertThat(AuthTestSupport.subjects(jdbc, email)).contains("We've received your message " + number);
        assertThat(jdbc.sql("SELECT priority FROM support_ticket WHERE ticket_number = :n").param("n", number)
                .query(String.class).single()).as("payment starts high").isEqualTo("HIGH");

        JsonNode mine = read(alice.perform(get("/api/v1/account/support/tickets/" + number)).andExpect(status().isOk()));
        assertThat(mine.get("status").asString()).isEqualTo("OPEN");
        assertThat(mine.has("priority")).isFalse();
        long attachment = mine.get("messages").get(0).get("attachments").get(0).get("id").asLong();
        alice.perform(get("/api/v1/account/support/tickets/" + number + "/attachments/" + attachment))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png"));
        // Stored outside the public media folder, with no public URL.
        String key = jdbc.sql("SELECT storage_key FROM support_attachment WHERE id = :id").param("id", attachment)
                .query(String.class).single();
        new Browser(mvc).perform(get("/media/" + key)).andExpect(status().is4xxClientError());

        // Staff: inbox, internal note, reply, resolve.
        Browser agent = staff("STAFF");
        JsonNode inbox = read(agent.perform(get("/api/v1/admin/support/tickets").param("q", number)).andExpect(status().isOk()));
        assertThat(inbox.get("items").get(0).get("priority").asString()).isEqualTo("HIGH");
        agent.perform(multipart("/api/v1/admin/support/tickets/" + number + "/messages")
                        .file(data("{\"message\":\"Checked the order: card was charged twice.\",\"internal\":true}")))
                .andExpect(status().isOk());
        agent.perform(multipart("/api/v1/admin/support/tickets/" + number + "/messages")
                        .file(data("{\"message\":\"It runs a little narrow.\\n\\nTry half a size up.\",\"internal\":false}")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING_ON_CUSTOMER"));
        assertThat(AuthTestSupport.subjects(jdbc, email)).contains("New reply on your ticket " + number);
        String replyEmail = jdbc.sql("SELECT body_text FROM outbox_message WHERE recipient = :e AND subject LIKE 'New reply%'")
                .param("e", email).query(String.class).single();
        assertThat(replyEmail).contains("Try half a size up.").doesNotContain("charged twice");

        // The customer never sees the internal note, and gets an in-app notification of the reply.
        JsonNode after = read(alice.perform(get("/api/v1/account/support/tickets/" + number)));
        assertThat(after.get("messages")).hasSize(2);
        assertThat(after.toString()).doesNotContain("charged twice");
        assertThat(read(alice.perform(get("/api/v1/account/notifications"))).get("items").get(0).get("title").asString())
                .isEqualTo("New reply on " + number);

        // Customer reply → waiting on us; resolve → email; a reply reopens it.
        alice.perform(multipart("/api/v1/account/support/tickets/" + number + "/messages").file(data("{\"message\":\"Thanks!\"}")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING_ON_US"));
        long version = read(agent.perform(get("/api/v1/admin/support/tickets/" + number))).get("version").asLong();
        agent.perform(put("/api/v1/admin/support/tickets/" + number).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESOLVED\",\"priority\":\"LOW\",\"version\":%d}".formatted(version)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RESOLVED"));
        agent.perform(put("/api/v1/admin/support/tickets/" + number).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"OPEN\",\"version\":%d}".formatted(version)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
        assertThat(AuthTestSupport.subjects(jdbc, email)).contains("Your ticket " + number + " is resolved");
        alice.perform(multipart("/api/v1/account/support/tickets/" + number + "/messages").file(data("{\"message\":\"One more thing\"}")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING_ON_US"));

        // History and audit.
        JsonNode staffView = read(agent.perform(get("/api/v1/admin/support/tickets/" + number)));
        assertThat(staffView.get("history").findValuesAsString("event"))
                .contains("OPENED", "NOTE", "STAFF_REPLY", "CUSTOMER_REPLY", "STATUS", "PRIORITY");
        assertThat(staffView.get("messages").findValuesAsString("message")).contains("Checked the order: card was charged twice.");
        assertThat(jdbc.sql("SELECT action FROM audit_log WHERE entity_type = 'support_ticket' AND entity_id = :n")
                .param("n", number).query(String.class).list()).contains("support.note", "support.reply", "support.update");
        try {
            jdbc.sql("UPDATE support_event SET event = 'NOTE'").update();
            throw new AssertionError("support_event must be append-only");
        } catch (org.springframework.dao.DataAccessException expected) {
            // append-only trigger
        }
    }

    @Test
    void anotherCustomersTicketIsNotFound() throws Exception {
        Browser alice = customer(newEmail());
        String number = open(alice, "ORDER", png());
        long attachment = read(alice.perform(get("/api/v1/account/support/tickets/" + number)))
                .get("messages").get(0).get("attachments").get(0).get("id").asLong();
        Browser bob = customer(newEmail());
        bob.perform(get("/api/v1/account/support/tickets/" + number)).andExpect(status().isNotFound());
        bob.perform(get("/api/v1/account/support/tickets/" + number + "/attachments/" + attachment)).andExpect(status().isNotFound());
        bob.perform(multipart("/api/v1/account/support/tickets/" + number + "/messages").file(data("{\"message\":\"hi\"}")))
                .andExpect(status().isNotFound());
        assertThat(read(bob.perform(get("/api/v1/account/support/tickets"))).get("total").asLong()).isZero();
        // Bob's own ticket cannot read Alice's attachment by id.
        String bobs = open(bob, "OTHER");
        bob.perform(get("/api/v1/account/support/tickets/" + bobs + "/attachments/" + attachment)).andExpect(status().isNotFound());
        // Customers cannot reach the inbox; staff without support.manage cannot either.
        alice.perform(get("/api/v1/admin/support/tickets")).andExpect(status().isForbidden());
        staff("INVENTORY_MANAGER").perform(get("/api/v1/admin/support/tickets")).andExpect(status().isForbidden());
    }

    @Test
    void attachmentsAreCheckedByContents() throws Exception {
        Browser alice = customer(newEmail());
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8);
        alice.perform(multipart("/api/v1/account/support/tickets").file(data(TICKET.formatted("OTHER")))
                        .file(new MockMultipartFile("files", "photo.png", "image/png", svg)))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("IMAGE_REJECTED"));
        alice.perform(multipart("/api/v1/account/support/tickets").file(data(TICKET.formatted("OTHER")))
                        .file(png()).file(png()).file(png()).file(png()))
                .andExpect(status().isBadRequest());
        alice.perform(multipart("/api/v1/account/support/tickets").file(data(TICKET.formatted("OTHER")))
                        .file(new MockMultipartFile("files", "big.png", "image/png", new byte[5 * 1024 * 1024 + 1])))
                .andExpect(status().isContentTooLarge());
        alice.perform(multipart("/api/v1/account/support/tickets")
                        .file(data("{\"category\":\"OTHER\",\"subject\":\"<b>hi</b>\",\"message\":\"x\"}")))
                .andExpect(status().isBadRequest());
        assertThat(read(alice.perform(get("/api/v1/account/support/tickets"))).get("total").asLong()).as("nothing half made").isZero();
    }

    @Test
    void guestsOpenATicketAndReachItOnlyThroughTheirLink() throws Exception {
        String email = newEmail();
        Browser guest = new Browser(mvc);
        guest.perform(multipart("/api/v1/support/contact").file(data("""
                        {"category":"SHIPPING","subject":"Where is my parcel?","message":"It has not arrived."}""")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[*].field").value(
                        org.hamcrest.Matchers.containsInAnyOrder("name", "email")));
        JsonNode result = read(guest.perform(multipart("/api/v1/support/contact").file(data("""
                        {"name":"Sam Guest","email":"%s","category":"SHIPPING","subject":"Where is my parcel?",
                         "message":"It has not arrived."}""".formatted(email))).file(png()))
                .andExpect(status().isCreated()));
        String number = result.get("number").asString();
        assertThat(result.get("account").asBoolean()).isFalse();
        String token = AuthTestSupport.tokenFromLatestEmail(jdbc, email, "We've received your message");
        assertThat(jdbc.sql("SELECT count(*) FROM support_link WHERE token_hash = :t").param("t", token)
                .query(Integer.class).single()).as("only the hash is stored").isZero();

        JsonNode ticket = read(guest.perform(post("/api/v1/support/guest/ticket").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\"}")).andExpect(status().isOk()));
        assertThat(ticket.get("number").asString()).isEqualTo(number);
        long attachment = ticket.get("messages").get(0).get("attachments").get(0).get("id").asLong();
        guest.perform(post("/api/v1/support/guest/attachments/" + attachment).contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\"}")).andExpect(status().isOk()).andExpect(content().contentType("image/png"));

        // A wrong token, or another ticket's attachment, is not found.
        guest.perform(post("/api/v1/support/guest/ticket").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "x\"}")).andExpect(status().isNotFound());
        Browser alice = customer(newEmail());
        String other = open(alice, "OTHER", png());
        long othersFile = read(alice.perform(get("/api/v1/account/support/tickets/" + other)))
                .get("messages").get(0).get("attachments").get(0).get("id").asLong();
        guest.perform(post("/api/v1/support/guest/attachments/" + othersFile).contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\"}")).andExpect(status().isNotFound());

        // Staff reply: the guest gets a new link that also works; the guest replies with it.
        Browser agent = staff("ORDER_MANAGER");
        agent.perform(multipart("/api/v1/admin/support/tickets/" + number + "/messages")
                .file(data("{\"message\":\"It is out for delivery today.\",\"internal\":false}"))).andExpect(status().isOk());
        String second = AuthTestSupport.tokenFromLatestEmail(jdbc, email, "New reply");
        assertThat(second).isNotEqualTo(token);
        guest.perform(multipart("/api/v1/support/guest/messages").file(data("""
                        {"token":"%s","message":"Got it, thanks."}""".formatted(second))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING_ON_US"));

        // Closed tickets take no new messages.
        long version = read(agent.perform(get("/api/v1/admin/support/tickets/" + number))).get("version").asLong();
        agent.perform(put("/api/v1/admin/support/tickets/" + number).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"CLOSED\",\"version\":%d}".formatted(version))).andExpect(status().isOk());
        guest.perform(multipart("/api/v1/support/guest/messages").file(data("""
                        {"token":"%s","message":"Hello again"}""".formatted(token))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TICKET_CLOSED"));
    }

    @Test
    void aSignedInCustomerUsingTheContactFormGetsAnAccountTicket() throws Exception {
        Browser alice = customer(newEmail());
        JsonNode result = read(alice.perform(multipart("/api/v1/support/contact").file(data(TICKET.formatted("ACCOUNT"))))
                .andExpect(status().isCreated()));
        assertThat(result.get("account").asBoolean()).isTrue();
        alice.perform(get("/api/v1/account/support/tickets/" + result.get("number").asString())).andExpect(status().isOk());
        // An order number that is not theirs is refused on the field.
        alice.perform(multipart("/api/v1/support/contact").file(data("""
                        {"category":"ORDER","subject":"x","message":"y","orderNumber":"BS-ZZZZZZZZ"}""")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("orderNumber"));
    }

    @Test
    void theContactFormIsRateLimited() throws Exception {
        Browser guest = new Browser(mvc);
        for (int i = 0; i < ContactController.CONTACT_PER_IP.max(); i++) {
            guest.perform(multipart("/api/v1/support/contact").file(data("""
                            {"name":"Flood","email":"%s","category":"OTHER","subject":"Hi","message":"Hello"}""".formatted(newEmail()))))
                    .andExpect(status().isCreated());
        }
        guest.perform(multipart("/api/v1/support/contact").file(data("""
                        {"name":"Flood","email":"%s","category":"OTHER","subject":"Hi","message":"Hello"}""".formatted(newEmail()))))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void resolvedTicketsCloseByThemselvesAfterFourteenDays() throws Exception {
        Browser alice = customer(newEmail());
        String number = open(alice, "OTHER");
        jdbc.sql("UPDATE support_ticket SET status = 'RESOLVED', resolved_at = now() - interval '15 days' WHERE ticket_number = :n")
                .param("n", number).update();
        assertThat(support.autoClose(SupportJob.AUTO_CLOSE_DAYS)).isGreaterThanOrEqualTo(1);
        JsonNode t = read(alice.perform(get("/api/v1/account/support/tickets/" + number)));
        assertThat(t.get("status").asString()).isEqualTo("CLOSED");
        assertThat(t.get("canReply").asBoolean()).isFalse();
        List<String> events = jdbc.sql("""
                        SELECT e.event FROM support_event e JOIN support_ticket t ON t.id = e.ticket_id
                        WHERE t.ticket_number = :n ORDER BY e.id""").param("n", number).query(String.class).list();
        assertThat(events).endsWith("AUTO_CLOSED");
    }

    /** I34: the same limit for support photos. */
    @Test
    void anAttachmentThatOpensIntoAHugePictureIsRefused() throws Exception {
        customer(newEmail()).perform(multipart("/api/v1/account/support/tickets").file(data(TICKET.formatted("OTHER")))
                        .file(new MockMultipartFile("files", "p.png", "image/png", TestImages.pngClaiming(6000, 5000))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("megapixels")));
    }

    /** I48: phones store upright photos sideways with a flag; they are turned and saved, not refused. */
    @Test
    void aPhonePhotoStoredSidewaysIsTurnedUpright() throws Exception {
        Browser alice = customer(newEmail());
        String number = open(alice, "OTHER", new MockMultipartFile("files", "phone.jpg", "image/jpeg",
                TestImages.jpegWithOrientation(80, 60, 6)));
        long attachment = read(alice.perform(get("/api/v1/account/support/tickets/" + number)))
                .get("messages").get(0).get("attachments").get(0).get("id").asLong();
        byte[] stored = alice.perform(get("/api/v1/account/support/tickets/" + number + "/attachments/" + attachment))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(stored));
        assertThat(image.getWidth()).isEqualTo(60);
        assertThat(image.getHeight()).isEqualTo(80);
        assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain("Exif");
    }

    /** I47: a message the staff member hasn't seen stops them closing the ticket over it. */
    @Test
    void aNewCustomerMessageStopsStaffClosingFromAnOldPage() throws Exception {
        Browser alice = customer(newEmail());
        String number = open(alice, "OTHER");
        alice.perform(multipart("/api/v1/account/support/tickets/" + number + "/messages").file(data("{\"message\":\"First\"}")))
                .andExpect(status().isOk());
        Browser agent = staff("STAFF");
        long version = read(agent.perform(get("/api/v1/admin/support/tickets/" + number))).get("version").asLong();
        alice.perform(multipart("/api/v1/account/support/tickets/" + number + "/messages")
                .file(data("{\"message\":\"Wait, there is more\"}"))).andExpect(status().isOk());
        agent.perform(put("/api/v1/admin/support/tickets/" + number).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESOLVED\",\"version\":%d}".formatted(version)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
    }

    @Test
    void aReplyOnAClosedTicketDoesNotInviteAnAnswer() throws Exception {
        String email = newEmail();
        String number = open(customer(email), "OTHER");
        jdbc.sql("UPDATE support_ticket SET status = 'CLOSED' WHERE ticket_number = :n").param("n", number).update();
        staff("ORDER_MANAGER").perform(multipart("/api/v1/admin/support/tickets/" + number + "/messages")
                .file(data("{\"message\":\"One last thing\",\"internal\":false}"))).andExpect(status().isOk());
        String text = jdbc.sql("SELECT body_text FROM outbox_message WHERE recipient = :e AND subject LIKE 'New reply on your ticket%'")
                .param("e", email).query(String.class).single();
        assertThat(text).contains("One last thing", "This ticket is closed").doesNotContain("Reply from your ticket page", "View and reply");
    }
}
