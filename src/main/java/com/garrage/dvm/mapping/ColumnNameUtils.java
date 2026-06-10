package com.garrage.dvm.mapping;

/**
 * Shared helpers for translating between Java field names and DB column names.
 */
final class ColumnNameUtils {

    private ColumnNameUtils() {}

    /**
     * Converts a camelCase Java field name to UPPER_SNAKE_CASE.
     * e.g. {@code recordTimestamp} → {@code RECORD_TIMESTAMP}
     */
    static String toUpperSnakeCase(String camelCase) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < camelCase.length(); i++) {
            char c = camelCase.charAt(i);
            if (Character.isUpperCase(c) && i > 0) {
                sb.append('_');
            }
            sb.append(Character.toUpperCase(c));
        }
        return sb.toString();
    }

    /**
     * Normalises a column name for comparison: strips underscores, uppercases.
     * Allows matching {@code RECORD_TIMESTAMP}, {@code RECORDTIMESTAMP}, and
     * {@code recordTimestamp} all to the same field.
     */
    static String normalise(String name) {
        return name.replace("_", "").toUpperCase();
    }
}
