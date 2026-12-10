package com.meterflow.shared;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Shows the business clock; in the demo profile it can be moved forward (time travel). */
@RestController
@RequestMapping("/api/v1/clock")
class ClockController {

    private final Clock clock;
    private final AdjustableClock adjustable;
    private final boolean enabled;
    private final JdbcTemplate jdbc;

    ClockController(Clock clock, AdjustableClock adjustable, JdbcTemplate jdbc,
                    @Value("${meterflow.clock.adjustable:false}") boolean enabled) {
        this.clock = clock;
        this.adjustable = adjustable;
        this.jdbc = jdbc;
        this.enabled = enabled;
    }

    /** In the demo, business time survives a restart (otherwise data would sit "in the future"). */
    @EventListener(ApplicationReadyEvent.class)
    void restoreOffset() {
        if (!enabled) return;
        jdbc.query("SELECT seconds FROM clock_offset WHERE id = 1", rs -> {
            adjustable.reset();
            adjustable.advance(Duration.ofSeconds(rs.getLong(1)));
        });
    }

    private void saveOffset() {
        jdbc.update("INSERT INTO clock_offset (id, seconds) VALUES (1, ?) ON CONFLICT (id) DO UPDATE SET seconds = EXCLUDED.seconds",
                adjustable.offset().getSeconds());
    }

    record Advance(Integer days, Integer hours, Integer minutes) {
    }

    @GetMapping
    Map<String, Object> now() {
        return Map.of("now", clock.instant(), "offsetSeconds", adjustable.offset().getSeconds(), "adjustable", enabled);
    }

    @PostMapping("/advance")
    Map<String, Object> advance(@RequestBody Advance a) {
        check();
        adjustable.advance(Duration.ofDays(a.days() == null ? 0 : a.days())
                .plusHours(a.hours() == null ? 0 : a.hours()).plusMinutes(a.minutes() == null ? 0 : a.minutes()));
        saveOffset();
        return now();
    }

    @PostMapping("/reset")
    Map<String, Object> reset() {
        check();
        adjustable.reset();
        saveOffset();
        return now();
    }

    private void check() {
        if (!enabled) throw new ApiException(HttpStatus.FORBIDDEN, "time travel is only enabled in the demo profile");
    }
}
