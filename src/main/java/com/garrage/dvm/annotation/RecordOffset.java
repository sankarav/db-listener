package com.garrage.dvm.annotation;

import java.lang.annotation.*;
import java.sql.Timestamp;

/**
 * Marks the {@link Timestamp} field in a domain class that holds the DVM record
 * timestamp. The container uses this field for ORDER BY, WHERE clause filtering,
 * and offset persistence.
 *
 * <pre>{@code
 * public class Order {
 *     @RecordOffset
 *     private Timestamp recordTimestamp;   // column name derived as RECORD_TIMESTAMP
 *
 *     // -- or with an explicit column name --
 *     @RecordOffset(column = "LS_TIMESTAMP")
 *     private Timestamp ts;
 * }
 * }</pre>
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RecordOffset {

    /**
     * Explicit DB column name. When blank the field name is converted to
     * UPPER_SNAKE_CASE automatically (e.g. {@code recordTimestamp} → {@code RECORD_TIMESTAMP}).
     */
    String column() default "";
}
