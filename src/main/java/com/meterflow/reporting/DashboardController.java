package com.meterflow.reporting;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin dashboard figures (read side, plain SQL for speed). */
@RestController
@RequestMapping("/api/v1/dashboard")
class DashboardController {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    DashboardController(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @GetMapping
    @Transactional(readOnly = true)
    Map<String, Object> dashboard() {
        Instant now = clock.instant();
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("now", now);
        d.put("customers", count("select count(*) from customer"));
        d.put("subscriptionsByStatus", groups("select status, count(*) from subscription group by 1"));
        d.put("eventsTotal", count("select count(*) from usage_event"));
        d.put("eventsLast24h", jdbc.queryForObject("select count(*) from usage_event where received_at > ?", Long.class,
                Timestamp.from(now.minus(Duration.ofHours(24)))));
        d.put("queueDepth", count("select count(*) from usage_event where not processed"));
        d.put("eventsByBillingStatus", groups("select coalesce(billing_status, 'UNBILLED'), count(*) from usage_event group by 1"));
        d.put("invoicesByStatus", groups("select status, count(*) from invoice group by 1"));
        d.put("revenueByCurrency", jdbc.queryForList(
                "select currency, sum(total) as invoiced, sum(case when status = 'PAID' then total else 0 end) as collected, "
                        + "sum(case when status = 'FINALISED' then amount_due else 0 end) as outstanding "
                        + "from invoice where status in ('FINALISED', 'PAID') group by currency order by currency"));
        d.put("revenueByMonth", jdbc.queryForList(
                "select to_char(period_start at time zone 'UTC', 'YYYY-MM') as month, currency, sum(total) as total "
                        + "from invoice where status in ('FINALISED', 'PAID') group by 1, 2 order by 1"));
        d.put("eventsByDay", jdbc.queryForList(
                "select to_char(occurred_at at time zone 'UTC', 'YYYY-MM-DD') as day, count(*) as events "
                        + "from usage_event where occurred_at > ? group by 1 order by 1",
                Timestamp.from(now.minus(Duration.ofDays(30)))));
        d.put("dunningByState", groups("select state, count(*) from dunning_case group by 1"));
        d.put("accountsByStatus", groups("select status, count(*) from account_standing group by 1"));
        d.put("webhooksByStatus", groups("select status, count(*) from webhook_delivery group by 1"));
        d.put("topCustomers", jdbc.queryForList(
                "select customer_id, currency, sum(total) as total from invoice where status in ('FINALISED', 'PAID') "
                        + "group by 1, 2 order by 3 desc limit 5"));
        return d;
    }

    private long count(String sql) {
        Long v = jdbc.queryForObject(sql, Long.class);
        return v == null ? 0 : v;
    }

    private Map<String, Long> groups(String sql) {
        Map<String, Long> m = new LinkedHashMap<>();
        jdbc.query(sql, rs -> {
            m.put(rs.getString(1), rs.getLong(2));
        });
        return m;
    }

}
