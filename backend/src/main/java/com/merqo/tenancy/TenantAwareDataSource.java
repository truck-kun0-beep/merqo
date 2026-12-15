package com.merqo.tenancy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * Wrapping {@link DataSource} that binds the active {@link TenantContext} to PostgreSQL session
 * variable {@code app.business_id} when a connection is borrowed and executes {@code RESET
 * app.business_id} when it is returned to the pool.
 */
public class TenantAwareDataSource extends DelegatingDataSource {

    private static final int MAX_STALE_BORROW_ATTEMPTS = 5;

    public TenantAwareDataSource(DataSource targetDataSource) {
        super(targetDataSource);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return borrowAndBind(() -> super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return borrowAndBind(() -> super.getConnection(username, password));
    }

    @FunctionalInterface
    private interface ConnectionSupplier {
        Connection get() throws SQLException;
    }

    private static Connection borrowAndBind(ConnectionSupplier supplier) throws SQLException {
        SQLException lastBindFailure = null;
        for (int attempt = 0; attempt < MAX_STALE_BORROW_ATTEMPTS; attempt++) {
            // If the DB itself is unreachable, supplier.get() throws immediately without retrying.
            Connection raw = supplier.get();
            try {
                UUID businessId = TenantContext.get();
                String value = businessId == null ? "" : businessId.toString();
                try (PreparedStatement ps =
                        raw.prepareStatement("SELECT set_config('app.business_id', ?, false)")) {
                    ps.setString(1, value);
                    ps.execute();
                }
                return wrapConnection(raw);
            } catch (SQLException bindFailure) {
                lastBindFailure = bindFailure;
                try {
                    raw.close();
                } catch (SQLException suppressed) {
                    bindFailure.addSuppressed(suppressed);
                }
            }
        }
        throw lastBindFailure;
    }

    private static Connection wrapConnection(Connection raw) {
        return (Connection)
                Proxy.newProxyInstance(
                        Connection.class.getClassLoader(),
                        new Class<?>[] {Connection.class},
                        (proxy, method, args) -> {
                            if ("close".equals(method.getName())
                                    && method.getParameterCount() == 0) {
                                closeAndReset(raw);
                                return null;
                            }
                            try {
                                return method.invoke(raw, args);
                            } catch (InvocationTargetException ite) {
                                throw ite.getCause();
                            }
                        });
    }

    private static void closeAndReset(Connection raw) throws SQLException {
        try {
            if (!raw.isClosed()) {
                if (!raw.getAutoCommit()) {
                    try {
                        raw.rollback();
                    } catch (SQLException ignored) {
                        // Already closed/broken sockets will be evicted by the pool.
                    }
                }
                try (Statement st = raw.createStatement()) {
                    st.execute("RESET app.business_id");
                } catch (SQLException ignored) {
                    // Already closed/broken sockets will be evicted by the pool.
                }
            }
        } finally {
            raw.close();
        }
    }
}
