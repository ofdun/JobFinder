package com.ofdun.jobfinder.services;

public final class DatabaseMigrations {
    public static void main(String[] args) {
        org.flywaydb.core.Flyway.configure()
                .dataSource(
                        System.getenv()
                                .getOrDefault(
                                        "SPRING_DATASOURCE_URL",
                                        "jdbc:postgresql://postgres:5432/jobfinder"),
                        System.getenv().getOrDefault("DB_USER", "user"),
                        System.getenv().getOrDefault("DB_PASSWORD", "password"))
                .schemas("jobfinder")
                .baselineOnMigrate(true)
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }
}
