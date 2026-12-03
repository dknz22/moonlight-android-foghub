package com.limelight.foghub;

import org.json.JSONObject;
import org.junit.Test;

import java.time.LocalDate;
import java.util.Map;

import static org.junit.Assert.*;

public class FogHubBalanceTest {
    @Test public void creditedTopUpIncludesTheBonusWithoutOverflowingRubles() throws Exception {
        JSONObject plan = new JSONObject().put("price", 375).put("bonus", 10);
        assertEquals(385L, FogHubBalance.creditedRubles(plan));
        plan.put("price", Integer.MAX_VALUE).put("bonus", Integer.MAX_VALUE);
        assertEquals(4_294_967_294L, FogHubBalance.creditedRubles(plan));
    }

    @Test public void planDetailsKeepConditionsAndOmitRepeatedPrices() throws Exception {
        JSONObject plan = new JSONObject().put("id", 1).put("price", 500).put("bonus", 50)
                .put("name", "Пополнение 500").put("title", "Пополнить баланс на 500 рублей, бонус: 50 рублей");
        assertEquals("", FogHubBalance.planDetails(plan));
        plan.put("name", "В выходные").put("title", "500 ₽");
        assertEquals("В выходные", FogHubBalance.planDetails(plan));
        plan.put("title", "Пополнить баланс на 500 рублей по акции до 15 января");
        assertEquals("Пополнить баланс на 500 рублей по акции до 15 января", FogHubBalance.planDetails(plan));
        plan.put("description", "Bonus expires in 30 days.");
        assertEquals("Bonus expires in 30 days.", FogHubBalance.planDetails(plan));
    }

    @Test public void onlyGenericPlanNamesThatRepeatTheActualPriceAreHidden() throws Exception {
        JSONObject plan = new JSONObject().put("price", 25).put("bonus", 0);
        for (String repeated : new String[]{"Игрок-25", "Тариф 25", "Plan 25"}) {
            assertEquals(repeated, "", FogHubBalance.planDetails(plan.put("name", repeated)));
        }
        for (String name : new String[]{"Игрок-50", "Тариф 25 выходного дня", "Plan 25 Plus"}) {
            assertEquals(name, FogHubBalance.planDetails(plan.put("name", name)));
        }
    }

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
