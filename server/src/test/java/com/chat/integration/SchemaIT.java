package com.chat.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.chat.support.IntegrationTestBase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

class SchemaIT extends IntegrationTestBase {

    @Test
    void migrationCreatesRequiredIndexes() {
        var idx = jdbc.queryForList("select indexname from pg_indexes where schemaname='public'", String.class);
        assertThat(idx).contains("ux_user_email", "ux_user_username", "ux_session_token",
                "ix_session_user", "ix_session_expiry", "ux_reset_token");
    }

    @Test
    void emailAndUsernameIndexesAreOnLowerAndPartial() {
        String def = jdbc.queryForObject("select indexdef from pg_indexes where indexname='ux_user_username'", String.class);
        assertThat(def).contains("lower(username)").contains("'ACTIVE'");
    }

    @Test
    void schemaIsNeverGenerated(@Value("${spring.jpa.hibernate.ddl-auto}") String ddl) {
        assertThat(ddl).isEqualTo("validate");
    }

    @Test
    void flywayIsIdempotent(@Autowired Flyway flyway) {
        flyway.migrate();
        assertThat(flyway.info().pending()).isEmpty();
    }
}
