package com.garrage.dvm.container;

import com.garrage.dvm.model.DVMRecord;
import com.garrage.dvm.offset.OffsetStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;

import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Single-threaded polling container for one {@code @DVMListener} endpoint.
 *
 * <p>Lifecycle:
 * <ol>
 *   <li>On start: load last committed offset from {@link OffsetStore}.</li>
 *   <li>Poll loop: fetch rows WHERE LS_TIMESTAMP &gt; offset ORDER BY LS_TIMESTAMP ASC.</li>
 *   <li>Invoke listener method per record; commit offset after each successful call.</li>
 *   <li>If no rows found, sleep {@code pollIntervalMs} before next poll.</li>
 *   <li>On stop: drain in-flight records then shut down the executor.</li>
 * </ol>
 *
 * <p>Ordering guarantee relies on single-threaded execution — never change the
 * executor pool size.
 */
public class DVMListenerContainer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(DVMListenerContainer.class);

    // Epoch start — used when no offset has been committed yet
    private static final Timestamp EPOCH = new Timestamp(0L);

    private final String id;
    private final String table;
    private final int batchSize;
    private final long pollIntervalMs;
    private final JdbcTemplate jdbc;
    private final OffsetStore offsetStore;
    private final String offsetKey;
    private final Object bean;
    private final Method method;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private ScheduledExecutorService executor;
    private volatile Timestamp currentOffset;

    public DVMListenerContainer(String id, String table, int batchSize, long pollIntervalMs,
                                JdbcTemplate jdbc, OffsetStore offsetStore, String offsetKey,
                                Object bean, Method method) {
        this.id = id;
        this.table = table;
        this.batchSize = batchSize;
        this.pollIntervalMs = pollIntervalMs;
        this.jdbc = jdbc;
        this.offsetStore = offsetStore;
        this.offsetKey = offsetKey;
        this.bean = bean;
        this.method = method;
        this.method.setAccessible(true);
    }

    // -------------------------------------------------------------------------
    // SmartLifecycle
    // -------------------------------------------------------------------------

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        Timestamp saved = offsetStore.load(offsetKey);
        currentOffset = (saved != null) ? saved : EPOCH;
        log.info("DVMListener [{}]: starting — table={}, offset={}", id, table, currentOffset);

        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "dvm-listener-" + id);
            t.setDaemon(true);
            return t;
        });
        executor.execute(this::pollLoop);
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        log.info("DVMListener [{}]: stopping", id);
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    // -------------------------------------------------------------------------
    // Poll loop
    // -------------------------------------------------------------------------

    private void pollLoop() {
        while (running.get()) {
            try {
                List<DVMRecord> records = fetchNextBatch();
                if (records.isEmpty()) {
                    sleep(pollIntervalMs);
                } else {
                    for (DVMRecord record : records) {
                        if (!running.get()) break;
                        invokeListener(record);
                        currentOffset = record.getLsTimestamp();
                        offsetStore.save(offsetKey, currentOffset);
                    }
                    // If we got a full batch there may be more — poll again immediately
                    if (records.size() < batchSize) {
                        sleep(pollIntervalMs);
                    }
                }
            } catch (Exception e) {
                log.error("DVMListener [{}]: error during poll, will retry in {}ms", id, pollIntervalMs, e);
                sleep(pollIntervalMs);
            }
        }
    }

    private List<DVMRecord> fetchNextBatch() {
        String sql = buildQuery();
        return jdbc.query(sql, ps -> ps.setTimestamp(1, currentOffset), (rs, rowNum) -> {
            Timestamp ts = rs.getTimestamp("LS_TIMESTAMP");
            int colCount = rs.getMetaData().getColumnCount();
            Map<String, Object> cols = new java.util.LinkedHashMap<>(colCount);
            for (int i = 1; i <= colCount; i++) {
                cols.put(rs.getMetaData().getColumnName(i).toUpperCase(), rs.getObject(i));
            }
            return new DVMRecord(ts, cols);
        });
    }

    private String buildQuery() {
        // FETCH FIRST … ROWS ONLY is ANSI SQL:2008 — supported by DB2, Oracle 12c+,
        // PostgreSQL, H2, MSSQL 2012+. Adjust dialect here if needed.
        return "SELECT * FROM " + table
                + " WHERE LS_TIMESTAMP > ?"
                + " ORDER BY LS_TIMESTAMP ASC"
                + " FETCH FIRST " + batchSize + " ROWS ONLY";
    }

    private void invokeListener(DVMRecord record) throws Exception {
        Class<?>[] paramTypes = method.getParameterTypes();
        if (paramTypes.length == 1 && paramTypes[0].isAssignableFrom(DVMRecord.class)) {
            method.invoke(bean, record);
        } else if (paramTypes.length == 1 && paramTypes[0].isAssignableFrom(Map.class)) {
            method.invoke(bean, record.getColumns());
        } else if (paramTypes.length == 0) {
            method.invoke(bean);
        } else {
            throw new IllegalStateException(
                    "DVMListener [" + id + "]: method " + method.getName()
                    + " must accept DVMRecord, Map<String,Object>, or no arguments");
        }
    }

    private void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // -------------------------------------------------------------------------
    // Accessors (for tests / actuator)
    // -------------------------------------------------------------------------

    public String getId() { return id; }
    public Timestamp getCurrentOffset() { return currentOffset; }
}
