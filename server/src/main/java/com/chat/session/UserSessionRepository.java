package com.chat.session;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;

public interface UserSessionRepository extends JpaRepository<UserSession, UUID> {
    Optional<UserSession> findByTokenHash(byte[] tokenHash);

    @Modifying
    int deleteByExpiresAtLessThanEqual(Instant now);

    /** Bulk delete by id: idempotent, returns 0 (never throws) when the row is already gone. */
    @Modifying
    @org.springframework.data.jpa.repository.Query("delete from UserSession s where s.id = :id")
    int deleteByIdIfPresent(@org.springframework.data.repository.query.Param("id") UUID id);
}
