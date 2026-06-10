package com.garrage.dvm.annotation;

public enum OffsetStoreType {
    /** No persistence. Starts from epoch (1970-01-01) after every restart. */
    NONE,
    /** Persists offset to a local file. */
    FILE,
    /** Persists offset to Redis (requires spring-data-redis on classpath). */
    REDIS
}
