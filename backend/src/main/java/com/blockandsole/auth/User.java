package com.blockandsole.auth;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/** A person who can sign in: customer or staff. Not exposed outside this package. */
@Entity
@Table(name = "app_user")
class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(name = "first_name", nullable = false, length = 60)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 60)
    private String lastName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UserStatus status = UserStatus.ACTIVE;

    @Column(name = "email_verified_at")
    private Instant emailVerifiedAt;

    @Column(name = "failed_login_count", nullable = false)
    private int failedLoginCount;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "password_changed_at", nullable = false)
    private Instant passwordChangedAt;

    /** Why staff suspended (customer) or disabled (staff) the account. */
    @Column(name = "status_reason", length = 300)
    private String statusReason;

    @Column(name = "status_changed_at")
    private Instant statusChangedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** The store a staff member works at (role STAFF). */
    @Column(name = "assigned_location_id")
    private Long assignedLocationId;

    @Column(name = "invited_by")
    private Long invitedBy;

    /** Language for email and in-app messages: {@code en} or {@code fr} (D110). */
    @Column(nullable = false, length = 2)
    private String locale = "en";

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_role", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "role_code", length = 40)
    private Set<String> roles = new HashSet<>();

    @Version
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected User() {
    }

    User(String email, String passwordHash, String firstName, String lastName, Instant now) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.firstName = firstName;
        this.lastName = lastName;
        this.passwordChangedAt = now;
        this.createdAt = now;
        this.updatedAt = now;
    }

    boolean isLocked(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    /** Counts a wrong password. Returns {@code true} when this failure starts a lockout. */
    boolean recordFailedLogin(Instant now, int threshold, Duration lockout) {
        failedLoginCount++;
        updatedAt = now;
        if (failedLoginCount >= threshold) {
            failedLoginCount = 0;
            lockedUntil = now.plus(lockout);
            return true;
        }
        return false;
    }

    void recordLogin(Instant now) {
        failedLoginCount = 0;
        lockedUntil = null;
        lastLoginAt = now;
        updatedAt = now;
    }

    void changePassword(String newHash, Instant now) {
        passwordHash = newHash;
        passwordChangedAt = now;
        failedLoginCount = 0;
        lockedUntil = null;
        updatedAt = now;
    }

    /** Re-hashes with the current encoder settings without counting as a password change. */
    void upgradePasswordHash(String newHash) {
        passwordHash = newHash;
    }

    void markEmailVerified(Instant now) {
        if (emailVerifiedAt == null) {
            emailVerifiedAt = now;
            updatedAt = now;
        }
    }

    /** The new address was confirmed through a link sent to it. */
    void changeEmail(String newEmail, Instant now) {
        this.email = newEmail;
        markEmailVerified(now);
        updatedAt = now;
    }

    void rename(String firstName, String lastName, Instant now) {
        this.firstName = firstName;
        this.lastName = lastName;
        this.updatedAt = now;
    }

    /** A staff invitation: no usable password until the emailed link is opened. */
    static User invited(String email, String unusableHash, String firstName, String lastName, Long invitedBy, Instant now) {
        User user = new User(email, unusableHash, firstName, lastName, now);
        user.status = UserStatus.INVITED;
        user.invitedBy = invitedBy;
        user.statusChangedAt = now;
        return user;
    }

    /** The invited person chose a password: the account becomes usable (two-step set-up follows at sign-in). */
    void acceptInvitation(String newHash, Instant now) {
        changePassword(newHash, now);
        markEmailVerified(now);
        status = UserStatus.ACTIVE;
        statusChangedAt = now;
    }

    /**
     * The person deleted their account (D113): the row becomes an empty placeholder that no one can sign in to,
     * kept only so orders, refunds and history keep their links.
     */
    void anonymise(String unusableHash, Instant now) {
        email = "deleted-" + id + "@deleted.invalid";
        passwordHash = unusableHash;
        firstName = "";
        lastName = "";
        locale = "en";
        status = UserStatus.DELETED;
        statusReason = null;
        statusChangedAt = now;
        deletedAt = now;
        emailVerifiedAt = null;
        failedLoginCount = 0;
        lockedUntil = null;
        lastLoginAt = null;
        assignedLocationId = null;
        roles.clear();
        updatedAt = now;
    }

    void changeStatus(UserStatus newStatus, String reason, Instant now) {
        status = newStatus;
        statusReason = newStatus == UserStatus.ACTIVE ? null : reason;
        statusChangedAt = now;
        updatedAt = now;
    }

    void assignStore(Long locationId, Instant now) {
        assignedLocationId = locationId;
        updatedAt = now;
    }

    String statusReason() {
        return statusReason;
    }

    Instant statusChangedAt() {
        return statusChangedAt;
    }

    Long assignedLocationId() {
        return assignedLocationId;
    }

    Instant lastLoginAt() {
        return lastLoginAt;
    }

    Instant createdAt() {
        return createdAt;
    }

    long version() {
        return version;
    }

    void grantRole(String role, Instant now) {
        roles.add(role);
        updatedAt = now;
    }

    void revokeRole(String role, Instant now) {
        roles.remove(role);
        updatedAt = now;
    }

    Long id() {
        return id;
    }

    String email() {
        return email;
    }

    String passwordHash() {
        return passwordHash;
    }

    String firstName() {
        return firstName;
    }

    com.blockandsole.shared.i18n.Lang lang() {
        return com.blockandsole.shared.i18n.Lang.of(locale);
    }

    void changeLanguage(com.blockandsole.shared.i18n.Lang lang, Instant now) {
        this.locale = lang.code();
        this.updatedAt = now;
    }

    String lastName() {
        return lastName;
    }

    UserStatus status() {
        return status;
    }

    boolean emailVerified() {
        return emailVerifiedAt != null;
    }

    Set<String> roles() {
        return Set.copyOf(roles);
    }
}
