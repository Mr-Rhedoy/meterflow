-- Demo "time travel": keeps the business-clock offset across restarts (only used when meterflow.clock.adjustable=true).
CREATE TABLE clock_offset (
    id      INT PRIMARY KEY CHECK (id = 1),
    seconds BIGINT NOT NULL
);
