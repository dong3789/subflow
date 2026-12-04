package com.subflow.domain.plan;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PlanRepository extends JpaRepository<Plan, Long> {

    Optional<Plan> findByCode(String code);

    boolean existsByCode(String code);

    boolean existsByCodeAndProjectId(String code, Long projectId);

    boolean existsByCodeAndProjectIsNull(String code);

    List<Plan> findAllByProjectId(Long projectId);

    List<Plan> findAllByProjectIdAndActiveTrueOrderByAmountAsc(Long projectId);

    List<Plan> findAllByActiveTrueOrderByAmountAsc();
}
