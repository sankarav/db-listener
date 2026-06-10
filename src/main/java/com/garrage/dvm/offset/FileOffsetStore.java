package com.garrage.dvm.offset;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;

/**
 * Persists the committed offset to a plain text file.
 *
 * <p>File location: {@code <dir>/<key>.offset}
 * Content: the timestamp as epoch milliseconds (long string).
 */
public class FileOffsetStore implements OffsetStore {

    private static final Logger log = LoggerFactory.getLogger(FileOffsetStore.class);

    private final Path directory;

    public FileOffsetStore(Path directory) {
        this.directory = directory;
    }

    @Override
    public Timestamp load(String key) {
        Path file = offsetFile(key);
        if (!Files.exists(file)) {
            return null;
        }
        try {
            String content = Files.readString(file).trim();
            return new Timestamp(Long.parseLong(content));
        } catch (IOException | NumberFormatException e) {
            log.warn("DVMListener [{}]: could not read offset file {}, starting from epoch", key, file, e);
            return null;
        }
    }

    @Override
    public void save(String key, Timestamp timestamp) {
        Path file = offsetFile(key);
        try {
            Files.createDirectories(directory);
            Files.writeString(file, String.valueOf(timestamp.getTime()));
        } catch (IOException e) {
            log.error("DVMListener [{}]: failed to persist offset to {}", key, file, e);
        }
    }

    private Path offsetFile(String key) {
        String safeName = key.replaceAll("[^a-zA-Z0-9._-]", "_");
        return directory.resolve(safeName + ".offset");
    }
}
