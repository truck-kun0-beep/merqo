package com.merqo.shipping.service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;
import com.merqo.tenancy.Business;
import com.merqo.tenancy.BusinessRepository;
import com.merqo.tenancy.TenantContext;

/**
 * Scheduled courier status poller guarded by per-business PostgreSQL advisory locks and iterating
 * active businesses with strict fail-closed {@link TenantContext} isolation.
 */
@Component
public class ShipmentStatusPoller {

    private static final Logger log = LoggerFactory.getLogger(ShipmentStatusPoller.class);
    private static final long ADVISORY_LOCK_NAMESPACE = 600001L;

    private final ShipmentTrackingService trackingService;
    private final SettingService settingService;
    private final BusinessRepository businessRepository;
    private final DataSource dataSource;
    private final Clock clock;
    private final Map<UUID, Instant> lastRunByBusiness = new ConcurrentHashMap<>();

    public ShipmentStatusPoller(
            ShipmentTrackingService trackingService,
            SettingService settingService,
            BusinessRepository businessRepository,
            DataSource dataSource,
            Clock clock) {
        this.trackingService = trackingService;
        this.settingService = settingService;
        this.businessRepository = businessRepository;
        this.dataSource = dataSource;
        this.clock = clock;
    }

    /** Periodic trigger honoring each active business's {@code shipping.status_poll_minutes}. */
    @Scheduled(fixedDelay = 60_000L, initialDelay = 60_000L)
    public void scheduledPoll() {
        Instant now = Instant.now(clock);
        for (Business business :
                businessRepository.findByStatusOrderByCreatedAtAsc(Business.Status.ACTIVE)) {
            UUID businessId = business.getId();
            TenantContext.runWith(
                    businessId,
                    () -> {
                        int pollMinutes =
                                settingService.get(
                                        SettingKey.SHIPPING_STATUS_POLL_MINUTES, Integer.class);
                        Instant last = lastRunByBusiness.get(businessId);
                        if (last != null && last.plusSeconds(pollMinutes * 60L).isAfter(now)) {
                            return;
                        }
                        pollLockedForBusiness(businessId);
                    });
        }
    }

    /**
     * Executes one polling batch: if a {@link TenantContext} is already bound, polls only that
     * active business; otherwise iterates all active businesses, binding and clearing {@link
     * TenantContext} for each.
     */
    public int pollOnce() {
        UUID activeTenant = TenantContext.get();
        if (activeTenant != null) {
            return pollForBusiness(activeTenant);
        }
        int total = 0;
        for (Business business :
                businessRepository.findByStatusOrderByCreatedAtAsc(Business.Status.ACTIVE)) {
            total += pollForBusiness(business.getId());
        }
        return total;
    }

    /**
     * Polls shipments strictly for one active business with an isolated {@link TenantContext},
     * failing closed if {@code businessId} is {@code null} or suspended.
     */
    public int pollForBusiness(UUID businessId) {
        if (businessId == null) {
            return 0;
        }
        Business business = businessRepository.findById(businessId).orElse(null);
        if (business == null || business.getStatus() != Business.Status.ACTIVE) {
            return 0;
        }
        return TenantContext.callWith(businessId, () -> pollLockedForBusiness(businessId));
    }

    private int pollLockedForBusiness(UUID businessId) {
        long lockKey = lockKeyFor(businessId);
        try (Connection conn = dataSource.getConnection();
                PreparedStatement lockStmt =
                        conn.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
            lockStmt.setLong(1, lockKey);
            boolean acquired = false;
            try (ResultSet rs = lockStmt.executeQuery()) {
                if (rs.next()) {
                    acquired = rs.getBoolean(1);
                }
            }
            if (!acquired) {
                return 0;
            }
            try {
                int processed = trackingService.pollBatch();
                lastRunByBusiness.put(businessId, Instant.now(clock));
                return processed;
            } finally {
                try (PreparedStatement unlockStmt =
                        conn.prepareStatement("SELECT pg_advisory_unlock(?)")) {
                    unlockStmt.setLong(1, lockKey);
                    unlockStmt.execute();
                } catch (SQLException ex) {
                    log.warn("Failed to release shipment poller advisory lock.");
                }
            }
        } catch (Exception ex) {
            log.warn("Shipment poller batch aborted: {}", ex.getClass().getSimpleName());
            return 0;
        }
    }

    private static long lockKeyFor(UUID businessId) {
        return ADVISORY_LOCK_NAMESPACE
                ^ businessId.getMostSignificantBits()
                ^ businessId.getLeastSignificantBits();
    }
}
