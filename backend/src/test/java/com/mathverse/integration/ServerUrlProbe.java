package com.mathverse.integration;

/**
 * Probe main for verifying that {@link IsolatedTestSchema#serverUrl()} reads
 * {@code TEST_DB_HOST} and {@code TEST_DB_PORT} from the real process environment
 * of a child JVM, not merely from explicit method parameters.
 * <p>
 * Run via {@link ProcessBuilder} in {@link IsolatedTestSchemaTest}; the child JVM
 * inherits only the environment variables we explicitly set, so any value printed
 * must have come from {@code System.getenv()}.
 */
public final class ServerUrlProbe {

    private ServerUrlProbe() {
    }

    public static void main(String[] args) {
        System.out.println(IsolatedTestSchema.serverUrl());
    }
}
