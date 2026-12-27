package com.tomato.dispatch.repository;

import com.tomato.dispatch.entity.OfferStatus;
import com.tomato.dispatch.entity.RiderOffer;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RiderOfferRepository extends JpaRepository<RiderOffer, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM RiderOffer o WHERE o.id = :id")
    Optional<RiderOffer> findByIdForUpdate(@Param("id") UUID id);

    List<RiderOffer> findByRiderIdAndStatusAndExpiresAtAfterOrderByCreatedAtAsc(
            UUID riderId, OfferStatus status, Instant now);

    List<RiderOffer> findByOrderId(UUID orderId);

    List<RiderOffer> findByStatusAndExpiresAtLessThanEqual(OfferStatus status, Instant now);

    boolean existsByOrderIdAndStatusAndExpiresAtAfter(UUID orderId, OfferStatus status, Instant now);
}
