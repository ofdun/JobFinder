package com.ofdun.jobfinder.services.runtime;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;

public final class Database implements AutoCloseable {
    private final HikariDataSource pool;

    public Database() {
        var config = new HikariConfig();
        config.setJdbcUrl(
                "jdbc:postgresql://"
                        + Environment.get("DB_HOST", "postgres")
                        + ":5432/"
                        + Environment.get("DB_NAME", "jobfinder"));
        config.setUsername(Environment.get("DB_USER", "user"));
        config.setPassword(Environment.secret("DB_PASSWORD", ""));
        config.setMaximumPoolSize(3);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(2000);
        config.setReadOnly(Environment.readOnly());
        config.setConnectionInitSql("SET statement_timeout = '5s'");
        pool = new HikariDataSource(config);
    }

    public Connection connection() throws java.sql.SQLException {
        return pool.getConnection();
    }

    public boolean ready() {
        try (var c = connection();
                var s = c.createStatement()) {
            s.execute("SELECT 1");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public void close() {
        pool.close();
    }
}
