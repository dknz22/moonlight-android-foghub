package com.limelight.foghub;

import com.limelight.R;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;

public final class FogHubApi {
    private static final String BASE_URL = "https://foghub.ru/gamer/";
    private static final MediaType JSON = MediaType.get("application/json");
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;

    enum NotificationFlag {
        FAVORITE_PC("notify_favorite_pc", R.string.foghub_notify_favorite_pc),
        FAVORITE_GAME("notify_favorite_game", R.string.foghub_notify_favorite_game),
        SAVE("notify_save", R.string.foghub_notify_save),
        CLOUD_SAVE("notify_cloud_save", R.string.foghub_notify_cloud_save),
        SESSION("notify_session", R.string.foghub_notify_session),
        PC_OFFLINE("notify_pc_offline", R.string.foghub_notify_pc_offline);

        final String key;
        final int label;

        NotificationFlag(String key, int label) {
            this.key = key;
            this.label = label;
        }

        private static boolean accepts(JSONObject flags) {
            if (flags == null) {
                return false;
            }
            for (NotificationFlag flag : values()) {
                if (!(flags.opt(flag.key) instanceof Boolean)) {
                    return false;
                }
            }
            return true;
        }
    }

    public enum Endpoint {
        LOGIN("POST", "user/login", false),
        LOGIN_2FA("POST", "user/login-2fa", false),
        REGISTER("POST", "user/register", false),
        RESTORE("POST", "user/restore", false),
        CHANGE_PASSWORD("POST", "user/change-password", false),
        ME("GET", "user/me", true),
        OPERATIONS("GET", "user/operations", true),
        PLANS("GET", "user/plans", true),
        PAY("POST", "user/pay", true),
        UPDATE("PATCH", "user/update", true),
        NOTIFICATIONS("GET", "user/notifications", true),
        UPDATE_NOTIFICATIONS("PATCH", "user/notifications", true),
        GAMES("GET", "game", false),
        FAVORITE_GAMES("GET", "game", true),
        SET_GAME_FAVORITE("POST", "game/favorite", true),
        GAME_SEARCH("GET", "game/search", false),
        GAME("GET", "game/view", false),
        PCS("GET", "pc", false),
        PC("GET", "pc/view", false),
        PC_BOOKING_INFO("GET", "pc/view", true),
        BOOKINGS("GET", "pc/bookings", true),
        CREATE_BOOKING("POST", "pc/book", true),
        UPDATE_BOOKING("PATCH", "pc/book", true),
        DELETE_BOOKING("DELETE", "pc/book", true),
        FAVORITE_PCS("GET", "pc", true),
        PC_FAVORITE_INFO("GET", "pc/view", true),
        SET_PC_FAVORITE("POST", "pc/favorite", true),
        PLAY_INFO("GET", "pc/play", true),
        PLAY("POST", "pc/play", true),
        PLAY_SUCCESS("GET", "pc/play-success", true),
        SESSIONS("GET", "session", true),
        SESSION("GET", "session/view", true),
        CLOSE_SESSION("POST", "session/close", true),
        SESSION_REVIEW("GET", "session/review", true),
        SAVE_SESSION_REVIEW("POST", "session/review", true);

        private final String method;
        private final String path;
        final boolean authenticated;

        Endpoint(String method, String path, boolean authenticated) {
            this.method = method;
            this.path = path;
            this.authenticated = authenticated;
        }

        boolean acceptsBearer() {
            return authenticated || this == GAMES || this == GAME_SEARCH || this == GAME;
        }

        private boolean accepts(JSONObject data) {
            Object result = data.opt("result");
            if (switch (this) {
                case GAMES, FAVORITE_GAMES, PCS, FAVORITE_PCS, GAME_SEARCH, SESSIONS, OPERATIONS, PLANS, BOOKINGS -> true;
                default -> false;
            }) {
                if ((result != null && !"success".equals(result)) || !validItems(data.optJSONArray("items"))) {
                    return false;
                }
                if (this == PLANS) return true;
                if (this == GAME_SEARCH) {
                    JSONObject pagination = data.optJSONObject("pagination");
                    return pagination != null && pagination.opt("more") instanceof Boolean;
                }
                JSONObject meta = data.optJSONObject("_meta");
                return hasInteger(meta, "currentPage", 1, Integer.MAX_VALUE)
                        && hasInteger(meta, "pageCount", 0, Integer.MAX_VALUE);
            }
            if ("2fa_required".equals(result)) {
                return this == LOGIN && Boolean.TRUE.equals(data.opt("requires_2fa"))
                        && validToken(data.opt("two_factor_token"));
            }
            if (!"success".equals(result)) {
                return false;
            }
            switch (this) {
                case LOGIN:
                case LOGIN_2FA:
                case REGISTER:
                    return validToken(data.opt("token")) && data.optJSONObject("user") != null
                            && "Bearer".equalsIgnoreCase(data.optString("token_type", "Bearer"));
                case ME:
                case UPDATE:
                    return data.optJSONObject("user") != null;
                case NOTIFICATIONS:
                case UPDATE_NOTIFICATIONS:
                    return NotificationFlag.accepts(data.optJSONObject("notifications"));
                case RESTORE:
                case CHANGE_PASSWORD:
                case DELETE_BOOKING:
                    return true;
                case PAY:
                    return hasInteger(data, "payment_id", 1, Long.MAX_VALUE)
                            && hasInteger(data, "amount", 0, Integer.MAX_VALUE)
                            && !text(data.opt("provider")).isEmpty();
                case CREATE_BOOKING:
                case UPDATE_BOOKING:
                    return validBooking(data.optJSONObject("booking"));
                case PC_BOOKING_INFO:
                    JSONObject pc = data.optJSONObject("pc");
                    return hasId(pc, "id") && data.opt("can_book") instanceof Boolean
                            && validBookingRules(pc.optJSONObject("booking"));
                case GAME:
                    return hasId(data.optJSONObject("game"), "id");
                case PC_FAVORITE_INFO:
                    return hasId(data.optJSONObject("pc"), "id") && data.opt("is_favorite") instanceof Boolean
                            && (data.isNull("favorite_comment") || data.opt("favorite_comment") instanceof String);
                case PC:
                    return hasId(data.optJSONObject("pc"), "id");
                case SET_GAME_FAVORITE:
                    return data.opt("is_favorite") instanceof Boolean;
                case SET_PC_FAVORITE:
                    return data.opt("is_favorite") instanceof Boolean
                            && (data.isNull("comment") || data.opt("comment") instanceof String);
                case SESSION:
                case CLOSE_SESSION:
                    return validSession(data.optJSONObject("session"));
                case SESSION_REVIEW:
                case SAVE_SESSION_REVIEW:
                    JSONObject review = data.optJSONObject("review");
                    return review != null
                            && (review.isNull("session_id") || hasInteger(review, "session_id", 1, Long.MAX_VALUE))
                            && (review.isNull("pc_id") || hasId(review, "pc_id"))
                            && ((this == SESSION_REVIEW && review.isNull("rating"))
                                || hasInteger(review, "rating", this == SESSION_REVIEW ? 0 : 1, 5));
                case PLAY_INFO:
                    return hasId(data.optJSONObject("pc"), "id") && hasId(data, "game_id")
                            && data.opt("resume") instanceof Boolean && data.opt("requires_pin") instanceof Boolean
                            && (data.optBoolean("resume") || data.optBoolean("requires_pin"))
                            && hasInteger(data, "price", 0, Long.MAX_VALUE)
                            && hasInteger(data, "balance", Long.MIN_VALUE, Long.MAX_VALUE)
                            && hasInteger(data, "bonus_minutes", 0, Integer.MAX_VALUE)
                            && optionalBoolean(data, "use_bonus") && optionalBoolean(data, "allow_insecure")
                            && optionalBoolean(data, "insecure") && !text(data.opt("url_moonlight")).isEmpty();
                case PLAY:
                case PLAY_SUCCESS:
                    JSONObject session = data.optJSONObject("session");
                    JSONObject sessionPc = data.optJSONObject("pc");
                    return hasId(sessionPc, "id") && hasInteger(session, "id", 1, Long.MAX_VALUE)
                            && hasId(session, "pc_id") && session.optInt("pc_id") == sessionPc.optInt("id")
                            && (this != PLAY_SUCCESS || !session.has("status")
                                || hasInteger(session, "status", FogHubHistory.ACTIVE, FogHubHistory.ACTIVE))
                            && (session.isNull("game_id") || hasId(session, "game_id"))
                            && optionalBoolean(data, "with_resume");
                default:
                    throw new AssertionError(this);
            }
        }

        private static boolean validSession(JSONObject session) {
            return hasInteger(session, "id", 1, Long.MAX_VALUE) && hasId(session, "pc_id")
                    && hasInteger(session, "status", 0, Integer.MAX_VALUE)
                    && (session.isNull("game_id") || hasId(session, "game_id"));
        }

        private static boolean validBooking(JSONObject item) {
            return hasInteger(item, "id", 1, Long.MAX_VALUE) && hasId(item, "pc_id")
                    && hasInteger(item, "status", 0, Integer.MAX_VALUE)
                    && item.opt("is_own") instanceof Boolean && !text(item.opt("date_start")).isEmpty()
                    && hasInteger(item, "length", 1, Integer.MAX_VALUE);
        }

        private static boolean validBookingRules(JSONObject rules) {
            if (rules == null || !(rules.opt("enabled") instanceof Boolean enabled)) return false;
            if (!enabled) return true;
            return rules.opt("can_book") instanceof Boolean
                    && hasInteger(rules, "max_length", 0, Integer.MAX_VALUE)
                    && hasInteger(rules, "days", 0, Integer.MAX_VALUE)
                    && hasInteger(rules, "penalty", 0, Integer.MAX_VALUE)
                    && hasInteger(rules, "delay", 0, Integer.MAX_VALUE);
        }

        private boolean validItems(JSONArray items) {
            if (items == null) {
                return false;
            }
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                boolean valid = switch (this) {
                    case SESSIONS -> validSession(item);
                    case BOOKINGS -> validBooking(item);
                    case OPERATIONS -> hasInteger(item, "id", 1, Long.MAX_VALUE)
                            && hasInteger(item, "value", Long.MIN_VALUE, Long.MAX_VALUE)
                            && hasInteger(item, "type", 1, 2) && !text(item.opt("date_in")).isEmpty();
                    case PLANS -> hasId(item, "id") && hasInteger(item, "price", 0, Integer.MAX_VALUE)
                            && hasInteger(item, "bonus", 0, Integer.MAX_VALUE);
                    default -> hasId(item, "id");
                };
                if (!valid) return false;
            }
            return true;
        }

        private static boolean hasId(JSONObject object, String key) {
            return hasInteger(object, key, 1, Integer.MAX_VALUE);
        }

        private static boolean optionalBoolean(JSONObject object, String key) {
            return !object.has(key) || object.opt(key) instanceof Boolean;
        }

        private static boolean hasInteger(JSONObject object, String key, long min, long max) {
            Object value = object == null ? null : object.opt(key);
            if (!(value instanceof Integer) && !(value instanceof Long)) {
                return false;
            }
            long number = ((Number) value).longValue();
            return number >= min && number <= max;
        }
    }

    public static final class ApiException extends IOException {
        public final int status;
        private final Map<String, String> fieldErrors;

        private ApiException(int status, String message, Map<String, String> fieldErrors) {
            super(message);
            this.status = status;
            this.fieldErrors = fieldErrors;
        }

        public String fieldError(String field) {
            return fieldErrors.get(field);
        }
    }

    private static final class Holder {
        private static final FogHubApi INSTANCE = new FogHubApi(new OkHttpClient.Builder());
    }

    private final OkHttpClient client;

    public static FogHubApi get() {
        return Holder.INSTANCE;
    }

    FogHubApi(OkHttpClient.Builder builder) {
        client = builder.followRedirects(false)
                .retryOnConnectionFailure(false)
                .callTimeout(30, TimeUnit.SECONDS)
                .build();
    }

    public Call call(Endpoint endpoint, String bearer, JSONObject body) {
        return call(endpoint, bearer, body, null);
    }

    public Call call(Endpoint endpoint, String bearer, JSONObject body, Map<String, String> query) {
        if (bearer == null ? endpoint.authenticated : !endpoint.acceptsBearer() || !validToken(bearer)) {
            throw new IllegalArgumentException("Unexpected or missing FogHub authorization");
        }
        boolean read = "GET".equals(endpoint.method);
        if ((read || endpoint == Endpoint.DELETE_BOOKING) != (body == null)) {
            throw new IllegalArgumentException("Unexpected or missing FogHub request body");
        }
        HttpUrl.Builder url = HttpUrl.get(BASE_URL + endpoint.path).newBuilder();
        if (query != null) {
            for (Map.Entry<String, String> param : query.entrySet()) {
                url.addQueryParameter(param.getKey(), param.getValue());
            }
        }
        if (endpoint == Endpoint.FAVORITE_PCS) url.setQueryParameter("mode", "4");
        if (endpoint == Endpoint.FAVORITE_GAMES) url.setQueryParameter("mode", "12");
        Request.Builder request = new Request.Builder()
                .url(url.build())
                .tag(Endpoint.class, endpoint)
                .header("Accept", JSON.toString())
                .method(endpoint.method, read ? null : new OneShotBody(body));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return client.newCall(request.build());
    }

    private static boolean validToken(Object value) {
        if (!(value instanceof String) || ((String) value).isEmpty()) {
            return false;
        }
        String token = (String) value;
        for (int i = 0; i < token.length(); i++) {
            if (token.charAt(i) < '!' || token.charAt(i) > '~') {
                return false;
            }
        }
        return true;
    }

    private static final class OneShotBody extends RequestBody {
        private final byte[] bytes;

        OneShotBody(JSONObject body) {
            bytes = body == null ? new byte[0] : body.toString().getBytes(StandardCharsets.UTF_8);
        }

        @Override public MediaType contentType() {
            return bytes.length == 0 ? null : JSON;
        }

        @Override public long contentLength() {
            return bytes.length;
        }

        @Override public void writeTo(BufferedSink sink) throws IOException {
            sink.write(bytes);
        }

        @Override public boolean isOneShot() {
            // Even the empty booking DELETE must not be replayed after a 503 with Retry-After: 0.
            return true;
        }
    }

    /** Reads and closes the response from a FogHub call. */
    public static JSONObject parse(Response response) throws IOException {
        try (Response ignored = response) {
            int status = response.code();
            Object data = null;
            try {
                data = readJson(response.body());
            } catch (IOException e) {
                // An HTTP error, especially a 401, is authoritative even if its body was truncated.
                if (response.isSuccessful()) {
                    throw e;
                }
            }
            if (!response.isSuccessful()) {
                Map<String, String> fields = data instanceof JSONArray ? new HashMap<>() : Collections.emptyMap();
                String message = errorMessage(data, fields);
                throw new ApiException(status, message.isEmpty() ? "FogHub (HTTP " + status + ")" : message, fields);
            }
            Endpoint endpoint = response.request().tag(Endpoint.class);
            if (endpoint != null && data instanceof JSONObject && endpoint.accepts((JSONObject) data)) {
                return (JSONObject) data;
            }
            throw new ApiException(status, "Invalid response from FogHub (HTTP " + status + ")", Collections.emptyMap());
        }
    }

    private static Object readJson(ResponseBody body) throws IOException {
        if (body.contentLength() > MAX_RESPONSE_BYTES || body.source().request(MAX_RESPONSE_BYTES + 1L)) {
            return null;
        }
        try {
            JSONTokener tokener = new JSONTokener(body.string());
            Object data = tokener.nextValue();
            return tokener.nextClean() == 0 ? data : null;
        } catch (JSONException ignored) {
            // Parser exception messages may contain the response, including an account token.
            return null;
        }
    }

    private static String errorMessage(Object data, Map<String, String> fieldErrors) {
        if (data instanceof JSONObject) {
            return text(((JSONObject) data).opt("message"));
        }
        StringBuilder errors = new StringBuilder();
        if (data instanceof JSONArray) {
            JSONArray fields = (JSONArray) data;
            for (int i = 0; i < fields.length(); i++) {
                JSONObject field = fields.optJSONObject(i);
                String message = field == null ? "" : text(field.opt("message"));
                if (message.isEmpty()) {
                    continue;
                }
                if (errors.length() > 0) {
                    errors.append('\n');
                }
                String name = text(field.opt("field"));
                if (!name.isEmpty()) {
                    fieldErrors.put(name, message);
                    errors.append(name).append(": ");
                }
                errors.append(message);
            }
        }
        return errors.toString();
    }

    private static String text(Object value) {
        return value instanceof String ? ((String) value).trim() : "";
    }
}
