package com.tomato.dispatch.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.auth.security.AuthenticatedUser;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.config.AppProperties;
import com.tomato.dispatch.dto.AcceptOfferResponse;
import com.tomato.dispatch.dto.RiderOfferItem;
import com.tomato.dispatch.dto.RiderOffersResponse;
import com.tomato.dispatch.entity.Assignment;
import com.tomato.dispatch.entity.AssignmentStatus;
import com.tomato.dispatch.entity.OfferStatus;
import com.tomato.dispatch.entity.RiderOffer;
import com.tomato.dispatch.repository.AssignmentRepository;
import com.tomato.dispatch.repository.RiderOfferRepository;
import com.tomato.order.entity.Order;
import com.tomato.order.entity.OutboxEvent;
import com.tomato.order.repository.OrderRepository;
import com.tomato.order.repository.OutboxEventRepository;
import com.tomato.order.service.OrderService;
import com.tomato.order.state.OrderStatus;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.NearbyRider;
import com.tomato.rider.Rider;
import com.tomato.rider.RiderLocationService;
import com.tomato.rider.RiderRepository;
import com.tomato.rider.RiderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Core asynchronous dispatch and concurrency-safe rider assignment service.
 *
 * <p>Race-condition guarantees:
 * <ul>
 *   <li><b>Single pending offer per order:</b> Order row is locked via SELECT FOR UPDATE during dispatch,
 *       backed by partial unique index {@code uk_rider_offers_pending_order}.</li>
 *   <li><b>No double assignment:</b> {@link #acceptOffer} always locks {@code Order -> RiderOffer} first,
 *       verifies no active assignment exists, and relies on partial unique index
 *       {@code uk_assignments_active_order} as a hard PostgreSQL backstop.</li>
 *   <li><b>No capacity overflow:</b> Capacity is reserved atomically via conditional SQL UPDATE
 *       ({@code RiderRepository.incrementLoadIfAvailable}), backed by
 *       {@code CHECK (current_load <= capacity)}.</li>
 *   <li><b>Expired offers rejected:</b> Expiry is checked inside the acceptance transaction and returns
 *       HTTP 409 Conflict.</li>
 * </ul>
 */
@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;
    private final RiderLocationService riderLocationService;
    private final RiderOfferRepository offerRepository;
    private final AssignmentRepository assignmentRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final RiderService riderService;
    private final ObjectMapper objectMapper;
    private final AppProperties.DispatchProperties dispatchProperties;
    private final Clock clock;

    @Autowired
    public DispatchService(OrderRepository orderRepository,
                           RestaurantRepository restaurantRepository,
                           RiderRepository riderRepository,
                           RiderLocationService riderLocationService,
                           RiderOfferRepository offerRepository,
                           AssignmentRepository assignmentRepository,
                           OutboxEventRepository outboxEventRepository,
                           RiderService riderService,
                           ObjectMapper objectMapper,
                           AppProperties properties) {
        this(orderRepository, restaurantRepository, riderRepository, riderLocationService,
                offerRepository, assignmentRepository, outboxEventRepository,
                riderService, objectMapper, properties, Clock.systemUTC());
    }

    public DispatchService(OrderRepository orderRepository,
                           RestaurantRepository restaurantRepository,
                           RiderRepository riderRepository,
                           RiderLocationService riderLocationService,
                           RiderOfferRepository offerRepository,
                           AssignmentRepository assignmentRepository,
                           OutboxEventRepository outboxEventRepository,
                           RiderService riderService,
                           ObjectMapper objectMapper,
                           AppProperties properties,
                           Clock clock) {
        this.orderRepository = orderRepository;
        this.restaurantRepository = restaurantRepository;
        this.riderRepository = riderRepository;
        this.riderLocationService = riderLocationService;
        this.offerRepository = offerRepository;
        this.assignmentRepository = assignmentRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.riderService = riderService;
        this.objectMapper = objectMapper;
        this.dispatchProperties = properties.dispatch();
        this.clock = clock;
    }

    /**
     * Attempts to create one PENDING offer for the nearest eligible online rider with remaining capacity.
     * Safe under duplicate RabbitMQ deliveries and concurrent dispatch workers.
     */
    @Transactional
    public Optional<RiderOffer> dispatchOrder(UUID orderId) {
        Instant now = clock.instant();

        // Serialize concurrent dispatch attempts for the same order.
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null) {
            log.warn("Dispatch skipped: order id={} not found", orderId);
            return Optional.empty();
        }
        if (order.getStatus() != OrderStatus.READY || order.getAssignedRiderId() != null) {
            log.debug("Dispatch skipped: order id={} status={} assignedRider={}",
                    orderId, order.getStatus(), order.getAssignedRiderId());
            return Optional.empty();
        }
        if (assignmentRepository.existsByOrderIdAndStatus(orderId, AssignmentStatus.ACTIVE)) {
            log.debug("Dispatch skipped: order id={} already has an ACTIVE assignment", orderId);
            return Optional.empty();
        }
        if (offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(orderId, OfferStatus.PENDING, now)) {
            log.debug("Dispatch skipped: order id={} already has an active PENDING offer", orderId);
            return Optional.empty();
        }

        Restaurant restaurant = restaurantRepository.findById(order.getRestaurantId()).orElse(null);
        if (restaurant == null) {
            log.warn("Dispatch skipped: restaurant id={} for order id={} not found",
                    order.getRestaurantId(), orderId);
            return Optional.empty();
        }

        List<NearbyRider> nearbyOnline = riderLocationService.findNearbyOnlineRiders(
                restaurant.getLatitude(),
                restaurant.getLongitude(),
                dispatchProperties.searchRadiusKm()
        );
        if (nearbyOnline.isEmpty()) {
            log.info("No online riders within {} km for order id={}", dispatchProperties.searchRadiusKm(), orderId);
            return Optional.empty();
        }

       Set<UUID> alreadyOfferedIds = offerRepository.findByOrderId(orderId).stream()
        .filter(offer -> offer.getStatus() == OfferStatus.PENDING
                || offer.getStatus() == OfferStatus.ACCEPTED)
        .map(RiderOffer::getRiderId)
        .collect(Collectors.toSet());

        List<UUID> candidateIds = nearbyOnline.stream()
                .map(NearbyRider::riderId)
                .filter(id -> !alreadyOfferedIds.contains(id))
                .toList();
        if (candidateIds.isEmpty()) {
            log.info("All nearby online riders were already offered order id={}", orderId);
            return Optional.empty();
        }

        Map<UUID, Rider> ridersById = riderRepository.findByIdIn(candidateIds).stream()
                .collect(Collectors.toMap(Rider::getId, Function.identity()));

        // Preserve nearest-first order returned by Redis GEO.
        Rider selectedRider = null;
        for (UUID candidateId : candidateIds) {
            Rider rider = ridersById.get(candidateId);
            if (rider != null && rider.hasRemainingCapacity()) {
                selectedRider = rider;
                break;
            }
        }
        if (selectedRider == null) {
            log.info("No eligible rider with remaining capacity for order id={}", orderId);
            return Optional.empty();
        }

        Instant expiresAt = now.plusSeconds(dispatchProperties.offerTtlSeconds());
        try {
            RiderOffer offer = offerRepository.saveAndFlush(new RiderOffer(orderId, selectedRider.getId(), expiresAt));
            log.info("Created dispatch offer id={} for order id={} rider id={} expiresAt={}",
                    offer.getId(), orderId, selectedRider.getId(), expiresAt);
            return Optional.of(offer);
        } catch (DataIntegrityViolationException ex) {
            log.debug("Duplicate offer prevented by database constraint for order id={} rider id={}",
                    orderId, selectedRider.getId());
            return Optional.empty();
        }
    }

    @Transactional(readOnly = true)
    public RiderOffersResponse getPendingOffers(AuthenticatedUser actor, UUID riderId) {
        Rider rider = riderService.requireAuthorizedRider(actor, riderId);
        Instant now = clock.instant();
        List<RiderOfferItem> items = offerRepository
                .findByRiderIdAndStatusAndExpiresAtAfterOrderByCreatedAtAsc(rider.getId(), OfferStatus.PENDING, now)
                .stream()
                .map(offer -> new RiderOfferItem(offer.getId().toString(), offer.getOrderId().toString()))
                .toList();
        return new RiderOffersResponse(items);
    }

    @Transactional
    public AcceptOfferResponse acceptOffer(AuthenticatedUser actor, UUID riderId, UUID offerId) {
        Rider authorizedRider = riderService.requireAuthorizedRider(actor, riderId);
        Instant now = clock.instant();

        // Read offer initially only to resolve orderId so lock order is always Order -> RiderOffer.
        RiderOffer offerLookup = offerRepository.findById(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Offer not found"));
        if (!offerLookup.getRiderId().equals(authorizedRider.getId())) {
            throw new ForbiddenException("Offer does not belong to this rider");
        }

        // 1. Lock the order row first: serializes two riders racing on different offers for the same order.
        Order order = orderRepository.findByIdForUpdate(offerLookup.getOrderId())
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

        // 2. Lock the offer row and validate status & expiry strictly inside the transaction.
        RiderOffer offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Offer not found"));
        if (!offer.getRiderId().equals(authorizedRider.getId())) {
            throw new ForbiddenException("Offer does not belong to this rider");
        }
        if (offer.getStatus() != OfferStatus.PENDING) {
            throw new ConflictException("Offer is no longer pending (status: " + offer.getStatus() + ")");
        }
        if (offer.isExpired(now)) {
            throw new ConflictException("Offer has expired");
        }

        // 3. Verify the order is still READY and unassigned.
        if (order.getStatus() != OrderStatus.READY) {
            throw new ConflictException("Order is not ready for assignment (status: " + order.getStatus() + ")");
        }
        if (order.getAssignedRiderId() != null
                || assignmentRepository.existsByOrderIdAndStatus(order.getId(), AssignmentStatus.ACTIVE)) {
            throw new ConflictException("Order has already been assigned to another rider");
        }

        // 4. Atomically reserve rider capacity in PostgreSQL (prevents capacity overflow under parallel accepts).
        int updatedRows = riderRepository.incrementLoadIfAvailable(authorizedRider.getId());
        if (updatedRows != 1) {
            throw new ConflictException("Rider is unavailable or has reached maximum carrying capacity");
        }

        // 5. Commit offer acceptance, active assignment (backed by unique index), and order assignment.
        offer.markAccepted(now);
        offerRepository.save(offer);

        Assignment assignment;
        try {
            assignment = assignmentRepository.saveAndFlush(
                    new Assignment(order.getId(), authorizedRider.getId(), offer.getId()));
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException("Order has already been assigned to another rider");
        }

        // Keep orders.assigned_rider_id aligned with the rider's user_id so existing OrderService ownership checks work.
        order.assignRider(authorizedRider.getUserId());
        orderRepository.save(order);

        log.info("Assigned order id={} to rider id={} (user={}) via offer id={} assignment id={}",
                order.getId(), authorizedRider.getId(), authorizedRider.getUserId(), offer.getId(), assignment.getId());

        return new AcceptOfferResponse(
                assignment.getId(),
                offer.getId(),
                order.getId(),
                authorizedRider.getId(),
                assignment.getStatus().name()
        );
    }

    /**
     * Marks overdue PENDING offers as EXPIRED and enqueues a new outbox event so the next
     * closest eligible rider is offered the order asynchronously via RabbitMQ.
     */
    @Transactional
    public int expireOverdueOffers() {
        Instant now = clock.instant();
        List<RiderOffer> overdueOffers = offerRepository
                .findByStatusAndExpiresAtLessThanEqual(OfferStatus.PENDING, now);

        int expiredCount = 0;
        for (RiderOffer offer : overdueOffers) {
            offer.markExpired(now);
            offerRepository.save(offer);
            expiredCount++;

            Order order = orderRepository.findById(offer.getOrderId()).orElse(null);
            if (order != null
                    && order.getStatus() == OrderStatus.READY
                    && order.getAssignedRiderId() == null
                    && !assignmentRepository.existsByOrderIdAndStatus(order.getId(), AssignmentStatus.ACTIVE)) {
                enqueueRedispatchOutboxEvent(order, now);
            }
        }
        if (expiredCount > 0) {
            log.info("Expired {} overdue dispatch offer(s) and queued eligible re-dispatch events", expiredCount);
        }
        return expiredCount;
    }

    private void enqueueRedispatchOutboxEvent(Order order, Instant now) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("order_id", order.getId().toString());
        payload.put("restaurant_id", order.getRestaurantId().toString());
        payload.put("customer_id", order.getCustomerId().toString());
        payload.put("status", order.getStatus().name());
        payload.put("occurred_at", now.toString());

        try {
            String json = objectMapper.writeValueAsString(payload);
            outboxEventRepository.save(new OutboxEvent(
                    OrderService.OUTBOX_AGGREGATE_ORDER,
                    order.getId(),
                    OrderService.OUTBOX_EVENT_ORDER_READY,
                    json
            ));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize re-dispatch outbox event", ex);
        }
    }
}
