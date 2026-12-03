package com.limelight.foghub;

import org.json.JSONObject;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

final class FogHubBalance {
    private static final String RUBLES = "(?:RUB\\s*)?\\d[\\d\\p{Zs}.,]*\\s*(?:₽|руб(?:\\.|лей|ля|ль)?|rub(?:les?)?)?";
    private static final Pattern PRICE_CAPTION = Pattern.compile(
            "(?iu)(?:(?:пополнить баланс на|пополнение(?: баланса)?|top[ -]?up(?: balance)?)\\s+)?"
                    + RUBLES + "(?:\\s*[,·+]?\\s*(?:бонус|bonus)\\s*:?\\s*" + RUBLES + ")?");

    static long creditedRubles(JSONObject plan) {
        return plan.optLong("price") + plan.optLong("bonus");
    }

    static String planDetails(JSONObject plan) {
        int price = plan.optInt("price");
        for (String field : new String[]{"description", "title", "name"}) {
            String label = FogHubDisplay.text(plan, field);
            if (label.isEmpty() || PRICE_CAPTION.matcher(label).matches() ||
                    label.equalsIgnoreCase("Игрок-" + price) || label.equalsIgnoreCase("Тариф " + price) ||
                    label.equalsIgnoreCase("Plan " + price)) continue;
            return label;
        }
        return "";
    }

    static Map<String, String> operationsQuery(int page, int type, LocalDate date) {
        Map<String, String> query = new HashMap<>();
        query.put("page", String.valueOf(page));
        if (type != 0) query.put("type", String.valueOf(type));
        if (date != null) query.put("date_in", date.toString());
        return query;
    }

    static JSONObject paymentBody(int planId, String email) {
        Map<String, Object> values = new HashMap<>();
        values.put("plan_id", planId);
        if (!email.trim().isEmpty()) values.put("email", email.trim());
        return new JSONObject(values);
    }

    static String checkoutLink(JSONObject payment) {
        String key = switch (payment.optString("provider")) {
            case "yookassa" -> "confirmation_url";
            case "robokassa" -> "payment_url";
            default -> null;
        };
        if (key == null || !(payment.opt(key) instanceof String link)) return null;
        try {
            URI uri = new URI(link);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getRawUserInfo() == null ? uri.toASCIIString() : null;
        } catch (URISyntaxException invalid) {
            return null;
        }
    }
}
