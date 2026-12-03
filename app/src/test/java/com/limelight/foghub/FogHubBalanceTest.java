package com.limelight.foghub;

import org.json.JSONObject;
import org.junit.Test;

import java.time.LocalDate;
import java.util.Map;

import static org.junit.Assert.*;

public class FogHubBalanceTest {
    @Test public void receiptUsesPlanIdAndOnlyAnEmailSuppliedByThePlayer() throws Exception {
        JSONObject withoutEmail = FogHubBalance.paymentBody(7, "  ");
        assertEquals(7, withoutEmail.getInt("plan_id"));
        assertFalse(withoutEmail.has("email"));
        assertEquals("player@example.org", FogHubBalance.paymentBody(7, " player@example.org ").getString("email"));
    }

    @Test public void selectedProviderDeterminesWhichCheckoutLinkOpens() throws Exception {
        JSONObject payment = new JSONObject().put("provider", "yookassa")
                .put("confirmation_url", "https://yookassa.ru/checkout/example")
                .put("payment_url", "https://auth.robokassa.ru/Merchant/Index.aspx?ref=x%2By");
        assertEquals("https://yookassa.ru/checkout/example", FogHubBalance.checkoutLink(payment));
        payment.put("provider", "robokassa");
        assertEquals("https://auth.robokassa.ru/Merchant/Index.aspx?ref=x%2By", FogHubBalance.checkoutLink(payment));
        payment.put("payment_url", JSONObject.NULL);
        assertNull(FogHubBalance.checkoutLink(payment));
        payment.put("provider", "unknown");
        assertNull(FogHubBalance.checkoutLink(payment));
    }

    @Test public void checkoutRequiresAnAbsoluteHttpsUrlWithoutUserInfo() throws Exception {
        for (String invalid : new String[]{"", "/checkout", "http://example.org", "intent://checkout",
                "https:///empty", "https://name@example.org/checkout"}) {
            assertNull(invalid, FogHubBalance.checkoutLink(new JSONObject().put("provider", "yookassa")
                    .put("confirmation_url", invalid)));
        }
    }

    @Test public void operationFiltersTravelWithEveryPageAndAreOmittedWhenCleared() {
        assertEquals(Map.of("page", "3", "type", "2", "date_in", "2026-12-03"),
                FogHubBalance.operationsQuery(3, 2, LocalDate.of(2026, 12, 3)));
        assertEquals(Map.of("page", "1"), FogHubBalance.operationsQuery(1, 0, null));
    }
}
