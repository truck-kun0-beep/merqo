package com.merqo.tenancy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import javax.sql.DataSource;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Fail-fast startup guard enforcing that the application {@link DataSource} connects with a
 * non-privileged role ({@code merqo_app}) that cannot bypass PostgreSQL Row Level Security. Active
 * in {@code prod} and {@code test} profiles.
 */
@Component
@Profile({"prod", "test"})
public class DatabaseRoleGuard implements SmartInitializingSingleton {

    /** Platform-level tables explicitly excluded from tenant RLS ownership checks. */
    public static final Set<String> PLATFORM_TABLES =
            Set.of(
                    "businesses",
                    "login_directory",
                    "integration_key_directory",
                    "login_attempts",
                    "integration_rate_attempts",
                    "spring_session",
                    "spring_session_attributes",
                    "flyway_schema_history");

    private final DataSource dataSource;

    public DatabaseRoleGuard(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void afterSingletonsInstantiated() {
        verify(dataSource);
    }

    /**
     * Checks that the given {@link DataSource} does not connect as a superuser, {@code BYPASSRLS}
     * role, or owner of any tenant table in {@code current_schema()}.
     *
     * @param dataSource the application data source to inspect
     */
    public static void verify(DataSource dataSource) {
        try (Connection conn = dataSource.getConnection()) {
            String roleName;
            boolean isSuper;
            boolean bypassRls;
            try (Statement st = conn.createStatement();
                    ResultSet rs =
                            st.executeQuery(
                                    "SELECT current_user, r.rolsuper, r.rolbypassrls "
                                            + "FROM pg_roles r WHERE r.rolname = current_user")) {
                if (!rs.next()) {
                    throw new IllegalStateException("Could not resolve current PostgreSQL role.");
                }
                roleName = rs.getString(1);
                isSuper = rs.getBoolean(2);
                bypassRls = rs.getBoolean(3);
            }

            if (isSuper) {
                throw new IllegalStateException(
                        "Application DB role '"
                                + roleName
                                + "' must not be a PostgreSQL superuser (RLS would be bypassed).");
            }
            if (bypassRls) {
                throw new IllegalStateException(
                        "Application DB role '"
                                + roleName
                                + "' must not have BYPASSRLS (RLS would be bypassed).");
            }

            List<String> ownedTenantTables = new ArrayList<>();
            try (PreparedStatement ps =
                            conn.prepareStatement(
                                    "SELECT tablename FROM pg_tables "
                                            + "WHERE schemaname = current_schema() "
                                            + "AND tableowner = current_user "
                                            + "ORDER BY tablename");
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String table = rs.getString(1);
                    if (!PLATFORM_TABLES.contains(table)) {
                        ownedTenantTables.add(table);
                    }
                }
            }
            if (!ownedTenantTables.isEmpty()) {
                throw new IllegalStateException(
                        "Application DB role '"
                                + roleName
                                + "' owns tenant table(s) "
                                + ownedTenantTables
                                + " (table owners bypass RLS unless FORCE ROW LEVEL SECURITY). "
                                + "Run Flyway migrations under FLYWAY_USER instead.");
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to verify application database role.", ex);
        }
    }
}
