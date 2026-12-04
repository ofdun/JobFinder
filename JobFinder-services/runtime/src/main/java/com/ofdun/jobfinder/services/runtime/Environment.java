package com.ofdun.jobfinder.services.runtime;

import java.nio.file.Files;
import java.nio.file.Path;

public final class Environment {
    private Environment() {}

    public static String get(String key, String fallback) {
        return System.getenv().getOrDefault(key, fallback);
    }

    public static boolean readOnly() {
        return Boolean.parseBoolean(get("APP_READ_ONLY", "false"));
    }

    public static String secret(String key, String fallback) {
        String path = System.getenv(key + "_FILE");
        try {
            return path == null ? get(key, fallback) : Files.readString(Path.of(path)).trim();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot read secret file for " + key, e);
        }
    }
}
