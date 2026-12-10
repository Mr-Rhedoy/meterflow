package com.meterflow.catalogue.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface PlanRepository extends JpaRepository<PlanEntity, String> {
}

interface PlanVersionRepository extends JpaRepository<PlanVersionEntity, UUID> {
    List<PlanVersionEntity> findByPlanCodeOrderByVersionAsc(String planCode);

    Optional<PlanVersionEntity> findFirstByPlanCodeOrderByVersionDesc(String planCode);

    Optional<PlanVersionEntity> findByPlanCodeAndVersion(String planCode, int version);
}

interface TaxRuleRepository extends JpaRepository<TaxRuleEntity, String> {
}
