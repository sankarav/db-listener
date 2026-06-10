package com.garrage.dvm.annotation;

import java.lang.annotation.*;

/**
 * Marks a method as a DVM listener — it will be invoked for each record polled
 * from the specified DVM table, in LS_TIMESTAMP ascending order.
 *
 * <p>Usage:
 * <pre>{@code
 * @DVMListener(id = "orders", table = "DVM_ORDERS", pollIntervalMs = 3000,
 *              offsetStore = OffsetStoreType.FILE, offsetKey = "orders-listener")
 * public void onOrder(Map<String, Object> record) { ... }
 * }</pre>
 *
 * <p>The listener runs in a single dedicated thread — ordering is guaranteed.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface DVMListener {

    /** Unique identifier for this listener. Used in logs and as default offsetKey. */
    String id();

    /** DVM table or view to poll. Must have an LS_TIMESTAMP column. */
    String table();

    /** Milliseconds between polls when no records were found (idle back-off). */
    long pollIntervalMs() default 5_000;

    /** Maximum rows fetched per poll cycle. */
    int batchSize() default 100;

    /**
     * Where to persist the last processed LS_TIMESTAMP (commit offset).
     * Defaults to NONE (no persistence — starts from epoch on restart).
     */
    OffsetStoreType offsetStore() default OffsetStoreType.NONE;

    /**
     * Key under which the offset is stored (filename stem or Redis key).
     * Defaults to the listener {@link #id()} when left blank.
     */
    String offsetKey() default "";

    /**
     * Directory for FILE offset store. Ignored for other store types.
     * Defaults to the system temp directory.
     */
    String offsetFileDir() default "";
}
