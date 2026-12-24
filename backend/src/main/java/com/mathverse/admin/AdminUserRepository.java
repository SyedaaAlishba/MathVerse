package com.mathverse.admin;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AdminUserRepository extends JpaRepository<AdminUser, UUID> {

    Optional<AdminUser> findByUsername(String username);

    boolean existsByUsername(String username);

    boolean existsByStatus(AdminUserStatus status);

    /**
     * Transaction-scoped advisory lock serializing one-time Admin bootstrap
     * check-and-insert so concurrent startups cannot create duplicates.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(900005)", nativeQuery = true)
    void acquireBootstrapWriteLock();

    List<AdminUser> findByStatus(AdminUserStatus status);
}
