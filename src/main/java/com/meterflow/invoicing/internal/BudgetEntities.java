package com.meterflow.invoicing.internal;

import com.meterflow.shared.CurrencyCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import org.springframework.data.jpa.repository.JpaRepository;

@Entity
@Table(name = "budget")
class Budget {
    @Id
    @Column(name = "customer_id")
    String customerId;
    BigDecimal amount;
    @Enumerated(EnumType.STRING)
    CurrencyCode currency;
}

interface BudgetRepository extends JpaRepository<Budget, String> {
}
