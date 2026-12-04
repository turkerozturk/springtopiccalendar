package com.turkerozturk.dtt.configuration;

import com.zaxxer.hikari.HikariDataSource;
import org.sqlite.Function;
import org.sqlite.SQLiteConnection;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;

@Configuration(proxyBeanMethods = false)
public class EntryAuditDataSourceConfig {
    @Bean
    @ConfigurationProperties("spring.datasource.hikari")
    AuditedPool dataSource(DataSourceProperties properties) {
        return properties.initializeDataSourceBuilder().type(AuditedPool.class).build();
    }

    public static class AuditedPool extends HikariDataSource {
        private final Set<SQLiteConnection> initialized = Collections.newSetFromMap(new WeakHashMap<>());

        @Override
        public Connection getConnection() throws SQLException {
            var connection = super.getConnection();
            try {
                configureAudit(connection.unwrap(SQLiteConnection.class));
                return connection;
            } catch (SQLException | RuntimeException failure) {
                connection.close();
                throw failure;
            }
        }

        private synchronized void configureAudit(SQLiteConnection connection) throws SQLException {
            if (initialized.contains(connection)) return;
            try (var statement = connection.createStatement()) {
                try (var result = statement.executeQuery(
                        "SELECT 1 FROM main.sqlite_schema WHERE type='table' AND name='entries_audit'")) {
                    // Flyway may obtain a connection before the table exists.
                    if (!result.next()) return;
                }
                register(connection, "dtt_audit_user", EntryAuditDataSourceConfig::username);
                register(connection, "dtt_audit_request", EntryAuditDataSourceConfig::requestId);
                // Persistent triggers still work in external SQLite tools. App connections attach the actor and reconcile
                // entry snapshots with note writes Hibernate may issue separately during the same request.
                statement.execute("""
                        CREATE TEMP TRIGGER IF NOT EXISTS dtt_entry_audit_actor
                        AFTER INSERT ON main.entries_audit
                        BEGIN
                            UPDATE entries_audit SET username = dtt_audit_user(), request_id = dtt_audit_request(),
                                before_note = CASE
                                    WHEN NEW.operation = 'DELETE' THEN COALESCE(NEW.before_note,
                                        (SELECT a.before_note FROM entries_audit a
                                          WHERE a.entry_id = NEW.entry_id AND a.subject = 'NOTE'
                                            AND a.request_id = dtt_audit_request() AND a.after_note IS NULL
                                          ORDER BY a.id DESC LIMIT 1))
                                    WHEN NEW.subject = 'ENTRY' AND NEW.operation = 'UPDATE' AND EXISTS (
                                        SELECT 1 FROM entries_audit a
                                         WHERE a.entry_id = NEW.entry_id AND a.subject = 'NOTE'
                                           AND a.request_id = dtt_audit_request() AND a.id < NEW.id)
                                    THEN (SELECT a.before_note FROM entries_audit a
                                           WHERE a.entry_id = NEW.entry_id AND a.subject = 'NOTE'
                                             AND a.request_id = dtt_audit_request() AND a.id < NEW.id
                                           ORDER BY a.id LIMIT 1)
                                    ELSE NEW.before_note END
                              WHERE id = NEW.id;
                            UPDATE entries_audit SET after_note = NEW.after_note
                              WHERE NEW.subject = 'NOTE' AND id = (
                                  SELECT a.id FROM entries_audit a
                                   WHERE a.entry_id = NEW.entry_id AND a.subject = 'ENTRY'
                                     AND a.operation IN ('INSERT', 'UPDATE') AND a.request_id = dtt_audit_request()
                                     AND a.id < NEW.id ORDER BY a.id DESC LIMIT 1);
                        END
                        """);
                initialized.add(connection);
            }
        }
    }

    private static void register(SQLiteConnection connection, String name, Supplier<String> supplier) throws SQLException {
        Function.create(connection, name, new Function() {
            @Override
            protected void xFunc() throws SQLException {
                result(supplier.get());
            }
        }, 0);
    }

    private static String username() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken ? null : authentication.getName();
    }

    private static String requestId() {
        var request = RequestContextHolder.getRequestAttributes();
        if (request == null) return null;
        String key = EntryAuditDataSourceConfig.class.getName() + ".requestId";
        String value = (String) request.getAttribute(key, RequestAttributes.SCOPE_REQUEST);
        if (value == null) {
            value = UUID.randomUUID().toString();
            request.setAttribute(key, value, RequestAttributes.SCOPE_REQUEST);
        }
        return value;
    }
}
