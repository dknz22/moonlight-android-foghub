package com.limelight.foghub;

import android.app.Activity;

import com.limelight.PcView;

import org.junit.Test;

import static org.junit.Assert.assertNotNull;

public class FogHubActivityTest {
    @Test public void manifestActivitiesHavePublicConstructors() throws Exception {
        check(PcView.class);
        check(FogHubCatalogActivity.class);
        check(FogHubBalanceActivity.class);
        check(FogHubBookingsActivity.class);
        check(FogHubSessionsActivity.class);
        check(FogHubFavoriteActivity.class);
        check(FogHubActivity.class);
    }

    private static void check(Class<? extends Activity> activity) throws Exception {
        assertNotNull(activity.getConstructor());
    }
}
