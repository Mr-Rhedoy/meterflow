package com.meterflow.catalogue.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.meterflow.shared.CurrencyCode;
import com.meterflow.shared.Json;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Unit tests of every charge type, the decorators and the composite (no Spring, no database). */
class PricingEngineTest {

    static List<ChargeFactory> standardFactories() {
        return new ArrayList<>(List.of(new FlatFeeCharge.Factory(), new PerUnitCharge.Factory(),
                new GraduatedTierCharge.Factory(), new VolumeTierCharge.Factory(), new PackageCharge.Factory(),
                new PerSeatCharge.Factory()));
    }

    final PricingEngine engine = new PricingEngine(standardFactories());

    static PricingContext ctx(Map<String, String> usage, String fraction) {
        return new PricingContext() {
            public CurrencyCode currency() {
                return CurrencyCode.BDT;
            }

            public Usage usage(String m) {
                String q = usage.get(m);
                return q == null ? Usage.NONE : new Usage(new BigDecimal(q), 7);
            }

            public BigDecimal fixedFraction() {
                return new BigDecimal(fraction);
            }
        };
    }

    BigDecimal price(String json, Map<String, String> usage) {
        return price(json, usage, "1");
    }

    BigDecimal price(String json, Map<String, String> usage, String fraction) {
        return engine.compile("test", Json.read(json), CurrencyCode.BDT).price(ctx(usage, fraction)).amount().amount();
    }

    @Test
    void flatFeeIsProrated() {
        String plan = """
                {"charges":[{"type":"flat_fee","amount":"3000"}]}""";
        assertThat(price(plan, Map.of())).isEqualByComparingTo("3000.00");
        assertThat(price(plan, Map.of(), "0.5")).isEqualByComparingTo("1500.00");
        assertThat(price(plan, Map.of(), "0.333333333")).isEqualByComparingTo("1000.00");
    }

    @Test
    void perUnit() {
        assertThat(price("""
                {"charges":[{"type":"per_unit","metric":"sms","unitPrice":"0.35"}]}""", Map.of("sms", "1001")))
                .isEqualByComparingTo("350.35");
    }

    @Test
    void graduatedTiersPriceEachUnitInItsOwnTier() {
        String plan = """
                {"charges":[{"type":"graduated","metric":"api","tiers":[
                  {"upTo":1000,"unitPrice":"0"},{"upTo":10000,"unitPrice":"0.10"},{"upTo":null,"unitPrice":"0.05"}]}]}""";
        assertThat(price(plan, Map.of("api", "500"))).isEqualByComparingTo("0");
        assertThat(price(plan, Map.of("api", "10000"))).isEqualByComparingTo("900.00");     // 9000 x 0.10
        assertThat(price(plan, Map.of("api", "25000"))).isEqualByComparingTo("1650.00");    // 900 + 15000 x 0.05
    }

    @Test
    void volumeTiersPriceAllUnitsAtOneTier() {
        String plan = """
                {"charges":[{"type":"volume","metric":"api","tiers":[
                  {"upTo":1000,"unitPrice":"0.10"},{"upTo":10000,"unitPrice":"0.08"},{"upTo":null,"unitPrice":"0.05","flatFee":"100"}]}]}""";
        assertThat(price(plan, Map.of("api", "1000"))).isEqualByComparingTo("100.00");
        assertThat(price(plan, Map.of("api", "1001"))).isEqualByComparingTo("80.08");
        assertThat(price(plan, Map.of("api", "20000"))).isEqualByComparingTo("1100.00");
        assertThat(price(plan, Map.of("api", "0"))).isEqualByComparingTo("0");
    }

    @Test
    void packagesAreCountedPerStartedPackage() {
        String plan = """
                {"charges":[{"type":"package","metric":"sms","packageSize":1000,"packagePrice":"250"}]}""";
        assertThat(price(plan, Map.of("sms", "0"))).isEqualByComparingTo("0");
        assertThat(price(plan, Map.of("sms", "1"))).isEqualByComparingTo("250");
        assertThat(price(plan, Map.of("sms", "1000"))).isEqualByComparingTo("250");
        assertThat(price(plan, Map.of("sms", "1001"))).isEqualByComparingTo("500");
    }

    @Test
    void perSeatUsesSeatMetricAndProrates() {
        String plan = """
                {"charges":[{"type":"per_seat","metric":"seats","unitPrice":"500"}]}""";
        assertThat(price(plan, Map.of("seats", "12"))).isEqualByComparingTo("6000");
        assertThat(price(plan, Map.of("seats", "12"), "0.25")).isEqualByComparingTo("1500");
        assertThat(price("""
                {"charges":[{"type":"per_seat","seats":3,"unitPrice":"10"}]}""", Map.of())).isEqualByComparingTo("30");
    }

    @Test
    void freeAllowanceIsSubtractedBeforePricing() {
        String plan = """
                {"charges":[{"type":"per_unit","metric":"api","unitPrice":"0.02","freeUnits":10000}]}""";
        assertThat(price(plan, Map.of("api", "9000"))).isEqualByComparingTo("0");
        assertThat(price(plan, Map.of("api", "15000"))).isEqualByComparingTo("100.00");
        var result = engine.compile("t", Json.read(plan), CurrencyCode.BDT).price(ctx(Map.of("api", "15000"), "1"));
        assertThat(result.leaves().get(0).quantity()).isEqualByComparingTo("15000"); // the line shows real usage
    }

    @Test
    void minimumCommitmentTopsUpAndIsProrated() {
        String plan = """
                {"charges":[{"type":"per_unit","metric":"api","unitPrice":"1"}],"minimumCommitment":"5000"}""";
        var r = engine.compile("t", Json.read(plan), CurrencyCode.BDT).price(ctx(Map.of("api", "1200"), "1"));
        assertThat(r.amount().amount()).isEqualByComparingTo("5000");
        assertThat(r.leaves()).hasSize(2);
        assertThat(r.leaves().get(1).amount().amount()).isEqualByComparingTo("3800");
        assertThat(price(plan, Map.of("api", "6000"))).isEqualByComparingTo("6000");
        assertThat(price(plan, Map.of("api", "1000"), "0.5")).isEqualByComparingTo("2500");
    }

    @Test
    void compositeSumsChildrenAndExposesLeavesAsLines() {
        String plan = """
                {"charges":[
                  {"type":"flat_fee","name":"Platform","amount":"1000"},
                  {"type":"graduated","metric":"api","freeUnits":1000,"tiers":[{"upTo":null,"unitPrice":"0.5"}]},
                  {"type":"package","metric":"sms","packageSize":100,"packagePrice":"20"}]}""";
        var r = engine.compile("t", Json.read(plan), CurrencyCode.BDT).price(ctx(Map.of("api", "1500", "sms", "250"), "1"));
        assertThat(r.leaves()).extracting(ChargeResult::name).containsExactly("Platform", "graduated - api", "package - sms");
        assertThat(r.amount().amount()).isEqualByComparingTo("1310.00"); // 1000 + 250 + 60
        assertThat(PricingEngine.metricsOf(engine.compile("t", Json.read(plan), CurrencyCode.BDT))).containsExactly("api", "sms");
    }

    @Test
    void roundingHappensOncePerLine() {
        // 3 x 0.3333 = 0.9999 -> 1.00 (not 3 x 0.33)
        assertThat(price("""
                {"charges":[{"type":"per_unit","metric":"t","unitPrice":"0.3333"}]}""", Map.of("t", "3")))
                .isEqualByComparingTo("1.00");
    }

    @Test
    void rejectsInvalidDefinitions() {
        assertThatThrownBy(() -> price("""
                {"charges":[{"type":"bogus"}]}""", Map.of())).hasMessageContaining("unknown charge type");
        assertThatThrownBy(() -> price("""
                {"charges":[{"type":"graduated","metric":"a","tiers":[{"upTo":null,"unitPrice":"1"},{"upTo":5,"unitPrice":"1"}]}]}""",
                Map.of())).hasMessageContaining("unbounded");
        assertThatThrownBy(() -> price("""
                {"charges":[{"type":"flat_fee","amount":"1","freeUnits":5}]}""", Map.of())).hasMessageContaining("freeUnits");
        assertThatThrownBy(() -> price("{\"charges\":[]}", Map.of())).hasMessageContaining("charges");
    }

    /**
     * QA4: a brand-new charge type, written only in this test, plugs into the engine through its
     * factory. No existing pricing class was modified.
     */
    @Test
    void newChargeTypeNeedsNoChangeToExistingClasses() {
        var factories = standardFactories();
        factories.add(new CappedPerUnitCharge.Factory());
        var extended = new PricingEngine(factories);
        var plan = Json.read("""
                {"charges":[{"type":"capped_per_unit","metric":"api","unitPrice":"0.10","cap":"500"},
                            {"type":"flat_fee","amount":"100"}]}""");
        var r = extended.compile("t", plan, CurrencyCode.BDT).price(ctx(Map.of("api", "20000"), "1"));
        assertThat(r.amount().amount()).isEqualByComparingTo("600.00");
        assertThat(extended.chargeTypes()).contains("capped_per_unit");
    }

    /** Example "instructor" charge type: per unit, but never more than a cap per period. */
    static class CappedPerUnitCharge extends AbstractCharge {
        private final BigDecimal unitPrice;
        private final BigDecimal cap;

        CappedPerUnitCharge(ChargeSpec spec, CurrencyCode currency) {
            super(spec, currency);
            this.unitPrice = spec.decimal("unitPrice");
            this.cap = spec.decimal("cap");
        }

        @Override
        public ChargeKind kind() {
            return ChargeKind.USAGE;
        }

        @Override
        public ChargeResult price(PricingContext ctx) {
            Usage u = usage(ctx);
            BigDecimal raw = u.quantity().multiply(unitPrice);
            BigDecimal amount = raw.min(cap);
            return result(u.quantity(), u.eventCount(), amount,
                    List.of(new CalcStep("min(units x price, cap " + cap + ")", u.quantity(), unitPrice, amount)));
        }

        static class Factory implements ChargeFactory {
            public String type() {
                return "capped_per_unit";
            }

            public Charge create(ChargeSpec spec, CurrencyCode currency) {
                return new CappedPerUnitCharge(spec, currency);
            }
        }
    }
}
