package com.chat.session;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;

public interface UserSessionRepository extends JpaRepository<UserSession, UUID> {
    /**
     * The session with this token hash, only if its user is ACTIVE: a session left behind by a deleted (or otherwise
     * non-active) account never authenticates. Native: see UserRepository on the user_status enum.
     */
    @org.springframework.data.jpa.repository.Query(value = "select s.* from user_session s join app_user u on u.id = s.user_id "
            + "where s.token_hash = :hash and u.status = 'ACTIVE'", nativeQuery = true)
    Optional<UserSession> findByTokenHashOfActiveUser(@org.springframework.data.repository.query.Param("hash") byte[] tokenHash);

    @Modifying
    int deleteByExpiresAtLessThanEqual(Instant now);

    /**
     * Sliding refresh as one bulk statement: returns 0 (never throws) when the row was deleted concurrently (revoke,
     * reset, cleanup), unlike a managed-entity UPDATE, which fails on the row count.
     */
    @Modifying
    @org.springframework.data.jpa.repository.Query(
            "update UserSession s set s.lastSeenAt = :now, s.expiresAt = :expiresAt where s.id = :id")
    int touch(@org.springframework.data.repository.query.Param("id") java.util.UUID id,
            @org.springframework.data.repository.query.Param("now") Instant now,
            @org.springframework.data.repository.query.Param("expiresAt") Instant expiresAt);

    /** Bulk delete by id: idempotent, returns 0 (never throws) when the row is already gone. */
    @Modifying
    @org.springframework.data.jpa.repository.Query("delete from UserSession s where s.id = :id")
    int deleteByIdIfPresent(@org.springframework.data.repository.query.Param("id") UUID id);

    List<UserSession> findByUserIdOrderByLastSeenAtDesc(UUID userId);

    /** Bulk delete scoped to the owner: returns 0 when the row is absent or belongs to someone else. */
    @Modifying
    @org.springframework.data.jpa.repository.Query("delete from UserSession s where s.id = :id and s.userId = :userId")
    int deleteByIdAndUserIdIfPresent(@org.springframework.data.repository.query.Param("id") UUID id,
            @org.springframework.data.repository.query.Param("userId") UUID userId);

    @org.springframework.data.jpa.repository.Query("select s.id from UserSession s where s.userId = :userId")
    List<UUID> findIdsByUserId(@org.springframework.data.repository.query.Param("userId") UUID userId);

    @org.springframework.data.jpa.repository.Query(
            "select s.id from UserSession s where s.userId = :userId and s.id <> :keep")
    List<UUID> findIdsByUserIdExcept(@org.springframework.data.repository.query.Param("userId") UUID userId,
            @org.springframework.data.repository.query.Param("keep") UUID keep);

    @Modifying
    @org.springframework.data.jpa.repository.Query("delete from UserSession s where s.id in :ids")
    int deleteAllByIdsIfPresent(@org.springframework.data.repository.query.Param("ids") List<UUID> ids);
}
