
package com.tomato.dispatch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "assignments")
public class Assignment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "rider_id", nullable = false, updatable = false)
    private UUID riderId;

    @Column(name = "offer_id", updatable = false)
    private UUID offerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private AssignmentStatus status;

    @Column(name = "assigned_at", nullable = false, updatable = false)
    private Instant assignedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected Assignment() {
    }

    public Assignment(UUID orderId, UUID riderId, UUID offerId) {
        this.orderId = orderId;
        this.riderId = riderId;
        this.offerId = offerId;
        this.status = AssignmentStatus.ACTIVE;
    }

    public void markCompleted(Instant now) {
        this.status = AssignmentStatus.COMPLETED;
        this.completedAt = now;
    }

    public void markCancelled(Instant now) {
        this.status = AssignmentStatus.CANCELLED;
        this.completedAt = now;
    }

    @PrePersist
    void onCreate() {
        this.assignedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public UUID getRiderId() {
        return riderId;
    }

    public UUID getOfferId() {
        return offerId;
    }

    public AssignmentStatus getStatus() {
        return status;
    }

    public Instant getAssignedAt() {
        return assignedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }
}
