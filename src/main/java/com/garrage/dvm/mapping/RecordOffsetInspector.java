package com.garrage.dvm.mapping;

import com.garrage.dvm.annotation.RecordOffset;
import org.springframework.util.StringUtils;

import java.lang.reflect.Field;
import java.sql.Timestamp;
import java.util.function.Function;

/**
 * Inspects a domain class for the {@link RecordOffset @RecordOffset} annotation and
 * exposes:
 * <ul>
 *   <li>The DB column name to use in ORDER BY / WHERE clauses.</li>
 *   <li>A {@link Function} that extracts the {@link Timestamp} from an instance.</li>
 * </ul>
 */
public class RecordOffsetInspector<T> {

    private final String offsetColumn;
    private final Field offsetField;

    public RecordOffsetInspector(Class<T> type) {
        Field found = null;
        for (Field f : type.getDeclaredFields()) {
            if (f.isAnnotationPresent(RecordOffset.class)) {
                if (!Timestamp.class.isAssignableFrom(f.getType())) {
                    throw new IllegalArgumentException(
                            "@RecordOffset field '" + f.getName() + "' in " + type.getSimpleName()
                            + " must be of type java.sql.Timestamp");
                }
                found = f;
                found.setAccessible(true);
                break;
            }
        }
        if (found == null) {
            throw new IllegalArgumentException(
                    "No @RecordOffset field found in " + type.getSimpleName()
                    + ". Annotate the java.sql.Timestamp field that maps to the ordering column.");
        }

        RecordOffset ann = found.getAnnotation(RecordOffset.class);
        this.offsetColumn = StringUtils.hasText(ann.column())
                ? ann.column().toUpperCase()
                : ColumnNameUtils.toUpperSnakeCase(found.getName());
        this.offsetField = found;
    }

    /** DB column name (upper-case) used in ORDER BY / WHERE. */
    public String getOffsetColumn() {
        return offsetColumn;
    }

    /** Extracts the {@link Timestamp} value from a domain object instance. */
    public Timestamp extractOffset(T instance) {
        try {
            return (Timestamp) offsetField.get(instance);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Cannot read @RecordOffset field", e);
        }
    }
}
