package com.chat.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;

/** Singleton containers shared by every integration test (one Spring context). */
public final class Containers {

    public static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    public static final GenericContainer<?> MAILPIT =
            new GenericContainer<>("axllent/mailpit:latest").withExposedPorts(1025, 8025);

    static {
        POSTGRES.start();
        MAILPIT.start();
    }

    private Containers() {}

    public static void register(DynamicPropertyRegistry r) {
        r.add("spring.mail.host", MAILPIT::getHost);
        r.add("spring.mail.port", () -> MAILPIT.getMappedPort(1025));
    }

    /** Base URL of the Mailpit HTTP API. */
    public static String mailpitApi() {
        return "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025);
    }
}
