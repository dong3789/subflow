package com.subflow.domain.customer;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CustomerRepository extends JpaRepository<Customer, Long> {

    Optional<Customer> findByEmail(String email);

    Optional<Customer> findByExternalKey(String externalKey);

    boolean existsByEmail(String email);

    boolean existsByEmailAndProjectId(String email, Long projectId);

    boolean existsByEmailAndProjectIsNull(String email);

    boolean existsByExternalKeyAndProjectId(String externalKey, Long projectId);

    boolean existsByExternalKeyAndProjectIsNull(String externalKey);
}
