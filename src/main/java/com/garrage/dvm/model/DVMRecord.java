package com.garrage.dvm.model;

import java.sql.Timestamp;
import java.util.Collections;
import java.util.Map;

/**
 * A single row fetched from the DVM table, wrapped with its LS_TIMESTAMP
 * for convenient offset tracking.
 */
public final class DVMRecord {

    private final Timestamp lsTimestamp;
    private final Map<String, Object> columns;

    public DVMRecord(Timestamp lsTimestamp, Map<String, Object> columns) {
        this.lsTimestamp = lsTimestamp;
        this.columns = Collections.unmodifiableMap(columns);
    }

    /** The ordering timestamp — also used as the commit offset. */
    public Timestamp getLsTimestamp() {
        return lsTimestamp;
    }

    /** All columns of the row, keyed by upper-cased column name. */
    public Map<String, Object> getColumns() {
        return columns;
    }

    /** Convenience accessor — equivalent to {@code getColumns().get(key)}. */
    public Object get(String columnName) {
        return columns.get(columnName.toUpperCase());
    }

    @Override
    public String toString() {
        return "DVMRecord{lsTimestamp=" + lsTimestamp + ", columns=" + columns + "}";
    }
}
