package com.meterflow.metering.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.meterflow.metering.EventClaims;
import com.meterflow.metering.MetricDefinition;
import com.meterflow.metering.MetricService;
import com.meterflow.metering.UsageAggregate;
import com.meterflow.metering.UsageQuery;
import com.meterflow.metering.UsageScope;
import com.meterflow.shared.Json;
import com.meterflow.shared.Period;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC access to the usage_event log. Hot paths (batch insert, aggregation, claiming) are plain SQL
 * for speed; one round trip inserts a whole batch and reports which keys were new.
 */
@Repository
class EventStore implements UsageQuery, EventClaims {

    private final JdbcTemplate jdbc;
    private final MetricService metrics;

    EventStore(JdbcTemplate jdbc, MetricService metrics) {
        this.jdbc = jdbc;
        this.metrics = metrics;
    }

    record Row(String customerId, String metric, BigDecimal quantity, Instant occurredAt, String key,
               String propertiesJson) {
    }

    /** Inserts rows, ignoring (customer, idempotency key) duplicates. Returns the number inserted. */
    int insertIgnoringDuplicates(List<Row> rows, Instant receivedAt) {
        if (rows.isEmpty()) return 0;
        int n = rows.size();
        String[] customers = new String[n], metricCodes = new String[n], quantities = new String[n],
                occurred = new String[n], keys = new String[n], props = new String[n];
        for (int i = 0; i < n; i++) {
            Row r = rows.get(i);
            customers[i] = r.customerId();
            metricCodes[i] = r.metric();
            quantities[i] = r.quantity().toPlainString();
            occurred[i] = r.occurredAt().toString();
            keys[i] = r.key();
            props[i] = r.propertiesJson();
        }
        String sql = """
                insert into usage_event (customer_id, metric_code, quantity, occurred_at, idempotency_key, properties, received_at)
                select c, m, q::numeric, o::timestamptz, k, p::jsonb, ?
                from unnest(?::text[], ?::text[], ?::text[], ?::text[], ?::text[], ?::text[]) as t(c, m, q, o, k, p)
                on conflict (customer_id, idempotency_key) do nothing
                """;
        Integer inserted = jdbc.execute((Connection con) -> {
            try (var ps = con.prepareStatement(sql)) {
                ps.setTimestamp(1, Timestamp.from(receivedAt));
                ps.setArray(2, textArray(con, customers));
                ps.setArray(3, textArray(con, metricCodes));
                ps.setArray(4, textArray(con, quantities));
                ps.setArray(5, textArray(con, occurred));
                ps.setArray(6, textArray(con, keys));
                ps.setArray(7, textArray(con, props));
                return ps.executeUpdate();
            }
        });
        return inserted == null ? 0 : inserted;
    }

    private static Array textArray(Connection con, String[] values) throws java.sql.SQLException {
        return con.createArrayOf("text", values);
    }

    // ------------------------------------------------------------------ aggregation

    @Override
    public UsageAggregate aggregate(String metricCode, UsageScope scope) {
        MetricDefinition metric = metrics.get(metricCode);
        List<Object> args = new ArrayList<>();
        boolean hasField = metric.fieldName() != null && !metric.fieldName().isBlank();
        String value = hasField ? "(properties ->> '" + safeField(metric.fieldName()) + "')::numeric" : "quantity";
        String agg = metric.aggregation().sql(value, hasField);
        if (metric.aggregation().bindsFieldInAggregate()) args.add(metric.fieldName());
        StringBuilder sql = new StringBuilder("select ").append(agg).append(", count(*) from usage_event where ");
        appendWhere(sql, args, metric, scope);
        return jdbc.queryForObject(sql.toString(), (rs, i) ->
                new UsageAggregate(metricCode, rs.getBigDecimal(1).stripTrailingZeros(), rs.getLong(2)), args.toArray());
    }

    @Override
    public List<EventSample> sample(String metricCode, UsageScope scope, int limit) {
        MetricDefinition metric = metrics.get(metricCode);
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("""
                select id, idempotency_key, quantity, occurred_at, received_at, billing_status, properties::text
                from usage_event where\s""");
        appendWhere(sql, args, metric, scope);
        sql.append(" order by occurred_at, id limit ?");
        args.add(limit);
        return jdbc.query(sql.toString(), (rs, i) -> new EventSample(rs.getLong(1), rs.getString(2),
                rs.getBigDecimal(3).stripTrailingZeros(), rs.getTimestamp(4).toInstant(), rs.getTimestamp(5).toInstant(),
                rs.getString(6), Json.MAPPER.convertValue(Json.read(rs.getString(7)),
                        new TypeReference<Map<String, Object>>() { })), args.toArray());
    }

    private void appendWhere(StringBuilder sql, List<Object> args, MetricDefinition metric, UsageScope scope) {
        sql.append("customer_id = ? and metric_code = ? and occurred_at >= ? and occurred_at < ?");
        args.add(scope.customerId());
        args.add(metric.code());
        args.add(Timestamp.from(scope.from()));
        args.add(Timestamp.from(scope.to()));
        switch (scope.mode()) {
            case ALL -> sql.append(" and coalesce(billing_status, 'BILLED') in ('BILLED', 'ADJUSTMENT')");
            case ON_INVOICE -> {
                sql.append(" and invoice_id = ? and billing_status in ('BILLED', 'ADJUSTMENT')");
                args.add(scope.invoiceId());
            }
            case CHARGED -> sql.append(" and invoice_id is not null and billing_status in ('BILLED', 'ADJUSTMENT')");
            case CHARGED_BEFORE -> {
                sql.append(" and invoice_id is not null and invoice_id <> ? and billing_status in ('BILLED', 'ADJUSTMENT')");
                args.add(scope.invoiceId());
            }
            case PENDING_LATE -> {
                sql.append(" and invoice_id is null and received_at <= ?");
                args.add(Timestamp.from(scope.receivedBefore()));
            }
            case CHARGED_OR_PENDING -> {
                sql.append(" and ((invoice_id is not null and billing_status in ('BILLED', 'ADJUSTMENT'))"
                        + " or (invoice_id is null and received_at <= ?))");
                args.add(Timestamp.from(scope.receivedBefore()));
            }
        }
        for (var f : metric.filters().entrySet()) {
            if (f.getValue() instanceof Collection<?> values) {
                sql.append(" and properties ->> ? = any(?::text[])");
                args.add(f.getKey());
                args.add(values.stream().map(String::valueOf).toList().toArray(String[]::new));
            } else {
                sql.append(" and properties ->> ? = ?");
                args.add(f.getKey());
                args.add(String.valueOf(f.getValue()));
            }
        }
    }

    private static String safeField(String field) {
        if (!field.matches("[a-zA-Z0-9_]{1,64}")) throw new IllegalArgumentException("invalid field name " + field);
        return field;
    }

    @Override
    public List<RecentEvent> recent(String customerId, int limit) {
        String sql = "select id, customer_id, metric_code, quantity, occurred_at, received_at, idempotency_key, properties::text,"
                + " processed, invoice_id, billing_status from usage_event"
                + (customerId == null ? "" : " where customer_id = ?") + " order by id desc limit ?";
        Object[] args = customerId == null ? new Object[]{limit} : new Object[]{customerId, limit};
        return jdbc.query(sql, (rs, i) -> new RecentEvent(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getBigDecimal(4).stripTrailingZeros(), rs.getTimestamp(5).toInstant(), rs.getTimestamp(6).toInstant(),
                rs.getString(7), Json.MAPPER.convertValue(Json.read(rs.getString(8)), new TypeReference<Map<String, Object>>() { }),
                rs.getBoolean(9), (UUID) rs.getObject(10), rs.getString(11)), args);
    }

    @Override
    public Map<String, Long> statusCounts(UUID invoiceId) {
        Map<String, Long> out = new LinkedHashMap<>();
        jdbc.query("select coalesce(billing_status, 'UNCLASSIFIED'), count(*) from usage_event where invoice_id = ? group by 1 order by 1",
                rs -> {
                    out.put(rs.getString(1), rs.getLong(2));
                }, invoiceId);
        return out;
    }

    // ------------------------------------------------------------------ claims

    @Override
    public Claim claimUnbilled(String customerId, Instant before, UUID invoiceId) {
        return jdbc.queryForObject("""
                with claimed as (
                    update usage_event set invoice_id = ?
                    where customer_id = ? and invoice_id is null and occurred_at < ?
                    returning occurred_at)
                select count(*), min(occurred_at) from claimed
                """, (rs, i) -> new Claim(rs.getLong(1),
                rs.getTimestamp(2) == null ? null : rs.getTimestamp(2).toInstant()),
                invoiceId, customerId, Timestamp.from(before));
    }

    @Override
    public void classify(UUID invoiceId, Period current, List<Period> earlierPeriods, Duration grace) {
        jdbc.update("update usage_event set billing_status = 'BILLED' where invoice_id = ? and billing_status is null "
                        + "and occurred_at >= ? and occurred_at < ?",
                invoiceId, Timestamp.from(current.start()), Timestamp.from(current.end()));
        for (Period p : earlierPeriods) {
            jdbc.update("""
                    update usage_event
                       set billing_status = case when received_at <= ? then 'ADJUSTMENT' else 'EXPIRED' end
                     where invoice_id = ? and billing_status is null and occurred_at >= ? and occurred_at < ?
                    """, Timestamp.from(p.end().plus(grace)), invoiceId,
                    Timestamp.from(p.start()), Timestamp.from(p.end()));
        }
        jdbc.update("update usage_event set billing_status = 'UNBILLABLE' where invoice_id = ? and billing_status is null",
                invoiceId);
    }

    // ------------------------------------------------------------------ queue

    /** Consumes up to {@code limit} unprocessed events (SKIP LOCKED, so workers can run in parallel). */
    Set<String> consumeQueue(int limit, int[] countOut) {
        List<String> customers = jdbc.queryForList("""
                with batch as (
                    select id from usage_event where not processed order by id limit ? for update skip locked)
                update usage_event e set processed = true from batch where e.id = batch.id
                returning e.customer_id
                """, String.class, limit);
        countOut[0] = customers.size();
        return new HashSet<>(customers);
    }
}
