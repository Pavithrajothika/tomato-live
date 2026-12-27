package com.tomato.rider;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "riders",
        uniqueConstraints = @UniqueConstraint(name = "uk_riders_user_id", columnNames = "user_id")
)
public class Rider {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "available", nullable = false)
    private boolean available = true;

    @Column(name = "capacity", nullable = false)
    private int capacity;

    @Column(name = "current_load", nullable = false)
    private int currentLoad = 0;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Rider() {
    }

    public Rider(UUID userId, int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Rider capacity must be positive");
        }
        this.userId = userId;
        this.capacity = capacity;
        this.available = true;
        this.currentLoad = 0;
    }

    public boolean hasRemainingCapacity() {
        return available && currentLoad < capacity;
    }

    public void reserveLoad() {
        if (currentLoad >= capacity) {
            throw new IllegalStateException("Rider capacity exceeded");
        }
        this.currentLoad++;
    }

    public void releaseLoad() {
        if (this.currentLoad > 0) {
            this.currentLoad--;
        }
    }

    public void setAvailable(boolean available) {
        this.available = available;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public boolean isAvailable() {
        return available;
    }

    public int getCapacity() {
        return capacity;
    }

    public int getCurrentLoad() {
        return currentLoad;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
