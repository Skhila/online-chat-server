package com.chat.auth;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, UUID> {

    @Modifying
    @Query("delete from PasswordResetToken t where t.userId = :userId")
    int deleteAllByUserId(@Param("userId") UUID userId);

    @Modifying
    @Query("delete from PasswordResetToken t where t.userId = :userId and t.usedAt is null")
    int deleteUnusedByUserId(@Param("userId") UUID userId);

    @Modifying
    @Query("delete from PasswordResetToken t where t.expiresAt <= :now")
    int deleteExpired(@Param("now") Instant now);

    /** Owner of a token (used or not); only to know which user row to lock before {@link #consume}. */
    @Query("select t.userId from PasswordResetToken t where t.tokenHash = :hash")
    java.util.Optional<UUID> findUserIdByTokenHash(@Param("hash") byte[] hash);

    /**
     * Atomically consumes a token: a single statement, so of any concurrent submissions exactly one gets a row
     * back. Returns the owning user id, or an empty list when the token is unknown, used or expired.
     */
    @Query(value = "UPDATE password_reset_token SET used_at = :now "
            + "WHERE token_hash = :hash AND used_at IS NULL AND expires_at > :now RETURNING user_id",
            nativeQuery = true)
    List<UUID> consume(@Param("hash") byte[] hash, @Param("now") Instant now);
}
