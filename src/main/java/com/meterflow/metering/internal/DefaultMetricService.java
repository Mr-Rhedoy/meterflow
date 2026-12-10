package com.meterflow.metering.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.meterflow.metering.MetricDefinition;
import com.meterflow.metering.MetricService;
import com.meterflow.shared.ApiException;
import com.meterflow.shared.Json;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DefaultMetricService implements MetricService {

    private static final Pattern CODE = Pattern.compile("[a-zA-Z0-9_.-]{1,64}");
    private final MetricRepository repository;
    private final Clock clock;
    private final Map<String, MetricDefinition> cache = new ConcurrentHashMap<>();

    DefaultMetricService(MetricRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    @Transactional
    public MetricDefinition define(MetricDefinition d) {
        if (d.code() == null || !CODE.matcher(d.code()).matches()) throw ApiException.badRequest("invalid metric code");
        if (d.aggregation() == null) throw ApiException.badRequest("aggregation is required");
        if (d.aggregation().requiresField() && (d.fieldName() == null || d.fieldName().isBlank())) {
            throw ApiException.badRequest(d.aggregation() + " needs fieldName");
        }
        if (repository.existsById(d.code())) throw ApiException.conflict("metric " + d.code() + " already exists");
        var e = new MetricEntity();
        e.code = d.code();
        e.name = d.name() == null ? d.code() : d.name();
        e.aggregation = d.aggregation();
        e.fieldName = d.fieldName();
        e.filters = Json.write(d.filters());
        e.createdAt = clock.instant();
        repository.save(e);
        var saved = toDefinition(e);
        cache.put(saved.code(), saved);
        return saved;
    }

    @Override
    public Optional<MetricDefinition> find(String code) {
        var hit = cache.get(code);
        if (hit != null) return Optional.of(hit);
        var found = repository.findById(code).map(DefaultMetricService::toDefinition);
        found.ifPresent(m -> cache.put(code, m));
        return found;
    }

    @Override
    public MetricDefinition get(String code) {
        return find(code).orElseThrow(() -> ApiException.notFound("metric " + code));
    }

    @Override
    public List<MetricDefinition> list() {
        return repository.findAll().stream().map(DefaultMetricService::toDefinition)
                .sorted(Comparator.comparing(MetricDefinition::code)).toList();
    }

    @Override
    public boolean exists(String code) {
        return code != null && find(code).isPresent();
    }

    static MetricDefinition toDefinition(MetricEntity e) {
        Map<String, Object> filters = e.filters == null ? Map.of()
                : Json.MAPPER.convertValue(Json.read(e.filters), new TypeReference<Map<String, Object>>() { });
        return new MetricDefinition(e.code, e.name, e.aggregation, e.fieldName, filters);
    }
}
