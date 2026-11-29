package com.merqo.shipping.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierProvider;
import com.merqo.shipping.domain.CourierProviderRegistry;
import com.merqo.shipping.domain.CredentialCheck;

/**
 * The one place that answers what Merqo can do with the couriers.
 *
 * <p>Responsibility: name the active courier mode, tell which couriers are configured, and run the
 * read only credential check.
 *
 * <p>The answer never carries a secret. A courier is either usable or it is not, and the reason is
 * a sentence a staff member can act on.
 *
 * <p>OOP concept: <b>Facade</b> — the controller asks this service and never touches the registry.
 */
@Service
public class ShippingService {

    private final CourierProviderRegistry registry;
    private final String courierMode;

    /**
     * Creates the service.
     *
     * @param registry the registry that holds the providers
     * @param modeProperties the mode flags of the deployment
     */
    public ShippingService(
            CourierProviderRegistry registry,
            com.merqo.common.config.MerqoModeProperties modeProperties) {
        this.registry = registry;
        this.courierMode = modeProperties.getCourierMode();
    }

    /**
     * The active courier mode.
     *
     * @return the mode, for example {@code mock}
     */
    public String mode() {
        return courierMode;
    }

    /**
     * Every courier with its state.
     *
     * @return the couriers
     */
    @Transactional(readOnly = true)
    public List<CourierView> couriers() {
        List<CourierView> views = new ArrayList<>();
        for (Courier courier : Courier.values()) {
            CourierProvider provider = registry.provider(courier);
            boolean configured = provider != null && provider.isConfigured();
            views.add(
                    new CourierView(
                            courier.name(),
                            courier.getDisplayName(),
                            configured,
                            courier.needsLocationIds(),
                            provider != null && provider.supportsCancel(),
                            courierMode));
        }
        return List.copyOf(views);
    }

    /**
     * The read only check of the credentials of one courier.
     *
     * @param courier the courier
     * @return the result of the check
     */
    @Transactional(readOnly = true)
    public CredentialCheck checkCredentials(Courier courier) {
        CourierProvider provider = registry.provider(courier);
        if (provider == null) {
            return new CredentialCheck(
                    courier, false, false, "No adapter is registered for this courier.");
        }
        return provider.checkCredentials();
    }

    /**
     * The provider of a courier.
     *
     * @param courier the courier
     * @return the provider
     * @throws IllegalStateException when no provider is registered
     */
    public CourierProvider provider(Courier courier) {
        CourierProvider provider = registry.provider(courier);
        if (provider == null) {
            throw new IllegalStateException(
                    "No courier provider is registered for " + courier.name() + ".");
        }
        return provider;
    }

    /**
     * Whether a courier may be used right now.
     *
     * @param courier the courier
     * @return {@code true} when the courier is configured
     */
    public boolean isConfigured(Courier courier) {
        return registry.isConfigured(courier);
    }

    /**
     * The capabilities of the couriers, for the frontend.
     *
     * @return the capabilities per courier
     */
    public Map<String, Boolean> capabilities() {
        Map<String, Boolean> capabilities = new LinkedHashMap<>();
        for (Courier courier : Courier.values()) {
            capabilities.put(courier.name(), courier.needsLocationIds());
        }
        return Map.copyOf(capabilities);
    }

    /**
     * One courier as the frontend sees it.
     *
     * <p>The view never carries a secret, a key or a token. It only says whether the courier is
     * configured.
     *
     * @param courier the code of the courier
     * @param displayName the name shown to staff
     * @param configured whether the courier may be used
     * @param needsLocationIds whether the courier needs the location identifiers
     * @param supportsCancel whether the courier may cancel a parcel through its API
     * @param mode the active courier mode
     */
    public record CourierView(
            String courier,
            String displayName,
            boolean configured,
            boolean needsLocationIds,
            boolean supportsCancel,
            String mode) {}
}
