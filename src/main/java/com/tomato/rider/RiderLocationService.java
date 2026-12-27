package com.tomato.rider;

import com.tomato.config.AppProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Stores high-frequency rider GPS pings exclusively in Redis (never PostgreSQL):
 * - Geospatial index: {@code riders:locations} via Redis GEOADD / GEORADIUS.
 * - Heartbeat / online TTL: {@code riders:last_seen:<riderId>} expiring after the configured
 *   offline threshold (default 60 seconds).
 */
@Service
public class RiderLocationService {

    public static final String GEO_KEY = "riders:locations";
    public static final String LAST_SEEN_PREFIX = "riders:last_seen:";

    private final StringRedisTemplate redisTemplate;
    private final long offlineAfterSeconds;
    private final Clock clock;

    @Autowired
    public RiderLocationService(StringRedisTemplate redisTemplate, AppProperties properties) {
        this(redisTemplate, properties, Clock.systemUTC());
    }

    public RiderLocationService(StringRedisTemplate redisTemplate, AppProperties properties, Clock clock) {
        this.redisTemplate = redisTemplate;
        this.offlineAfterSeconds = properties.dispatch().riderOfflineAfterSeconds();
        this.clock = clock;
    }

    public RiderLocationResponse updateLocation(UUID riderId, double lat, double lng) {
        Instant now = clock.instant();
        // Redis GEO Point order is (longitude, latitude).
        redisTemplate.opsForGeo().add(GEO_KEY, new Point(lng, lat), riderId.toString());
        redisTemplate.opsForValue().set(
                LAST_SEEN_PREFIX + riderId,
                String.valueOf(now.getEpochSecond()),
                Duration.ofSeconds(offlineAfterSeconds)
        );
        return new RiderLocationResponse(riderId, lat, lng, now);
    }

    public boolean isOnline(UUID riderId) {
        String lastSeen = redisTemplate.opsForValue().get(LAST_SEEN_PREFIX + riderId);
        if (lastSeen == null) {
            return false;
        }
        try {
            long lastSeenEpoch = Long.parseLong(lastSeen);
            return (clock.instant().getEpochSecond() - lastSeenEpoch) <= offlineAfterSeconds;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    public Optional<RiderLocationResponse> getLastLocation(UUID riderId) {
        String lastSeen = redisTemplate.opsForValue().get(LAST_SEEN_PREFIX + riderId);
        if (lastSeen == null) {
            return Optional.empty();
        }
        List<Point> points = redisTemplate.opsForGeo().position(GEO_KEY, riderId.toString());
        if (points == null || points.isEmpty() || points.getFirst() == null) {
            return Optional.empty();
        }
        Point point = points.getFirst();
        Instant updatedAt;
        try {
            updatedAt = Instant.ofEpochSecond(Long.parseLong(lastSeen));
        } catch (NumberFormatException ex) {
            updatedAt = clock.instant();
        }
        return Optional.of(new RiderLocationResponse(riderId, point.getY(), point.getX(), updatedAt));
    }

    /**
     * Queries Redis GEO within {@code radiusKm} sorted nearest-first and excludes riders
     * whose heartbeat has expired (offline for more than {@code offlineAfterSeconds}).
     */
    public List<NearbyRider> findNearbyOnlineRiders(double lat, double lng, double radiusKm) {
        Circle area = new Circle(new Point(lng, lat), new Distance(radiusKm, Metrics.KILOMETERS));
        RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs.newGeoRadiusArgs()
                .includeDistance()
                .includeCoordinates()
                .sortAscending();

        GeoResults<RedisGeoCommands.GeoLocation<String>> results =
                redisTemplate.opsForGeo().radius(GEO_KEY, area, args);
        if (results == null) {
            return List.of();
        }

        List<NearbyRider> onlineRiders = new ArrayList<>();
        for (GeoResult<RedisGeoCommands.GeoLocation<String>> result : results) {
            RedisGeoCommands.GeoLocation<String> location = result.getContent();
            UUID riderId;
            try {
                riderId = UUID.fromString(location.getName());
            } catch (IllegalArgumentException ex) {
                continue;
            }
            if (!isOnline(riderId)) {
                continue;
            }
            Point point = location.getPoint();
            double distanceKm = result.getDistance() != null ? result.getDistance().getValue() : 0.0;
            onlineRiders.add(new NearbyRider(
                    riderId,
                    distanceKm,
                    point != null ? point.getY() : 0.0,
                    point != null ? point.getX() : 0.0
            ));
        }
        return onlineRiders;
    }
}
