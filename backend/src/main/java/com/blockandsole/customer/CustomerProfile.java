package com.blockandsole.customer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;

/** Customer-only details; the name and email live on the account (auth feature). */
@Entity
@Table(name = "customer_profile")
class CustomerProfile {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(length = 20)
    private String phone;

    @Column(name = "birth_date")
    private LocalDate birthDate;

    @Column(name = "preferred_language", nullable = false, length = 2)
    private String preferredLanguage = "en";

    @Version
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CustomerProfile() {
    }

    CustomerProfile(long userId, Instant now) {
        this.userId = userId;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void update(String phone, LocalDate birthDate, Instant now) {
        this.phone = phone;
        this.birthDate = birthDate;
        this.updatedAt = now;
    }

    String phone() {
        return phone;
    }

    LocalDate birthDate() {
        return birthDate;
    }
}
