package com.devmind.indexing.internal.parsing;

import com.devmind.support.MutableClock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A clock that moves forward by {@code step} on every reading, so every file of an edge run is over budget. */
final class TickingClock extends Clock {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-15T00:00:00Z"));
    private final Duration step;

    TickingClock(Duration step) {
        this.step = step;
    }

    @Override
    public Instant instant() {
        clock.advance(step);
        return clock.instant();
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }
}
