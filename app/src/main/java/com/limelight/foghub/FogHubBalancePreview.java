package com.limelight.foghub;

import android.os.SystemClock;

import java.util.function.LongSupplier;

/** Main-thread presentation state only. Never used to authorize a purchase or rental. */
final class FogHubBalancePreview {
    static final FogHubBalancePreview shared = new FogHubBalancePreview(SystemClock::elapsedRealtime);
    private static final long LIFETIME_MS = 15_000;
    private final LongSupplier clock;
    private String owner;
    private long amount, recordedAt;

    FogHubBalancePreview(LongSupplier clock) {
        this.clock = clock;
    }

    void show(String revision, long kopeks) {
        owner = revision;
        amount = kopeks;
        recordedAt = clock.getAsLong();
    }

    Long recent(String revision) {
        if (owner == null || !owner.equals(revision) || clock.getAsLong() - recordedAt >= LIFETIME_MS) {
            clear();
            return null;
        }
        return amount;
    }

    void clear() {
        owner = null;
        amount = 0;
    }
}
