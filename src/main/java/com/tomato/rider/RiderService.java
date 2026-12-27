
package com.tomato.rider;

import com.tomato.auth.security.AuthenticatedUser;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.tracking.TrackingService;
import com.tomato.user.Role;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.tomato.dispatch.entity.AssignmentStatus;
import com.tomato.dispatch.repository.AssignmentRepository;
import java.util.UUID;

@Service
public class RiderService {

    private final RiderRepository riderRepository;
    private final RiderLocationService locationService;
    private final TrackingService trackingService;
    private final AssignmentRepository assignmentRepository;

    public RiderService(
        RiderRepository riderRepository,
        RiderLocationService locationService,
        TrackingService trackingService,
        AssignmentRepository assignmentRepository) {

    this.riderRepository = riderRepository;
    this.locationService = locationService;
    this.trackingService = trackingService;
    this.assignmentRepository = assignmentRepository;
}

    @Transactional
    public RiderProfileResponse createProfile(RiderCreateRequest request) {
        if (riderRepository.findByUserId(request.userId()).isPresent()) {
            throw new IllegalArgumentException("Rider profile already exists");
        }

        Rider rider = new Rider(request.userId(), request.capacity());
        Rider savedRider = riderRepository.save(rider);

        return new RiderProfileResponse(
                savedRider.getId(),
                savedRider.getUserId(),
                savedRider.isAvailable(),
                savedRider.getCapacity(),
                savedRider.getCurrentLoad(),
                false
        );
    }

   
    
@Transactional
public RiderLocationResponse updateLocation(
        AuthenticatedUser actor,
        UUID riderId,
        RiderLocationRequest request) {

    Rider rider = requireAuthorizedRider(actor, riderId);

    RiderLocationResponse location = locationService.updateLocation(
            rider.getId(), request.lat(), request.lng());

    assignmentRepository.findAllByRiderIdAndStatus(
            rider.getId(), AssignmentStatus.ACTIVE
    ).forEach(assignment ->
            trackingService.publishLocation(
                    assignment.getOrderId(), location
            )
    );

    return location;
}

    @Transactional(readOnly = true)
    public RiderProfileResponse getProfile(
            AuthenticatedUser actor, UUID riderId) {

        Rider rider = requireAuthorizedRider(actor, riderId);
        boolean online = locationService.isOnline(rider.getId());

        return new RiderProfileResponse(
                rider.getId(),
                rider.getUserId(),
                rider.isAvailable(),
                rider.getCapacity(),
                rider.getCurrentLoad(),
                online
        );
    }

    public Rider requireAuthorizedRider(
            AuthenticatedUser actor, UUID riderId) {

        Rider rider = riderRepository.findById(riderId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Rider not found"));

        boolean allowed = actor.role() == Role.ADMIN
                || (actor.role() == Role.RIDER
                && rider.getUserId().equals(actor.id()));

        if (!allowed) {
            throw new ForbiddenException(
                    "You do not have permission to access or update this rider");
        }

        return rider;
    }
}
