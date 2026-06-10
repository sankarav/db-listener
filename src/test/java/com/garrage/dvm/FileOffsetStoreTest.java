package com.garrage.dvm;

import com.garrage.dvm.offset.FileOffsetStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Timestamp;

import static org.assertj.core.api.Assertions.assertThat;

class FileOffsetStoreTest {

    @TempDir
    Path dir;

    @Test
    void returnsNullWhenNoFileExists() {
        FileOffsetStore store = new FileOffsetStore(dir);
        assertThat(store.load("myKey")).isNull();
    }

    @Test
    void roundTrip() {
        FileOffsetStore store = new FileOffsetStore(dir);
        Timestamp ts = new Timestamp(1_700_000_000_000L);
        store.save("myKey", ts);
        assertThat(store.load("myKey")).isEqualTo(ts);
    }

    @Test
    void sanitisesKeyForFilesystem() {
        FileOffsetStore store = new FileOffsetStore(dir);
        Timestamp ts = new Timestamp(42_000L);
        store.save("key/with:bad?chars", ts);
        assertThat(store.load("key/with:bad?chars")).isEqualTo(ts);
    }
}
