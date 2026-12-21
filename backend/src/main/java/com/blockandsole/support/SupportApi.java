package com.blockandsole.support;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** What support tickets take in and give out (spec section 18, D94–D98). Text is plain text only (D69). */
public final class SupportApi {

    private SupportApi() {
    }

    static final String CATEGORIES = "ORDER|PAYMENT|SHIPPING|RETURNS|PRODUCT|ACCOUNT|OTHER";
    static final String STATUSES = "OPEN|WAITING_ON_CUSTOMER|WAITING_ON_US|RESOLVED|CLOSED";
    static final String PRIORITIES = "LOW|NORMAL|HIGH|URGENT";
    static final String PLAIN = "^[^<>]*$";
    static final String PLAIN_MESSAGE = "Use plain text without < or >.";
    static final String ORDER_NUMBER = "^\\s*([Bb][Ss]-[0-9A-Za-z]{8})?\\s*$";

    // --- customer and guest -----------------------------------------------------------------------

    /** A new ticket from an account. {@code storeId}: a listed store, when the question is about one. */
    public record NewTicket(
            @NotBlank(message = "Choose a topic.") @Pattern(regexp = CATEGORIES, message = "Choose a topic.") String category,
            @NotBlank(message = "Add a subject.") @Size(max = 150, message = "Use at most 150 characters.")
            @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String subject,
            @NotBlank(message = "Write your message.") @Size(max = 5000, message = "Use at most 5,000 characters.")
            @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String message,
            @Pattern(regexp = ORDER_NUMBER, message = "Enter an order number like BS-7K2M9QXA.") String orderNumber,
            Long storeId) {
    }

    /** The contact form. Signed-in customers leave name and email out: the ticket goes to their account. */
    public record ContactForm(
            @Size(max = 120, message = "Use at most 120 characters.") @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String name,
            @Email(message = "Enter a valid email address.") @Size(max = 254) String email,
            @NotBlank(message = "Choose a topic.") @Pattern(regexp = CATEGORIES, message = "Choose a topic.") String category,
            @NotBlank(message = "Add a subject.") @Size(max = 150, message = "Use at most 150 characters.")
            @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String subject,
            @NotBlank(message = "Write your message.") @Size(max = 5000, message = "Use at most 5,000 characters.")
            @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String message,
            @Pattern(regexp = ORDER_NUMBER, message = "Enter an order number like BS-7K2M9QXA.") String orderNumber,
            Long storeId) {

        NewTicket ticket() {
            return new NewTicket(category, subject, message, orderNumber, storeId);
        }
    }

    public record Reply(
            @NotBlank(message = "Write your message.") @Size(max = 5000, message = "Use at most 5,000 characters.")
            @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String message) {
    }

    /** {@code account}: the ticket went to the signed-in account (else a guest ticket answered by email). */
    public record ContactResult(String number, boolean account) {
    }

    /** A guest's reply, with the token from the emailed link. */
    public record GuestReply(@NotBlank @Size(max = 100) String token,
            @NotBlank(message = "Write your message.") @Size(max = 5000, message = "Use at most 5,000 characters.")
            @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String message) {
    }

    /** A guest opens a ticket with the token from the emailed link (D94). */
    public record GuestToken(@NotBlank @Size(max = 100) String token) {
    }

    public record AttachmentView(long id, String mediaType, int width, int height, int size) {
    }

    /** {@code author}: "You" for the customer, or the staff member's first name. */
    public record MessageView(long id, boolean fromStaff, String author, String message, Instant createdAt,
                              List<AttachmentView> attachments) {
    }

    public record TicketSummary(String number, String subject, String category, String status, Instant createdAt,
                                Instant lastMessageAt) {
    }

    public record TicketPage(List<TicketSummary> items, int page, int pageSize, long total) {
    }

    public record StoreRef(long id, String name, String city) {
    }

    /** A ticket as its owner sees it: internal notes and priority are never included. */
    public record TicketView(String number, String subject, String category, String status, String orderNumber,
                             StoreRef store, Instant createdAt, List<MessageView> messages, boolean canReply) {
    }

    /** What the contact form needs: the stores a question can be about. */
    public record ContactOptions(List<StoreRef> stores, int maxFiles, int maxFileMegabytes) {
    }

    // --- staff -----------------------------------------------------------------------------------

    public record StaffRef(long id, String name) {
    }

    public record AdminRow(String number, String subject, String category, String priority, String status,
                           String customerName, String email, boolean guest, StoreRef store, StaffRef assignee,
                           Instant createdAt, Instant lastMessageAt) {
    }

    public record AdminPage(List<AdminRow> items, int page, int pageSize, long total) {
    }

    /** Tickets in each status, for the tabs. */
    public record Counts(long open, long waitingOnUs, long waitingOnCustomer, long resolved, long closed) {
    }

    /** {@code internal}: a note only staff see. */
    public record AdminMessage(long id, boolean fromStaff, boolean internal, String author, String message,
                               Instant createdAt, List<AttachmentView> attachments) {
    }

    public record AdminEvent(String event, String from, String to, String by, Instant at) {
    }

    public record AdminView(String number, String subject, String category, String priority, String status,
                            String customerName, String email, boolean guest, Long customerId, String orderNumber,
                            StoreRef store, StaffRef assignee, Instant createdAt, Instant resolvedAt,
                            List<AdminMessage> messages, List<AdminEvent> history, List<StaffRef> staff,
                            List<StoreRef> stores, long version) {
    }

    public record StaffReply(
            @NotBlank(message = "Write a message.") @Size(max = 5000, message = "Use at most 5,000 characters.")
            @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String message,
            boolean internal) {
    }

    /**
     * A change to the ticket. Only fields that differ are applied. {@code assignedTo} 0 removes the assignee;
     * {@code storeId} 0 removes the store.
     */
    public record TicketUpdate(
            @Pattern(regexp = STATUSES, message = "Unknown status.") String status,
            @Pattern(regexp = PRIORITIES, message = "Unknown priority.") String priority,
            Long assignedTo,
            Long storeId,
            @NotNull Long version) {
    }
}
