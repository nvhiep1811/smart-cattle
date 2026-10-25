package com.smartcattle.core_service.domain.operations.work;

import java.util.Objects;

/** An omitted value is different from explicitly clearing a nullable field. */
record FieldChange<T>(boolean present, T value) {
    static <T> FieldChange<T> absent() { return new FieldChange<>(false, null); }
    static <T> FieldChange<T> set(T value) { return new FieldChange<>(true, value); }
    T orElse(T current) { return present ? value : current; }
    boolean differsFrom(T current) { return present && !Objects.equals(value, current); }
}
