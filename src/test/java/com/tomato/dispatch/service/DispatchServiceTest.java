
package com.tomato.dispatch.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.auth.security.AuthenticatedUser;
import com.tomato.common.exception.ConflictException;
import com.tomato.config.AppProperties;
import com.tomato.dispatch.dto.AcceptOfferResponse;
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
import com.tomato.order.state.PaymentStatus;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.NearbyRider;
import com.tomato.rider.Rider;
import com.tomato.rider.RiderLocationService;
import com.tomato.rider.RiderRepository;
import com.tomato.rider.RiderService;
import com.tomato.tracking.TrackingService;
import com.tomato.user.Role;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DispatchServiceTest {

    private static final Instant FIXED_NOW =
            Instant.ofEpochSecond(1_766_742_000L);

    @Mock private OrderRepository orderRepository;
    @Mock private RestaurantRepository restaurantRepository;
    @Mock private RiderRepository riderRepository;
    @Mock private RiderLocationService riderLocationService;
    @Mock private RiderOfferRepository offerRepository;
    @Mock private AssignmentRepository assignmentRepository;
    @Mock private OutboxEventRepository outboxEventRepository;

    private DispatchService dispatchService;

    @BeforeEach
    void setUp() {

        AppProperties properties = new AppProperties(
                new AppProperties.JwtProperties(
                        "jwt-secret-must-be-at-least-32-characters-long",
                        3600,
                        "tomato-live"
                ),
                new AppProperties.PaymentProperties("whsec_test", 300),
                new AppProperties.DispatchProperties(5.0, 30, 60, 5),
                null, null, null
        );

        // RiderService constructor requires three dependencies.
      // RiderService constructor requires four dependencies.
RiderService riderService = new RiderService(
        riderRepository,
        riderLocationService,
        Mockito.mock(TrackingService.class),
        assignmentRepository
);

        dispatchService = new DispatchService(
                orderRepository,
                restaurantRepository,
                riderRepository,
                riderLocationService,
                offerRepository,
                assignmentRepository,
                outboxEventRepository,
                riderService,
                new ObjectMapper(),
                properties,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void dispatchOrderSelectsNearestEligibleRiderAndSets30SecondExpiry() {

        UUID restaurantId = UUID.randomUUID();
        Order order = readyOrder(restaurantId);

        Restaurant restaurant = new Restaurant(
                UUID.randomUUID(), "Spice Hub", 10.7905, 78.7047
        );
        ReflectionTestUtils.setField(restaurant, "id", restaurantId);

        Rider fullRider = riderWithCapacity(2, 2, true);
        Rider alreadyOfferedRider = riderWithCapacity(2, 0, true);
        Rider eligibleNearestRider = riderWithCapacity(2, 1, true);
        Rider fartherRider = riderWithCapacity(2, 0, true);

        RiderOffer previousExpired = new RiderOffer(
                order.getId(),
                alreadyOfferedRider.getId(),
                FIXED_NOW.minusSeconds(5)
        );
        previousExpired.markExpired(FIXED_NOW);

        when(orderRepository.findByIdForUpdate(order.getId()))
                .thenReturn(Optional.of(order));

        when(assignmentRepository.existsByOrderIdAndStatus(
                order.getId(), AssignmentStatus.ACTIVE
        )).thenReturn(false);

        when(offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(
                eq(order.getId()),
                eq(OfferStatus.PENDING),
                eq(FIXED_NOW)
        )).thenReturn(false);

        when(restaurantRepository.findById(restaurantId))
                .thenReturn(Optional.of(restaurant));

        when(riderLocationService.findNearbyOnlineRiders(
                10.7905, 78.7047, 5.0
        )).thenReturn(List.of(
                new NearbyRider(alreadyOfferedRider.getId(), 0.2, 10.791, 78.705),
                new NearbyRider(fullRider.getId(), 0.4, 10.792, 78.706),
                new NearbyRider(eligibleNearestRider.getId(), 0.8, 10.793, 78.707),
                new NearbyRider(fartherRider.getId(), 1.5, 10.795, 78.709)
        ));

        when(offerRepository.findByOrderId(order.getId()))
                .thenReturn(List.of(previousExpired));

        when(riderRepository.findByIdIn(any()))
                .thenReturn(List.of(
                        fullRider,
                        eligibleNearestRider,
                        fartherRider
                ));

        when(offerRepository.saveAndFlush(any(RiderOffer.class)))
                .thenAnswer(inv -> {
                    RiderOffer offer = inv.getArgument(0);
                    ReflectionTestUtils.setField(
                            offer, "id", UUID.randomUUID()
                    );
                    return offer;
                });

        Optional<RiderOffer> created =
                dispatchService.dispatchOrder(order.getId());

        assertThat(created).isPresent();
        assertThat(created.get().getRiderId())
                .isEqualTo(eligibleNearestRider.getId());
        assertThat(created.get().getStatus())
                .isEqualTo(OfferStatus.PENDING);
        assertThat(created.get().getExpiresAt())
                .isEqualTo(FIXED_NOW.plusSeconds(30));
    }

    @Test
    void dispatchOrderIsIdempotentWhenPendingOfferAlreadyExists() {

        Order order = readyOrder(UUID.randomUUID());

        when(orderRepository.findByIdForUpdate(order.getId()))
                .thenReturn(Optional.of(order));

        when(assignmentRepository.existsByOrderIdAndStatus(
                order.getId(), AssignmentStatus.ACTIVE
        )).thenReturn(false);

        when(offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(
                eq(order.getId()),
                eq(OfferStatus.PENDING),
                eq(FIXED_NOW)
        )).thenReturn(true);

        Optional<RiderOffer> result =
                dispatchService.dispatchOrder(order.getId());

        assertThat(result).isEmpty();

        verify(riderLocationService, never())
                .findNearbyOnlineRiders(
                        anyDouble(), anyDouble(), anyDouble()
                );
    }

    @Test
    void acceptOfferRejectsExpiredOfferWith409() {

        Rider rider = riderWithCapacity(2, 0, true);
        Order order = readyOrder(UUID.randomUUID());

        RiderOffer expiredOffer = new RiderOffer(
                order.getId(),
                rider.getId(),
                FIXED_NOW.minusSeconds(1)
        );

        ReflectionTestUtils.setField(
                expiredOffer, "id", UUID.randomUUID()
        );

        when(riderRepository.findById(rider.getId()))
                .thenReturn(Optional.of(rider));

        when(offerRepository.findById(expiredOffer.getId()))
                .thenReturn(Optional.of(expiredOffer));

        when(orderRepository.findByIdForUpdate(order.getId()))
                .thenReturn(Optional.of(order));

        when(offerRepository.findByIdForUpdate(expiredOffer.getId()))
                .thenReturn(Optional.of(expiredOffer));

        AuthenticatedUser riderUser = new AuthenticatedUser(
                rider.getUserId(), "r@tomato.test", Role.RIDER
        );

        assertThatThrownBy(() ->
                dispatchService.acceptOffer(
                        riderUser,
                        rider.getId(),
                        expiredOffer.getId()
                )
        )
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("expired");

        verify(riderRepository, never())
                .incrementLoadIfAvailable(any());

        verify(assignmentRepository, never())
                .saveAndFlush(any());
    }

    @Test
    void twoRidersRacingForSameOrderOnlyOneWins() throws Exception {

        Order order = readyOrder(UUID.randomUUID());

        Rider riderA = riderWithCapacity(2, 0, true);
        Rider riderB = riderWithCapacity(2, 0, true);

        RiderOffer offerA = pendingOffer(order.getId(), riderA.getId());
        RiderOffer offerB = pendingOffer(order.getId(), riderB.getId());

        Object dbOrderLock = new Object();
        AtomicBoolean orderAssigned = new AtomicBoolean(false);

        when(riderRepository.findById(riderA.getId()))
                .thenReturn(Optional.of(riderA));

        when(riderRepository.findById(riderB.getId()))
                .thenReturn(Optional.of(riderB));

        when(offerRepository.findById(offerA.getId()))
                .thenReturn(Optional.of(offerA));

        when(offerRepository.findById(offerB.getId()))
                .thenReturn(Optional.of(offerB));

        when(offerRepository.findByIdForUpdate(offerA.getId()))
                .thenReturn(Optional.of(offerA));

        when(offerRepository.findByIdForUpdate(offerB.getId()))
                .thenReturn(Optional.of(offerB));

        when(orderRepository.findByIdForUpdate(order.getId()))
                .thenAnswer(inv -> Optional.of(order));

        when(assignmentRepository.existsByOrderIdAndStatus(
                order.getId(), AssignmentStatus.ACTIVE
        )).thenAnswer(inv -> orderAssigned.get());

        when(riderRepository.incrementLoadIfAvailable(any()))
                .thenReturn(1);

        when(assignmentRepository.saveAndFlush(any(Assignment.class)))
                .thenAnswer(inv -> {
                    Assignment assignment = inv.getArgument(0);

                    ReflectionTestUtils.setField(
                            assignment, "id", UUID.randomUUID()
                    );

                    orderAssigned.set(true);
                    return assignment;
                });

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(2);

        try {

            Future<Boolean> f1 = pool.submit(() -> runAccept(
                    ready,
                    start,
                    dbOrderLock,
                    new AuthenticatedUser(
                            riderA.getUserId(), "a@t.test", Role.RIDER
                    ),
                    riderA.getId(),
                    offerA.getId()
            ));

            Future<Boolean> f2 = pool.submit(() -> runAccept(
                    ready,
                    start,
                    dbOrderLock,
                    new AuthenticatedUser(
                            riderB.getUserId(), "b@t.test", Role.RIDER
                    ),
                    riderB.getId(),
                    offerB.getId()
            ));

            ready.await();
            start.countDown();

            int wins = (f1.get() ? 1 : 0) + (f2.get() ? 1 : 0);

            assertThat(wins).isEqualTo(1);
            assertThat(order.getAssignedRiderId()).isNotNull();

        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void oneRiderAcceptingTwoOffersBeyondCapacityOnlyOneWins()
            throws Exception {

        Rider rider = riderWithCapacity(1, 0, true);

        Order order1 = readyOrder(UUID.randomUUID());
        Order order2 = readyOrder(UUID.randomUUID());

        RiderOffer offer1 = pendingOffer(order1.getId(), rider.getId());
        RiderOffer offer2 = pendingOffer(order2.getId(), rider.getId());

        AtomicInteger dbLoad = new AtomicInteger(0);
        int dbCapacity = 1;

        when(riderRepository.findById(rider.getId()))
                .thenReturn(Optional.of(rider));

        when(offerRepository.findById(offer1.getId()))
                .thenReturn(Optional.of(offer1));

        when(offerRepository.findById(offer2.getId()))
                .thenReturn(Optional.of(offer2));

        when(offerRepository.findByIdForUpdate(offer1.getId()))
                .thenReturn(Optional.of(offer1));

        when(offerRepository.findByIdForUpdate(offer2.getId()))
                .thenReturn(Optional.of(offer2));

        when(orderRepository.findByIdForUpdate(order1.getId()))
                .thenReturn(Optional.of(order1));

        when(orderRepository.findByIdForUpdate(order2.getId()))
                .thenReturn(Optional.of(order2));

        when(assignmentRepository.existsByOrderIdAndStatus(
                any(), eq(AssignmentStatus.ACTIVE)
        )).thenReturn(false);

        when(riderRepository.incrementLoadIfAvailable(rider.getId()))
                .thenAnswer(inv -> {

                    while (true) {

                        int current = dbLoad.get();

                        if (current >= dbCapacity) {
                            return 0;
                        }

                        if (dbLoad.compareAndSet(
                                current, current + 1
                        )) {
                            return 1;
                        }
                    }
                });

        when(assignmentRepository.saveAndFlush(any(Assignment.class)))
                .thenAnswer(inv -> {

                    Assignment assignment = inv.getArgument(0);

                    ReflectionTestUtils.setField(
                            assignment, "id", UUID.randomUUID()
                    );

                    return assignment;
                });

        AuthenticatedUser riderUser = new AuthenticatedUser(
                rider.getUserId(), "r@t.test", Role.RIDER
        );

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(2);

        try {

            Future<Boolean> f1 = pool.submit(() ->
                    runAcceptConcurrent(
                            ready, start, riderUser,
                            rider.getId(), offer1.getId()
                    )
            );

            Future<Boolean> f2 = pool.submit(() ->
                    runAcceptConcurrent(
                            ready, start, riderUser,
                            rider.getId(), offer2.getId()
                    )
            );

            ready.await();
            start.countDown();

            int wins = (f1.get() ? 1 : 0) + (f2.get() ? 1 : 0);

            assertThat(wins).isEqualTo(1);
            assertThat(dbLoad.get()).isEqualTo(1);

        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void expireOverdueOffersMarksExpiredAndQueuesRedispatchOutboxEvent() {

        Order order = readyOrder(UUID.randomUUID());

        RiderOffer overdue = new RiderOffer(
                order.getId(),
                UUID.randomUUID(),
                FIXED_NOW.minusSeconds(2)
        );

        ReflectionTestUtils.setField(
                overdue, "id", UUID.randomUUID()
        );

        when(offerRepository.findByStatusAndExpiresAtLessThanEqual(
                OfferStatus.PENDING, FIXED_NOW
        )).thenReturn(List.of(overdue));

        when(orderRepository.findById(order.getId()))
                .thenReturn(Optional.of(order));

        when(assignmentRepository.existsByOrderIdAndStatus(
                order.getId(), AssignmentStatus.ACTIVE
        )).thenReturn(false);

        int count = dispatchService.expireOverdueOffers();

        assertThat(count).isEqualTo(1);
        assertThat(overdue.getStatus()).isEqualTo(OfferStatus.EXPIRED);

        ArgumentCaptor<OutboxEvent> outboxCaptor =
                ArgumentCaptor.forClass(OutboxEvent.class);

        verify(outboxEventRepository).save(outboxCaptor.capture());

        assertThat(outboxCaptor.getValue().getEventType())
                .isEqualTo(OrderService.OUTBOX_EVENT_ORDER_READY);

        assertThat(outboxCaptor.getValue().getAggregateId())
                .isEqualTo(order.getId());
    }

    private boolean runAccept(
            CountDownLatch ready,
            CountDownLatch start,
            Object lock,
            AuthenticatedUser user,
            UUID riderId,
            UUID offerId
    ) throws Exception {

        ready.countDown();
        start.await();

        synchronized (lock) {

            try {

                AcceptOfferResponse resp =
                        dispatchService.acceptOffer(
                                user, riderId, offerId
                        );

                return resp != null;

            } catch (ConflictException ex) {
                return false;
            }
        }
    }

    private boolean runAcceptConcurrent(
            CountDownLatch ready,
            CountDownLatch start,
            AuthenticatedUser user,
            UUID riderId,
            UUID offerId
    ) throws Exception {

        ready.countDown();
        start.await();

        try {

            AcceptOfferResponse resp =
                    dispatchService.acceptOffer(
                            user, riderId, offerId
                    );

            return resp != null;

        } catch (ConflictException ex) {
            return false;
        }
    }

    private Order readyOrder(UUID restaurantId) {

        Order order = new Order(UUID.randomUUID(), restaurantId);

        ReflectionTestUtils.setField(
                order, "id", UUID.randomUUID()
        );

        order.updatePaymentStatus(PaymentStatus.SUCCEEDED);
        order.updateStatus(OrderStatus.READY, null);

        return order;
    }

    private Rider riderWithCapacity(
            int capacity,
            int currentLoad,
            boolean available
    ) {

        Rider rider = new Rider(UUID.randomUUID(), capacity);

        ReflectionTestUtils.setField(
                rider, "id", UUID.randomUUID()
        );

        ReflectionTestUtils.setField(
                rider, "currentLoad", currentLoad
        );

        rider.setAvailable(available);

        return rider;
    }

    private RiderOffer pendingOffer(UUID orderId, UUID riderId) {

        RiderOffer offer = new RiderOffer(
                orderId, riderId, FIXED_NOW.plusSeconds(30)
        );

        ReflectionTestUtils.setField(
                offer, "id", UUID.randomUUID()
        );

        return offer;
    }
}
