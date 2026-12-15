package com.blockandsole.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/** One store setting. Not exposed outside this package; the API returns DTOs. */
@Entity
@Table(name = "setting")
class Setting {

    @Id
    @Column(name = "setting_key", length = 100)
    private String key;

    @Column(nullable = false)
    private String value;

    @Column(nullable = false, length = 500)
    private String description;

    @Column(name = "is_public", nullable = false)
    private boolean publicValue;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Setting() {
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    String getKey() {
        return key;
    }

    String getValue() {
        return value;
    }

    boolean isPublicValue() {
        return publicValue;
    }
}
