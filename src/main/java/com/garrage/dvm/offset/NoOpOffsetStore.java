package com.garrage.dvm.offset;

import java.sql.Timestamp;

/** Used when {@code offsetStore = OffsetStoreType.NONE}. Always starts from epoch. */
public class NoOpOffsetStore implements OffsetStore {

    @Override
    public Timestamp load(String key) {
        return null;
    }

    @Override
    public void save(String key, Timestamp timestamp) {
        // intentionally empty
    }
}
