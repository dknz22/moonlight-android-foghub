package com.limelight.foghub;

import org.junit.Test;
import static org.junit.Assert.*;

public class FogHubBalancePreviewTest {
    private long now;
    private final FogHubBalancePreview preview = new FogHubBalancePreview(() -> now);

    @Test public void readingDoesNotExtendFreshness() {
        preview.show("a", 2090);
        now = 14999;
        assertEquals(Long.valueOf(2090), preview.recent("a"));
        now++;
        assertNull(preview.recent("a"));
    }

    @Test public void changingSignInDiscardsTheOldAmount() {
        preview.show("a", 123);
        assertNull(preview.recent("b"));
        assertNull(preview.recent("a"));
        preview.show("b", 444);
        assertNull(preview.recent(null));
        assertNull(preview.recent("b"));
    }

    @Test public void zeroIsValidAndInvalidationIsImmediate() {
        preview.show("a", 123);
        preview.show("a", 0);
        assertEquals(Long.valueOf(0), preview.recent("a"));
        preview.clear();
        assertNull(preview.recent("a"));
    }
}
