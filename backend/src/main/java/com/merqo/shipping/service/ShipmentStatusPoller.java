package com.merqo.shipping.service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;

/**
 * Scheduled courier status poller guarded by a PostgreSQL advisory lock so two application
 * instances never poll concurrently.
 */
@Component
public class ShipmentStatusPoller {

    private static final Logger log = LoggerFactory.getLogger(ShipmentStatusPoller.class);
    private static final long ADVISORY_LOCK_KEY = 600001L;

    private final ShipmentTrackingService trackingService;
    private final SettingService settingService;
    private final DataSource dataSource;
    private final Clock clock;
    private final AtomicReference<Instant> lastRunAt = new AtomicReference<>();

    public ShipmentStatusPoller(
            ShipmentTrackingService trackingService,
            SettingService settingService,
            DataSource dataSource,
            Clock clock) {
        this.trackingService = trackingService;
        this.settingService = settingService;
        this.dataSource = dataSource;
        this.clock = clock;
    }

    /** Periodic trigger honoring {@code shipping.status_poll_minutes}. */
    @Scheduled(fixedDelay = 60_000L, initialDelay = 60_000L)
    public void scheduledPoll() {
        int pollMinutes =
                settingService.get(SettingKey.SHIPPING_STATUS_POLL_MINUTES, Integer.class);
        Instant now = Instant.now(clock);
        Instant last = lastRunAt.get();
        if (last != null && last.plusSeconds(pollMinutes * 60L).isAfter(now)) {
            return;
        }
        pollOnce();
    }

    /** Executes one advisory-locked polling batch. Safe for concurrent calls and tests. */
    public int pollOnce() {
        try (Connection conn = dataSource.getConnection();
                PreparedStatement lockStmt =
                        conn.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
            lockStmt.setLong(1, ADVISORY_LOCK_KEY);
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
                lastRunAt.set(Instant.now(clock));
                return processed;
            } finally {
                try (PreparedStatement unlockStmt =
                        conn.prepareStatement("SELECT pg_advisory_unlock(?)")) {
                    unlockStmt.setLong(1, ADVISORY_LOCK_KEY);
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
}
