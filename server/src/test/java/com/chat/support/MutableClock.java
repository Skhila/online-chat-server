package com.chat.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/** Test clock whose instants are truncated to microseconds (Postgres timestamptz precision). */
public class MutableClock extends Clock {

    private volatile Instant now = start();

    private static Instant start() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public void advance(Duration d) {
        now = now.plus(d).truncatedTo(ChronoUnit.MICROS);
    }

    public void reset() {
        now = start();
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        return now;
    }
}
