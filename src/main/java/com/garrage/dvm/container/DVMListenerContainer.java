package com.garrage.dvm.container;

import com.garrage.dvm.model.DVMRecord;
import com.garrage.dvm.offset.OffsetStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Single-threaded polling container for one {@code @DVMListener} endpoint.
 *
 * <h3>Invocation modes</h3>
 * <ul>
 *   <li><b>Typed / auto-commit</b>: {@code void onX(List<T> records)} —
 *       batch delivered, offset committed automatically after the method returns.</li>
 *   <li><b>Typed / manual-commit</b>: {@code void onX(List<T> records, DVMAcknowledger ack)} —
 *       batch delivered; offset committed only when the listener calls {@code ack.acknowledge()}.
 *       If never called the batch is redelivered on the next poll.</li>
 *   <li><b>Classic</b>: {@code void onX(DVMRecord)}, {@code void onX(Map<String,Object>)},
 *       or {@code void onX()} — one record at a time, auto-commit after each.</li>
 * </ul>
 *
 * <p>Ordering guarantee relies on single-threaded execution — the executor pool
 * size must never exceed 1.
 */
public class DVMListenerContainer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(DVMListenerContainer.class);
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

    // Typed-mode components (null in classic mode)
    private final RowMapper<?> rowMapper;
    private final Function<Object, Timestamp> offsetExtractor;
    private final String offsetColumn;
    private final boolean manualCommit;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private ScheduledExecutorService executor;
    private volatile Timestamp currentOffset;

    // -------------------------------------------------------------------------
    // Constructors
    // -------------------------------------------------------------------------

    /** Classic mode — DVMRecord / Map / no-arg; offset column = LS_TIMESTAMP; auto-commit. */
    public DVMListenerContainer(String id, String table, int batchSize, long pollIntervalMs,
                                JdbcTemplate jdbc, OffsetStore offsetStore, String offsetKey,
                                Object bean, Method method) {
        this(id, table, batchSize, pollIntervalMs, jdbc, offsetStore, offsetKey,
             bean, method, null, null, "LS_TIMESTAMP", false);
    }

    /** Typed mode. */
    @SuppressWarnings("unchecked")
    public <T> DVMListenerContainer(String id, String table, int batchSize, long pollIntervalMs,
                                    JdbcTemplate jdbc, OffsetStore offsetStore, String offsetKey,
                                    Object bean, Method method,
                                    RowMapper<T> rowMapper,
                                    Function<T, Timestamp> offsetExtractor,
                                    String offsetColumn,
                                    boolean manualCommit) {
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
        this.rowMapper = rowMapper;
        this.offsetExtractor = (Function<Object, Timestamp>) offsetExtractor;
        this.offsetColumn = offsetColumn;
        this.manualCommit = manualCommit;
    }

    // -------------------------------------------------------------------------
    // SmartLifecycle
    // -------------------------------------------------------------------------

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) return;
        Timestamp saved = offsetStore.load(offsetKey);
        currentOffset = (saved != null) ? saved : EPOCH;
        log.info("DVMListener [{}]: starting — table={}, offsetColumn={}, commitMode={}, offset={}",
                 id, table, offsetColumn, manualCommit ? "MANUAL" : "AUTO", currentOffset);

        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            // Non-daemon so the JVM stays alive while the listener is running,
            // exactly as Kafka consumer threads do. stop() shuts this down on Ctrl+C.
            return new Thread(r, "dvm-listener-" + id);
        });
        executor.execute(this::pollLoop);
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) return;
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
                if (rowMapper != null) {
                    pollTyped();
                } else {
                    pollClassic();
                }
            } catch (Exception e) {
                log.error("DVMListener [{}]: error during poll, will retry in {}ms", id, pollIntervalMs, e);
                sleep(pollIntervalMs);
            }
        }
    }

    // -- Typed mode -----------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void pollTyped() throws Exception {
        List<Object> batch = (List<Object>) jdbc.query(
                buildQuery(), ps -> ps.setTimestamp(1, currentOffset), rowMapper);

        if (batch.isEmpty()) {
            sleep(pollIntervalMs);
            return;
        }

        Timestamp batchEndOffset = offsetExtractor.apply(batch.get(batch.size() - 1));

        if (manualCommit) {
            // Build an idempotent acknowledger that commits batchEndOffset exactly once.
            AtomicBoolean acknowledged = new AtomicBoolean(false);
            DVMAcknowledger ack = () -> {
                if (acknowledged.compareAndSet(false, true) && batchEndOffset != null) {
                    currentOffset = batchEndOffset;
                    offsetStore.save(offsetKey, currentOffset);
                    log.debug("DVMListener [{}]: manual ack — offset committed to {}", id, currentOffset);
                }
            };
            method.invoke(bean, batch, ack);
        } else {
            method.invoke(bean, batch);
            if (batchEndOffset != null) {
                currentOffset = batchEndOffset;
                offsetStore.save(offsetKey, currentOffset);
            }
        }

        if (batch.size() < batchSize) {
            sleep(pollIntervalMs);
        }
    }

    // -- Classic mode (one record at a time, auto-commit) ---------------------

    private void pollClassic() throws Exception {
        List<DVMRecord> records = jdbc.query(buildQuery(),
                ps -> ps.setTimestamp(1, currentOffset),
                (rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp(offsetColumn);
                    int colCount = rs.getMetaData().getColumnCount();
                    Map<String, Object> cols = new java.util.LinkedHashMap<>(colCount);
                    for (int i = 1; i <= colCount; i++) {
                        cols.put(rs.getMetaData().getColumnName(i).toUpperCase(), rs.getObject(i));
                    }
                    return new DVMRecord(ts, cols);
                });

        if (records.isEmpty()) {
            sleep(pollIntervalMs);
            return;
        }
        for (DVMRecord record : records) {
            if (!running.get()) break;
            invokeClassic(record);
            currentOffset = record.getLsTimestamp();
            offsetStore.save(offsetKey, currentOffset);
        }
        if (records.size() < batchSize) {
            sleep(pollIntervalMs);
        }
    }

    private void invokeClassic(DVMRecord record) throws Exception {
        Class<?>[] paramTypes = method.getParameterTypes();
        if (paramTypes.length == 1 && paramTypes[0].isAssignableFrom(DVMRecord.class)) {
            method.invoke(bean, record);
        } else if (paramTypes.length == 1 && paramTypes[0].isAssignableFrom(Map.class)) {
            method.invoke(bean, record.getColumns());
        } else if (paramTypes.length == 0) {
            method.invoke(bean);
        } else {
            throw new IllegalStateException(
                    "DVMListener [" + id + "]: unsupported method signature on " + method.getName());
        }
    }

    // -------------------------------------------------------------------------

    private String buildQuery() {
        return "SELECT * FROM " + table
                + " WHERE " + offsetColumn + " > ?"
                + " ORDER BY " + offsetColumn + " ASC"
                + " FETCH FIRST " + batchSize + " ROWS ONLY";
    }

    private void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public String getId() { return id; }
    public Timestamp getCurrentOffset() { return currentOffset; }
}
