package com.tomato.rider;

import com.tomato.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.GeoOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RiderLocationServiceTest {

    private static final Instant FIXED_NOW = Instant.ofEpochSecond(1_766_742_000L);

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private GeoOperations<String, String> geoOperations;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private RiderLocationService locationService;

    @BeforeEach
    void setUp() {
        AppProperties properties = new AppProperties(
                new AppProperties.JwtProperties("jwt-secret-must-be-at-least-32-characters-long", 3600, "tomato-live"),
                new AppProperties.PaymentProperties("whsec_test", 300),
                new AppProperties.DispatchProperties(5.0, 30, 60, 5),
                null, null, null
        );
        locationService = new RiderLocationService(redisTemplate, properties, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    void updateLocationWritesGeoPointAnd60SecondHeartbeatTtl() {
        UUID riderId = UUID.randomUUID();
        when(redisTemplate.opsForGeo()).thenReturn(geoOperations);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        RiderLocationResponse response = locationService.updateLocation(riderId, 10.7905, 78.7047);

        ArgumentCaptor<Point> pointCaptor = ArgumentCaptor.forClass(Point.class);
        verify(geoOperations).add(eq(RiderLocationService.GEO_KEY), pointCaptor.capture(), eq(riderId.toString()));
        // Redis Point order is (lng, lat)
        assertThat(pointCaptor.getValue().getX()).isEqualTo(78.7047);
        assertThat(pointCaptor.getValue().getY()).isEqualTo(10.7905);

        verify(valueOperations).set(
                RiderLocationService.LAST_SEEN_PREFIX + riderId,
                String.valueOf(FIXED_NOW.getEpochSecond()),
                Duration.ofSeconds(60)
        );
        assertThat(response.lat()).isEqualTo(10.7905);
        assertThat(response.lng()).isEqualTo(78.7047);
    }

    @Test
    void findNearbyOnlineRidersExcludesOfflineAndStaleRiders() {
        UUID onlineRider = UUID.randomUUID();
        UUID missingHeartbeatRider = UUID.randomUUID();
        UUID staleRider = UUID.randomUUID();

        when(redisTemplate.opsForGeo()).thenReturn(geoOperations);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        GeoResults<RedisGeoCommands.GeoLocation<String>> geoResults = new GeoResults<>(List.of(
                new GeoResult<>(
                        new RedisGeoCommands.GeoLocation<>(missingHeartbeatRider.toString(), new Point(78.705, 10.791)),
                        new Distance(0.3, Metrics.KILOMETERS)),
                new GeoResult<>(
                        new RedisGeoCommands.GeoLocation<>(staleRider.toString(), new Point(78.706, 10.792)),
                        new Distance(0.6, Metrics.KILOMETERS)),
                new GeoResult<>(
                        new RedisGeoCommands.GeoLocation<>(onlineRider.toString(), new Point(78.707, 10.793)),
                        new Distance(1.1, Metrics.KILOMETERS))
        ));

        when(geoOperations.radius(
                eq(RiderLocationService.GEO_KEY),
                any(Circle.class),
                any(RedisGeoCommands.GeoRadiusCommandArgs.class)))
                .thenReturn(geoResults);

        when(valueOperations.get(RiderLocationService.LAST_SEEN_PREFIX + missingHeartbeatRider))
                .thenReturn(null);
        when(valueOperations.get(RiderLocationService.LAST_SEEN_PREFIX + staleRider))
                .thenReturn(String.valueOf(FIXED_NOW.getEpochSecond() - 61));
        when(valueOperations.get(RiderLocationService.LAST_SEEN_PREFIX + onlineRider))
                .thenReturn(String.valueOf(FIXED_NOW.getEpochSecond() - 10));

        List<NearbyRider> results = locationService.findNearbyOnlineRiders(10.7905, 78.7047, 5.0);

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().riderId()).isEqualTo(onlineRider);
        assertThat(results.getFirst().distanceKm()).isEqualTo(1.1);
        assertThat(results.getFirst().lat()).isEqualTo(10.793);
        assertThat(results.getFirst().lng()).isEqualTo(78.707);
    }
}
