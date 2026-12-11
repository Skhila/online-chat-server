package com.chat.user;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<AppUser, UUID> {

    // Native: a JPQL enum literal renders as 'ACTIVE'::UserStatus, but the Postgres type is user_status.
    @Query(value = "select * from app_user where lower(email) = :email and status = 'ACTIVE'", nativeQuery = true)
    Optional<AppUser> findActiveByEmail(@Param("email") String normalizedEmail);

    /**
     * Row lock that serializes every writer of one user row (password change, reset, deletion, session creation at
     * login). Must be the first load of the user in the transaction, so the entity is read from the row as it is once
     * the lock is held; callers re-check {@code ACTIVE} afterwards.
     *
     * <p>{@code FOR NO KEY UPDATE} rather than JPA's PESSIMISTIC_WRITE (Hibernate renders {@code FOR UPDATE}): it
     * still excludes the other writers but not the {@code KEY SHARE} locks that inserts referencing the user take
     * (sessions, reset tokens), so a reset request racing a deletion cannot deadlock on the token rows.
     */
    @Query(value = "select * from app_user where id = :id for no key update", nativeQuery = true)
    Optional<AppUser> findByIdForUpdate(@Param("id") UUID id);
}
