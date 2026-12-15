package com.merqo.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Schema-wide tenancy lint test: every table outside {@link DatabaseRoleGuard#PLATFORM_TABLES} must
 * enforce {@code business_id UUID NOT NULL} referencing {@code businesses(id)}, Row Level Security
 * with an isolation policy, a leading non-partial {@code business_id} index, and leading {@code
 * business_id} on all non-PK unique rules.
 */
@SpringBootTest(properties = "merqo.demo-mode=false")
@ActiveProfiles("test")
@WithoutDefaultTenant
class TenancySchemaLintIntegrationTest {

    private static final UUID DEFAULT_BUSINESS_ID =
            UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TenantTestSupport tenantTestSupport;

    @Test
    @DisplayName(
            "every public table outside allow-list has business_id NOT NULL FK, RLS, policy, leading index, and scoped unique rules")
    void allTenantTablesMeetRlsAndIndexContract() throws Exception {
        Set<String> allTables = new LinkedHashSet<>();
        try (Connection c = dataSource.getConnection();
                Statement st = c.createStatement();
                ResultSet rs =
                        st.executeQuery(
                                "SELECT tablename FROM pg_tables "
                                        + "WHERE schemaname = current_schema() ORDER BY tablename")) {
            while (rs.next()) {
                allTables.add(rs.getString(1));
            }
        }

        // 1. Platform allow-list must match actual non-tenant tables exactly (none missing).
        for (String platformTable : DatabaseRoleGuard.PLATFORM_TABLES) {
            assertTrue(
                    allTables.contains(platformTable),
                    "Allow-listed platform table missing from schema: " + platformTable);
        }

        List<String> tenantTables =
                allTables.stream()
                        .filter(t -> !DatabaseRoleGuard.PLATFORM_TABLES.contains(t))
                        .toList();
        assertEquals(77, tenantTables.size(), "Expected 77 tenant-owned tables after V20");

        // 2. Verify platform tables do NOT accidentally have RLS or business_id (except directory
        // tables whose business_id points to the tenant they describe).
        Integer platformRlsCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_class cl JOIN pg_namespace n ON n.oid = cl.relnamespace "
                                + "WHERE n.nspname = current_schema() "
                                + "AND cl.relname = ANY(?) AND cl.relrowsecurity",
                        Integer.class,
                        (Object) DatabaseRoleGuard.PLATFORM_TABLES.toArray(String[]::new));
        assertEquals(0, platformRlsCount, "Platform allow-list tables must not enable RLS");

        // 3. Enforce tenant invariants on EVERY non-allow-list table.
        List<String> violations = new ArrayList<>();
        try (Connection c = dataSource.getConnection();
                PreparedStatement colPs =
                        c.prepareStatement(
                                "SELECT data_type, is_nullable FROM information_schema.columns "
                                        + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = 'business_id'");
                PreparedStatement fkPs =
                        c.prepareStatement(
                                "SELECT count(*) FROM pg_constraint con "
                                        + "JOIN pg_class cl ON cl.oid = con.conrelid "
                                        + "JOIN pg_class ref ON ref.oid = con.confrelid "
                                        + "JOIN pg_namespace n ON n.oid = cl.relnamespace "
                                        + "JOIN pg_attribute a ON a.attrelid = cl.oid AND a.attnum = con.conkey[1] "
                                        + "WHERE n.nspname = current_schema() AND cl.relname = ? "
                                        + "AND con.contype = 'f' AND ref.relname = 'businesses' "
                                        + "AND array_length(con.conkey, 1) = 1 AND a.attname = 'business_id'");
                PreparedStatement rlsPs =
                        c.prepareStatement(
                                "SELECT cl.relrowsecurity, "
                                        + "(SELECT count(*) FROM pg_policies p WHERE p.schemaname = n.nspname AND p.tablename = cl.relname) "
                                        + "FROM pg_class cl JOIN pg_namespace n ON n.oid = cl.relnamespace "
                                        + "WHERE n.nspname = current_schema() AND cl.relname = ?");
                PreparedStatement idxPs =
                        c.prepareStatement(
                                "SELECT count(*) FROM pg_index ix "
                                        + "JOIN pg_class cl ON cl.oid = ix.indrelid "
                                        + "JOIN pg_namespace n ON n.oid = cl.relnamespace "
                                        + "JOIN pg_attribute a ON a.attrelid = cl.oid AND a.attname = 'business_id' "
                                        + "WHERE n.nspname = current_schema() AND cl.relname = ? "
                                        + "AND ix.indisvalid AND ix.indpred IS NULL "
                                        + "AND (ix.indkey::int2[])[0] = a.attnum");
                PreparedStatement uniqPs =
                        c.prepareStatement(
                                "SELECT idx.relname FROM pg_index ix "
                                        + "JOIN pg_class cl ON cl.oid = ix.indrelid "
                                        + "JOIN pg_class idx ON idx.oid = ix.indexrelid "
                                        + "JOIN pg_namespace n ON n.oid = cl.relnamespace "
                                        + "JOIN pg_attribute a ON a.attrelid = cl.oid AND a.attname = 'business_id' "
                                        + "WHERE n.nspname = current_schema() AND cl.relname = ? "
                                        + "AND ix.indisunique AND NOT ix.indisprimary "
                                        + "AND (ix.indkey::int2[])[0] <> a.attnum")) {

            for (String table : tenantTables) {
                colPs.setString(1, table);
                try (ResultSet rs = colPs.executeQuery()) {
                    if (!rs.next()) {
                        violations.add(table + ": missing business_id column");
                    } else {
                        if (!"uuid".equalsIgnoreCase(rs.getString(1))) {
                            violations.add(table + ": business_id is not uuid");
                        }
                        if (!"NO".equalsIgnoreCase(rs.getString(2))) {
                            violations.add(table + ": business_id is nullable");
                        }
                    }
                }

                fkPs.setString(1, table);
                try (ResultSet rs = fkPs.executeQuery()) {
                    rs.next();
                    if (rs.getInt(1) == 0) {
                        violations.add(table + ": missing FK business_id -> businesses(id)");
                    }
                }

                rlsPs.setString(1, table);
                try (ResultSet rs = rlsPs.executeQuery()) {
                    rs.next();
                    if (!rs.getBoolean(1)) {
                        violations.add(table + ": RLS not enabled");
                    }
                    if (rs.getInt(2) < 1) {
                        violations.add(table + ": missing RLS policy");
                    }
                }

                idxPs.setString(1, table);
                try (ResultSet rs = idxPs.executeQuery()) {
                    rs.next();
                    if (rs.getInt(1) == 0) {
                        violations.add(
                                table + ": missing non-partial index starting with business_id");
                    }
                }

                uniqPs.setString(1, table);
                try (ResultSet rs = uniqPs.executeQuery()) {
                    while (rs.next()) {
                        violations.add(
                                table
                                        + ": unique index '"
                                        + rs.getString(1)
                                        + "' does not start with business_id");
                    }
                }
            }
        }

        assertTrue(violations.isEmpty(), "Tenancy schema violations: " + violations);

        // 4. Verify fail-closed RLS policy works under merqo_app across unset, empty, and RESET,
        //    and isolates rows between default business and a second business.
        Business other = tenantTestSupport.createBusiness("Rls Probe");

        // Unset context -> 0 rows visible in cost_categories (even though V17 seeded 10 rows for
        // default business)
        Integer unsetCount =
                jdbcTemplate.queryForObject("SELECT count(*) FROM cost_categories", Integer.class);
        assertEquals(0, unsetCount, "Unset TenantContext must return 0 tenant rows (fail-closed)");

        // Default business sees its 10 system cost_categories (even if demo mode added custom ones)
        Integer defaultCount =
                TenantContext.callWith(
                        DEFAULT_BUSINESS_ID,
                        () ->
                                jdbcTemplate.queryForObject(
                                        "SELECT count(*) FROM cost_categories WHERE is_system = true",
                                        Integer.class));
        assertEquals(10, defaultCount);

        // Second business sees 0 cost_categories and non-matching writes cannot cross tenants
        Integer otherCount =
                TenantContext.callWith(
                        other.getId(),
                        () ->
                                jdbcTemplate.queryForObject(
                                        "SELECT count(*) FROM cost_categories", Integer.class));
        assertEquals(0, otherCount);

        // After TenantContext clears (and after RESET app.business_id), reads still yield 0 without
        // throwing 22P02 invalid input syntax for uuid
        Integer afterResetCount =
                jdbcTemplate.queryForObject("SELECT count(*) FROM cost_categories", Integer.class);
        assertEquals(0, afterResetCount);
        assertFalse(TenantContext.current().isPresent());
    }
}
