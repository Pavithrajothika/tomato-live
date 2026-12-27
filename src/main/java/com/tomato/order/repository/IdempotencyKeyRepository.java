package com.tomato.order.repository;

import com.tomato.order.entity.IdempotencyKeyRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKeyRecord, UUID> {

    Optional<IdempotencyKeyRecord> findByIdempotencyKeyAndCustomerId(String idempotencyKey, UUID customerId);
}
