package com.merqo.shipping.config;

import java.time.Clock;

import tools.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.merqo.shipping.adapter.MockCourierAdapter;
import com.merqo.shipping.adapter.PathaoAdapter;
import com.merqo.shipping.adapter.SteadfastAdapter;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierProvider;
import com.merqo.shipping.domain.CourierProviderRegistry;
import com.merqo.shipping.persistence.MockCourierStateRepository;

/**
 * Builds the courier registry of the application.
 *
 * <p>Responsibility: decide which adapter serves which courier, and hand the registry to the rest
 * of the code.
 *
 * <p>In mock mode both Pathao and Steadfast are backed by {@link MockCourierAdapter}. In live mode
 * both couriers are backed by {@link PathaoAdapter} and {@link SteadfastAdapter}; if credentials
 * are missing, those adapters report {@code isConfigured() == false} without failing startup.
 *
 * <p>OOP concepts demonstrated:
 *
 * <ul>
 *   <li><b>Factory</b> - the wiring is in one place, so a test can build its own registry.
 *   <li><b>Strategy selection</b> - the mode chooses the implementation.
 * </ul>
 */
@Configuration
public class CourierConfiguration {

    /**
     * Mock Steadfast provider exposed as {@link CourierProvider} so {@link MockCourierAdapter}
     * keeps a unique primary bean for test autowiring.
     */
    @Bean("mockSteadfastCourierProvider")
    public CourierProvider mockSteadfastCourierProvider(
            MockCourierStateRepository stateRepository, Clock clock) {
        return new MockCourierAdapter(Courier.STEADFAST, stateRepository, clock);
    }

    /**
     * The registry that holds one provider per courier.
     *
     * @param modeProperties the mode flags of the deployment
     * @param courierProperties environment credentials for live courier adapters
     * @param objectMapper JSON mapper
     * @param mockCourierAdapter the simulated Pathao courier
     * @param mockSteadfastCourierProvider the simulated Steadfast courier
     * @return the registry
     */
    @Bean
    public CourierProviderRegistry courierProviderRegistry(
            com.merqo.common.config.MerqoModeProperties modeProperties,
            CourierProperties courierProperties,
            ObjectMapper objectMapper,
            MockCourierAdapter mockCourierAdapter,
            @Qualifier("mockSteadfastCourierProvider")
                    CourierProvider mockSteadfastCourierProvider) {
        if (isMockMode(modeProperties)) {
            return new CourierProviderRegistry(mockCourierAdapter, mockSteadfastCourierProvider);
        }
        return new CourierProviderRegistry(
                new PathaoAdapter(courierProperties, objectMapper),
                new SteadfastAdapter(courierProperties, objectMapper));
    }

    /**
     * Whether the deployment runs the simulated courier.
     *
     * @param modeProperties the mode flags of the deployment
     * @return {@code true} in mock mode
     */
    private static boolean isMockMode(com.merqo.common.config.MerqoModeProperties modeProperties) {
        String mode = modeProperties.getCourierMode();
        return mode == null || mode.isBlank() || "mock".equalsIgnoreCase(mode.trim());
    }
}
