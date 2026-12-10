package com.meterflow.catalogue.internal;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;

@Entity
@Table(name = "tax_rule")
class TaxRuleEntity {
    @Id
    String code;
    String name;
    BigDecimal rate;
}
