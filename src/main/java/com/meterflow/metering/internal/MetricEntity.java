package com.meterflow.metering.internal;

import com.meterflow.metering.Aggregation;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "billable_metric")
class MetricEntity {

    @Id
    String code;
    String name;
    @Enumerated(EnumType.STRING)
    Aggregation aggregation;
    @Column(name = "field_name")
    String fieldName;
    @JdbcTypeCode(SqlTypes.JSON)
    String filters;
    @Column(name = "created_at")
    Instant createdAt;
}
