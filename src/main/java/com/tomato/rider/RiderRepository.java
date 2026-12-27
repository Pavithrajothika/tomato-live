package com.tomato.rider;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RiderRepository extends JpaRepository<Rider, UUID> {

    Optional<Rider> findByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Rider r WHERE r.id = :id")
    Optional<Rider> findByIdForUpdate(@Param("id") UUID id);

    List<Rider> findByIdIn(Collection<UUID> ids);

    /**
     * Atomically reserves one unit of rider carrying capacity inside PostgreSQL.
     * Returns 1 if capacity was reserved, or 0 if the rider is unavailable or already at capacity.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("""
            UPDATE Rider r
               SET r.currentLoad = r.currentLoad + 1,
                   r.updatedAt = CURRENT_TIMESTAMP
             WHERE r.id = :riderId
               AND r.available = true
               AND r.currentLoad < r.capacity
            """)
    int incrementLoadIfAvailable(@Param("riderId") UUID riderId);
}
