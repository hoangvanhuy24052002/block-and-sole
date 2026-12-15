package com.blockandsole.customer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/** A saved Canadian address. Always read together with its owner's id. */
@Entity
@Table(name = "user_address")
class Address {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "first_name", nullable = false, length = 60)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 60)
    private String lastName;

    @Column(length = 100)
    private String company;

    @Column(nullable = false, length = 120)
    private String line1;

    @Column(length = 120)
    private String line2;

    @Column(nullable = false, length = 80)
    private String city;

    @Column(nullable = false, length = 2)
    private String province;

    @Column(name = "postal_code", nullable = false, length = 7)
    private String postalCode;

    @Column(nullable = false, length = 2)
    private String country = "CA";

    @Column(length = 20)
    private String phone;

    @Column(name = "is_default", nullable = false)
    private boolean defaultAddress;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Address() {
    }

    Address(long userId, Instant now) {
        this.userId = userId;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void apply(AddressValues v, Instant now) {
        this.firstName = v.firstName();
        this.lastName = v.lastName();
        this.company = v.company();
        this.line1 = v.line1();
        this.line2 = v.line2();
        this.city = v.city();
        this.province = v.province();
        this.postalCode = v.postalCode();
        this.phone = v.phone();
        this.updatedAt = now;
    }

    void setDefault(boolean value, Instant now) {
        this.defaultAddress = value;
        this.updatedAt = now;
    }

    Long id() { return id; }
    String firstName() { return firstName; }
    String lastName() { return lastName; }
    String company() { return company; }
    String line1() { return line1; }
    String line2() { return line2; }
    String city() { return city; }
    String province() { return province; }
    String postalCode() { return postalCode; }
    String country() { return country; }
    String phone() { return phone; }
    boolean isDefault() { return defaultAddress; }
    Instant createdAt() { return createdAt; }
}
