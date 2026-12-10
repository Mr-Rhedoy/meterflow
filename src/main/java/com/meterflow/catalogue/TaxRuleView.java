package com.meterflow.catalogue;

import java.math.BigDecimal;

/** A configured tax rule, e.g. VAT at 15% (rate 0.15). */
public record TaxRuleView(String code, String name, BigDecimal rate) {
}
