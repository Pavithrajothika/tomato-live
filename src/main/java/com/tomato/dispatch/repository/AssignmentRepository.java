
package com.tomato.dispatch.repository;

import com.tomato.dispatch.entity.Assignment;
import com.tomato.dispatch.entity.AssignmentStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssignmentRepository extends JpaRepository<Assignment, UUID> {

    Optional<Assignment> findByOrderIdAndStatus(
            UUID orderId,
            AssignmentStatus status
    );

    List<Assignment> findAllByRiderIdAndStatus(
            UUID riderId,
            AssignmentStatus status
    );

    boolean existsByOrderIdAndStatus(
            UUID orderId,
            AssignmentStatus status
    );

    long countByRiderIdAndStatus(
            UUID riderId,
            AssignmentStatus status
    );
}
