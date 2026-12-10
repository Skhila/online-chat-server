package com.chat.user;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<AppUser, UUID> {

    @Query("select u from AppUser u where lower(u.email) = :email and u.status = com.chat.user.UserStatus.ACTIVE")
    Optional<AppUser> findActiveByEmail(@Param("email") String normalizedEmail);
}
