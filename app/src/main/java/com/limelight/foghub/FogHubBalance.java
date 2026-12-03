package com.limelight.foghub;

import org.json.JSONObject;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

final class FogHubBalance {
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
