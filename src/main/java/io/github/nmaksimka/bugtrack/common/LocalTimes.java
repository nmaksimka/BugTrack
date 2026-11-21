package io.github.nmaksimka.bugtrack.common;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

public final class LocalTimes {

    private LocalTimes() {
    }

    public static LocalDateTime of(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
    }
}
