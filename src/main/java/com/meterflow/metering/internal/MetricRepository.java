package com.meterflow.metering.internal;

import org.springframework.data.jpa.repository.JpaRepository;

interface MetricRepository extends JpaRepository<MetricEntity, String> {
}
