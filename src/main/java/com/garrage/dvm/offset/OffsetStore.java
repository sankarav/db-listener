package com.garrage.dvm.offset;

import java.sql.Timestamp;

/**
 * Persists and retrieves the last successfully processed LS_TIMESTAMP for a
 * DVMListener, analogous to a Kafka committed offset.
 */
public interface OffsetStore {

    /**
     * Returns the last committed timestamp, or {@code null} if no offset has
     * been committed yet (causes the listener to start from epoch).
     */
    Timestamp load(String key);

    /**
     * Persists {@code timestamp} as the new committed offset.
     * Called after every successfully processed record.
     */
    void save(String key, Timestamp timestamp);
}
