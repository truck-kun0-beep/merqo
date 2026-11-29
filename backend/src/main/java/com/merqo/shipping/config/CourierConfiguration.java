package com.merqo.shipping.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.merqo.shipping.adapter.MockCourierAdapter;
import com.merqo.shipping.adapter.StubCourierAdapter;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierProviderRegistry;

/**
 * Builds the courier registry of the application.
 *
 * <p>Responsibility: decide which adapter serves which courier, and hand the registry to the rest
 * of the code.
 *
 * <p>In mock mode the simulated courier serves Pathao, and Steadfast gets a stub. In live mode both
 * couriers get a stub, because the live adapters are not written yet. The application never fails
 * to start because of a courier.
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
     * The registry that holds one provider per courier.
     *
     * @param modeProperties the mode flags of the deployment
     * @param mockCourierAdapter the simulated courier
     * @return the registry
     */
    @Bean
    public CourierProviderRegistry courierProviderRegistry(
            com.merqo.common.config.MerqoModeProperties modeProperties,
            MockCourierAdapter mockCourierAdapter) {
        if (isMockMode(modeProperties)) {
            return new CourierProviderRegistry(
                    mockCourierAdapter, new StubCourierAdapter(Courier.STEADFAST));
        }
        return new CourierProviderRegistry(
                new StubCourierAdapter(Courier.PATHAO), new StubCourierAdapter(Courier.STEADFAST));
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
