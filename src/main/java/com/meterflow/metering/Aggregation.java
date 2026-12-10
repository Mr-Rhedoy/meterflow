package com.meterflow.metering;

/**
 * How a billable metric aggregates events. Each constant is a Strategy that renders the SQL
 * aggregate for its kind; {@code value} is either the event quantity or a numeric property.
 */
public enum Aggregation {
    SUM {
        @Override
        public String sql(String value, boolean hasField) {
            return "coalesce(sum(" + value + "), 0)";
        }
    },
    COUNT {
        @Override
        public String sql(String value, boolean hasField) {
            return "count(*)";
        }
    },
    MAX {
        @Override
        public String sql(String value, boolean hasField) {
            return "coalesce(max(" + value + "), 0)";
        }
    },
    UNIQUE_COUNT {
        @Override
        public String sql(String value, boolean hasField) {
            if (!hasField) throw new IllegalStateException("UNIQUE_COUNT requires a field");
            return "count(distinct properties ->> ?)";
        }

        @Override
        public boolean bindsFieldInAggregate() {
            return true;
        }
    },
    LATEST {
        @Override
        public String sql(String value, boolean hasField) {
            return "coalesce((array_agg(" + value + " order by occurred_at desc, id desc))[1], 0)";
        }
    };

    /** SQL aggregate expression; {@code value} is the per-event numeric expression. */
    public abstract String sql(String value, boolean hasField);

    public boolean bindsFieldInAggregate() {
        return false;
    }

    public boolean requiresField() {
        return this == UNIQUE_COUNT;
    }
}
