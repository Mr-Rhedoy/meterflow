package com.meterflow.metering;

import java.util.List;
import java.util.Optional;

/** Public API of the metric registry. */
public interface MetricService {

    MetricDefinition define(MetricDefinition definition);

    Optional<MetricDefinition> find(String code);

    MetricDefinition get(String code);

    List<MetricDefinition> list();

    boolean exists(String code);
}
