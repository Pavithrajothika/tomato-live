
package com.tomato.rider;

import com.tomato.auth.security.AuthenticatedUser;
import com.tomato.auth.security.CurrentUserProvider;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.response.ApiErrorResponse;
import com.tomato.dispatch.dto.AcceptOfferResponse;
import com.tomato.dispatch.dto.RiderOffersResponse;
import com.tomato.dispatch.service.DispatchService;
import com.tomato.user.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
@Tag(name = "Riders & Dispatch",
        description = "Rider profiles, Redis GEO location updates, and dispatch offers")
public class RiderController {

    private final RiderService riderService;
    private final DispatchService dispatchService;
    private final CurrentUserProvider currentUserProvider;

    public RiderController(RiderService riderService,
                           DispatchService dispatchService,
                           CurrentUserProvider currentUserProvider) {
        this.riderService = riderService;
        this.dispatchService = dispatchService;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping
    @Operation(summary = "Create a rider profile (ADMIN only)")
    public ResponseEntity<RiderProfileResponse> createProfile(
            @Valid @RequestBody RiderCreateRequest request) {

        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();

        if (currentUser.role() != Role.ADMIN) {
            throw new ForbiddenException("Only ADMIN can create rider profiles");
        }

        return ResponseEntity.status(201)
                .body(riderService.createProfile(request));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get rider profile and live online status")
    public ResponseEntity<RiderProfileResponse> getProfile(@PathVariable UUID id) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        return ResponseEntity.ok(riderService.getProfile(currentUser, id));
    }

    @PostMapping("/{id}/location")
    @Operation(summary = "Update rider GPS location in Redis GEO")
    public ResponseEntity<RiderLocationResponse> updateLocation(
            @PathVariable UUID id,
            @Valid @RequestBody RiderLocationRequest request) {

        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        return ResponseEntity.ok(
                riderService.updateLocation(currentUser, id, request));
    }

    @GetMapping("/{id}/offers")
    @Operation(summary = "List pending dispatch offers for a rider")
    public ResponseEntity<RiderOffersResponse> getOffers(@PathVariable UUID id) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        return ResponseEntity.ok(dispatchService.getPendingOffers(currentUser, id));
    }

    @PostMapping("/{id}/offers/{offerId}/accept")
    @Operation(summary = "Accept a pending dispatch offer")
    public ResponseEntity<AcceptOfferResponse> acceptOffer(
            @PathVariable UUID id,
            @PathVariable UUID offerId) {

        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        return ResponseEntity.ok(
                dispatchService.acceptOffer(currentUser, id, offerId));
    }
}
