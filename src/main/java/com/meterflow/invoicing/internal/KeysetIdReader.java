package com.meterflow.invoicing.internal;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.batch.item.ItemStreamException;
import org.springframework.batch.item.ItemStreamReader;

/**
 * Restartable reader that pages ids by keyset (id > last). The last id handed out is saved in the
 * step's ExecutionContext at every chunk commit, so a restarted step continues after it.
 */
class KeysetIdReader implements ItemStreamReader<UUID> {

    private final String key;
    private final BiFunction<UUID, Integer, List<UUID>> pager;
    private final int pageSize;
    private final Deque<UUID> buffer = new ArrayDeque<>();
    private UUID lastFetched;
    private UUID lastReturned;
    private boolean exhausted;

    KeysetIdReader(String key, int pageSize, BiFunction<UUID, Integer, List<UUID>> pager) {
        this.key = key;
        this.pager = pager;
        this.pageSize = pageSize;
    }

    @Override
    public UUID read() {
        if (buffer.isEmpty() && !exhausted) {
            List<UUID> page = pager.apply(lastFetched, pageSize);
            buffer.addAll(page);
            if (!page.isEmpty()) lastFetched = page.get(page.size() - 1);
            if (page.size() < pageSize) exhausted = true;
        }
        UUID next = buffer.poll();
        if (next != null) lastReturned = next;
        return next;
    }

    @Override
    public void open(ExecutionContext ctx) throws ItemStreamException {
        if (ctx.containsKey(key)) {
            lastReturned = UUID.fromString(ctx.getString(key));
            lastFetched = lastReturned;
        }
    }

    @Override
    public void update(ExecutionContext ctx) throws ItemStreamException {
        if (lastReturned != null) ctx.putString(key, lastReturned.toString());
    }
}
