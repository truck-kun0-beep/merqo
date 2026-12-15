package com.merqo.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import org.springframework.test.context.ActiveProfiles;

import com.zaxxer.hikari.HikariDataSource;

@SpringBootTest(
        properties = {"spring.datasource.hikari.maximum-pool-size=1", "merqo.demo-mode=false"})
@ActiveProfiles("test")
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
@WithoutDefaultTenant
class TenantPoolReuseIntegrationTest {

    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TenantTestSupport tenantTestSupport;

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    @Test
    @DisplayName(
            "pool of size 1 alternates between two tenants and cleared context without leaking app.business_id")
    void poolReuseSetsAndResetsAppBusinessId() throws Exception {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        assertEquals(1, hikari.getMaximumPoolSize());

        Business bizA = tenantTestSupport.createBusiness("pool-a");
        Business bizB = tenantTestSupport.createBusiness("pool-b");

        // 1. Borrow under A
        String settingA =
                TenantContext.callWith(
                        bizA.getId(),
                        () ->
                                jdbcTemplate.queryForObject(
                                        "SELECT current_setting('app.business_id', true)",
                                        String.class));
        assertEquals(bizA.getId().toString(), settingA);

        // 2. Borrow the exact same single physical connection with NO TenantContext -> must be
        // empty
        String unsetAfterA =
                jdbcTemplate.queryForObject(
                        "SELECT COALESCE(current_setting('app.business_id', true), '')",
                        String.class);
        assertEquals("", unsetAfterA);

        // 3. Borrow under B
        String settingB =
                TenantContext.callWith(
                        bizB.getId(),
                        () ->
                                jdbcTemplate.queryForObject(
                                        "SELECT current_setting('app.business_id', true)",
                                        String.class));
        assertEquals(bizB.getId().toString(), settingB);

        // 4. Aborted manual transaction under A still resets app.business_id cleanly before pool
        // return
        TenantContext.set(bizA.getId());
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (Statement st = c.createStatement()) {
                st.execute("SELECT 1");
                boolean failed = false;
                try {
                    st.execute("SELECT * FROM non_existent_table_for_abort_test");
                } catch (SQLException expected) {
                    failed = true;
                }
                assertTrue(failed);
            }
        } finally {
            TenantContext.clear();
        }

        // Next borrow with unset context on same connection sees empty setting, not A or B
        String settingAfterAbort =
                jdbcTemplate.queryForObject(
                        "SELECT COALESCE(current_setting('app.business_id', true), '')",
                        String.class);
        assertEquals("", settingAfterAbort);

        // Unset UUID cast yields NULL (fail-closed RLS backbone)
        UUID nullCast =
                jdbcTemplate.queryForObject(
                        "SELECT NULLIF(current_setting('app.business_id', true), '')::uuid",
                        UUID.class);
        assertEquals(null, nullCast);

        // Verify same backend PID was reused by Hikari max pool size 1
        Integer pid1;
        try (Connection c1 = dataSource.getConnection();
                Statement s1 = c1.createStatement();
                ResultSet rs1 = s1.executeQuery("SELECT pg_backend_pid()")) {
            rs1.next();
            pid1 = rs1.getInt(1);
        }
        Integer pid2;
        try (Connection c2 = dataSource.getConnection();
                Statement s2 = c2.createStatement();
                ResultSet rs2 = s2.executeQuery("SELECT pg_backend_pid()")) {
            rs2.next();
            pid2 = rs2.getInt(1);
        }
        assertEquals(pid1, pid2);
    }
}
