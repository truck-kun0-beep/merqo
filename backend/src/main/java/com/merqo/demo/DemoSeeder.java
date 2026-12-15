package com.merqo.demo;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.merqo.tenancy.Business;
import com.merqo.tenancy.BusinessRepository;
import com.merqo.tenancy.TenantContext;
import com.merqo.tenancy.TenantProvisioningService;

/**
 * Runs the demo seeders at startup inside the demo business {@link TenantContext}.
 *
 * <p>Responsibility: run every {@link DemoDataContributor} in order, and only when demo mode is on.
 */
@Component
@ConditionalOnProperty(name = "merqo.demo-mode", havingValue = "true")
public class DemoSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoSeeder.class);

    private final List<DemoDataContributor> contributors;
    private final BusinessRepository businessRepository;
    private final Clock clock;

    /**
     * Creates the runner.
     *
     * @param contributors the contributors, in the order Spring found them
     * @param businessRepository the platform tenant registry
     * @param clock system clock
     */
    public DemoSeeder(
            List<DemoDataContributor> contributors,
            BusinessRepository businessRepository,
            Clock clock) {
        this.contributors = contributors;
        this.businessRepository = businessRepository;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        Business demoBusiness = ensureDemoBusiness();
        List<DemoDataContributor> ordered =
                contributors.stream()
                        .sorted(java.util.Comparator.comparingInt(DemoDataContributor::order))
                        .toList();
        TenantContext.runWith(
                demoBusiness.getId(),
                () -> {
                    for (DemoDataContributor contributor : ordered) {
                        contributor.seed();
                    }
                });
        log.info(
                "The demo data is ready for business '{}' ({}). {} contributors ran.",
                demoBusiness.getSlug(),
                demoBusiness.getId(),
                ordered.size());
    }

    private Business ensureDemoBusiness() {
        Business demo =
                businessRepository
                        .findFirstByDemoTrue()
                        .or(() -> businessRepository.findBySlugIgnoreCase("demo"))
                        .or(
                                () ->
                                        businessRepository.findById(
                                                TenantProvisioningService.DEFAULT_BUSINESS_ID))
                        .orElseGet(
                                () ->
                                        new Business(
                                                TenantProvisioningService.DEFAULT_BUSINESS_ID,
                                                "Merqo Demo Store",
                                                "demo",
                                                "TRIAL",
                                                true,
                                                Instant.now(clock)));
        boolean changed = false;
        if (!demo.isDemo()) {
            demo.setDemo(true);
            changed = true;
        }
        if (!"demo".equals(demo.getSlug())) {
            demo.setSlug("demo");
            changed = true;
        }
        if ("My Business".equals(demo.getName()) || demo.getName().isBlank()) {
            demo.setName("Merqo Demo Store");
            changed = true;
        }
        if (changed || businessRepository.findById(demo.getId()).isEmpty()) {
            return businessRepository.saveAndFlush(demo);
        }
        return demo;
    }
}
