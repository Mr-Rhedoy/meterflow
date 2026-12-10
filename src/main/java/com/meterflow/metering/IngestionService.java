package com.meterflow.metering;

import java.util.List;

/** Public ingestion API (also used by tests and benchmarks without HTTP). */
public interface IngestionService {

    int MAX_BATCH = 1000;

    IngestionResult ingest(List<UsageEventInput> events);
}
