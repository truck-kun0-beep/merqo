package com.merqo.shipping.domain;

import java.util.EnumMap;
import java.util.Map;

/**
 * Chooses the adapter of a courier.
 *
 * <p>Responsibility: hold one provider per courier and hand out the right one, without ever failing
 * the startup of the application.
 *
 * <p>A courier that has no credentials in live mode is simply not configured. The registry still
 * answers with its provider, so the caller can report {@code COURIER_NOT_CONFIGURED} instead of the
 * application refusing to start.
 *
 * <p>OOP concept: <b>Registry / Strategy selection</b> — the selection happens in one place, so the
 * shipping service never asks which adapter it needs.
 */
public final class CourierProviderRegistry {

    private final Map<Courier, CourierProvider> providers;

    /**
     * Creates the registry.
     *
     * @param providers one provider per courier
     */
    public CourierProviderRegistry(CourierProvider... providers) {
        Map<Courier, CourierProvider> map = new EnumMap<>(Courier.class);
        for (CourierProvider provider : providers) {
            if (provider != null) {
                map.put(provider.courier(), provider);
            }
        }
        this.providers = Map.copyOf(map);
    }

    /**
     * The provider of one courier.
     *
     * @param courier the courier
     * @return the provider, or {@code null} when the courier is unknown
     */
    public CourierProvider provider(Courier courier) {
        return courier == null ? null : providers.get(courier);
    }

    /**
     * Whether the courier may be used right now.
     *
     * @param courier the courier
     * @return {@code true} when a provider exists and is configured
     */
    public boolean isConfigured(Courier courier) {
        CourierProvider provider = provider(courier);
        return provider != null && provider.isConfigured();
    }

    /**
     * Every known courier with its provider.
     *
     * @return the providers
     */
    public Map<Courier, CourierProvider> providers() {
        return providers;
    }
}
