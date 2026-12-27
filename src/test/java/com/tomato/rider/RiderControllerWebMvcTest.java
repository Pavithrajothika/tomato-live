package com.tomato.rider;

import com.tomato.auth.security.CurrentUserProvider;
import com.tomato.auth.security.JwtAuthenticationFilter;
import com.tomato.auth.security.JwtService;
import com.tomato.auth.security.RestAccessDeniedHandler;
import com.tomato.auth.security.RestAuthenticationEntryPoint;
import com.tomato.common.exception.ConflictException;
import com.tomato.config.AppProperties;
import com.tomato.config.SecurityConfig;
import com.tomato.dispatch.dto.AcceptOfferResponse;
import com.tomato.dispatch.dto.RiderOfferItem;
import com.tomato.dispatch.dto.RiderOffersResponse;
import com.tomato.dispatch.service.DispatchService;
import com.tomato.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = RiderController.class)
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        CurrentUserProvider.class,
        RiderControllerWebMvcTest.PropertiesConfig.class
})
@ActiveProfiles("test")
class RiderControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private RiderService riderService;

    @MockitoBean
    private DispatchService dispatchService;

    @Test
    void updateLocationValidatesLatitudeAndLongitude() throws Exception {
        UUID riderId = UUID.randomUUID();
        String token = jwtService.generateToken(UUID.randomUUID(), "r@tomato.test", Role.RIDER);

        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "lat": 95.0, "lng": -190.0 }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }

    @Test
    void updateLocationSucceedsForValidCoordinates() throws Exception {
        UUID riderId = UUID.randomUUID();
        String token = jwtService.generateToken(UUID.randomUUID(), "r@tomato.test", Role.RIDER);
        when(riderService.updateLocation(any(), eq(riderId), any()))
                .thenReturn(new RiderLocationResponse(riderId, 10.7905, 78.7047, Instant.now()));

        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "lat": 10.7905, "lng": 78.7047 }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rider_id").value(riderId.toString()))
                .andExpect(jsonPath("$.lat").value(10.7905))
                .andExpect(jsonPath("$.lng").value(78.7047));
    }

    @Test
    void getOffersReturnsExactEvaluationContract() throws Exception {
        UUID riderId = UUID.randomUUID();
        String token = jwtService.generateToken(UUID.randomUUID(), "r@tomato.test", Role.RIDER);
        when(dispatchService.getPendingOffers(any(), eq(riderId)))
                .thenReturn(new RiderOffersResponse(List.of(
                        new RiderOfferItem("offer-123", "order-123")
                )));

        mockMvc.perform(get("/api/riders/{id}/offers", riderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers[0].offer_id").value("offer-123"))
                .andExpect(jsonPath("$.offers[0].order_id").value("order-123"));
    }

    @Test
    void acceptExpiredOfferReturns409Conflict() throws Exception {
        UUID riderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        String token = jwtService.generateToken(UUID.randomUUID(), "r@tomato.test", Role.RIDER);
        when(dispatchService.acceptOffer(any(), eq(riderId), eq(offerId)))
                .thenThrow(new ConflictException("Offer has expired"));

        mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", riderId, offerId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("CONFLICT"));
    }

    @Test
    void acceptOfferReturns200OnSuccess() throws Exception {
        UUID riderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        String token = jwtService.generateToken(UUID.randomUUID(), "r@tomato.test", Role.RIDER);
        when(dispatchService.acceptOffer(any(), eq(riderId), eq(offerId)))
                .thenReturn(new AcceptOfferResponse(assignmentId, offerId, orderId, riderId, "ACTIVE"));

        mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", riderId, offerId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignment_id").value(assignmentId.toString()))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void riderEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/riders/{id}/offers", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @EnableConfigurationProperties(AppProperties.class)
    static class PropertiesConfig {
    }
}
