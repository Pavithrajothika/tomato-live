package com.tomato.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class AppPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class)
            .withPropertyValues(
                    "app.jwt.secret=test-jwt-secret-at-least-32-chars-long",
                    "app.payment.webhook-secret=whsec_aiopen_r2_test"
            );

    @Test
    void bindsRequiredAndDefaultProperties() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(AppProperties.class);
            AppProperties props = context.getBean(AppProperties.class);

            assertThat(props.jwt().issuer()).isEqualTo("tomato-live");
            assertThat(props.jwt().expirationSeconds()).isEqualTo(86400L);
            assertThat(props.payment().webhookSecret()).isEqualTo("whsec_aiopen_r2_test");
            assertThat(props.payment().toleranceSeconds()).isEqualTo(300L);
            assertThat(props.dispatch().searchRadiusKm()).isEqualTo(5.0);
            assertThat(props.dispatch().offerTtlSeconds()).isEqualTo(30L);
            assertThat(props.dispatch().riderOfflineAfterSeconds()).isEqualTo(60L);
            assertThat(props.dispatch().maxAttempts()).isEqualTo(5);
            assertThat(props.tracking().estimatedRiderSpeedKmh()).isEqualTo(25.0);
            assertThat(props.eval().actorsEnabled()).isFalse();
        });
    }

    @Test
    void overridesEvalAndDispatchSettings() {
        contextRunner
                .withPropertyValues(
                        "app.eval.actors-enabled=true",
                        "app.dispatch.offer-ttl-seconds=45",
                        "app.dispatch.search-radius-km=8.5"
                )
                .run(context -> {
                    AppProperties props = context.getBean(AppProperties.class);
                    assertThat(props.eval().actorsEnabled()).isTrue();
                    assertThat(props.dispatch().offerTtlSeconds()).isEqualTo(45L);
                    assertThat(props.dispatch().searchRadiusKm()).isEqualTo(8.5);
                });
    }

    @EnableConfigurationProperties(AppProperties.class)
    static class TestConfig {
    }
}
