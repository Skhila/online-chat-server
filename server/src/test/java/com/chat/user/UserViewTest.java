package com.chat.user;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserViewTest {

    private static AppUser alice() {
        return new AppUser(UUID.randomUUID(), "alice@example.com", "Alice", "hash", Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void tombstoneRendersAsDeletedUser() {
        AppUser u = alice();
        u.tombstone(Instant.parse("2026-02-01T00:00:00Z"));
        UserView v = UserView.of(u);
        assertThat(v.id()).isEqualTo(u.getId());
        assertThat(v.username()).isEqualTo("deleted user");
        assertThat(v.deleted()).isTrue();
        assertThat(v.email()).isNull();
    }

    @Test
    void activeUserRendersOwnName() {
        UserView v = UserView.of(alice());
        assertThat(v.username()).isEqualTo("Alice");
        assertThat(v.deleted()).isFalse();
    }
}
