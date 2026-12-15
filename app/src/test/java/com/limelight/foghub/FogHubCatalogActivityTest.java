package com.limelight.foghub;

import org.junit.Test;

import static com.limelight.foghub.FogHubCatalogActivity.Screen;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FogHubCatalogActivityTest {
    @Test public void accountChangeWaitsForSignInResultAndReloadsRentalScreens() {
        assertFalse(Screen.SIGN_IN.needsNewQuoteOnAccountChange());
        assertFalse(Screen.HOME.needsNewQuoteOnAccountChange());
        assertFalse(Screen.BROWSE.needsNewQuoteOnAccountChange());
        assertFalse(Screen.PROFILE.needsNewQuoteOnAccountChange());
        assertTrue(Screen.QUOTE.needsNewQuoteOnAccountChange());
        assertTrue(Screen.ACTIVE.needsNewQuoteOnAccountChange());
        assertTrue(Screen.UNCERTAIN.needsNewQuoteOnAccountChange());
    }
}
