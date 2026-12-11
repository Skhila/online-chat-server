package com.chat.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/** Flyway outOfOrder is a local-dev convenience for parallel migration ranges (CLAUDE.md); it must never be the default. */
class FlywayOutOfOrderProfileTest {

    private static Object property(String file, String key) throws IOException {
        for (PropertySource<?> source : new YamlPropertySourceLoader().load(file, new ClassPathResource(file))) {
            Object value = source.getProperty(key);
            if (value != null) return value;
        }
        return null;
    }

    @Test
    void defaultConfigDoesNotEnableOutOfOrder() throws IOException {
        assertThat(property("application.yml", "spring.flyway.out-of-order")).isNull();
    }

    @Test
    void localProfileEnablesOutOfOrder() throws IOException {
        assertThat(property("application-local.yml", "spring.flyway.out-of-order")).isEqualTo(true);
    }
}
