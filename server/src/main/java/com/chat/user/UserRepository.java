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
}
