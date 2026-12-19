package com.limelight.foghub;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

final class FogHubFavorite {
    static final int MAX_NOTE = 200;

    static JSONObject gameBody(int gameId, boolean save) {
        if (gameId <= 0) throw new IllegalArgumentException("Invalid game");
        Map<String, Object> data = new HashMap<>();
        data.put("id", gameId);
        data.put("remove", !save);
        return new JSONObject(data);
    }

    // A saved PC can have an empty note. Null means the PC is outside the collection.
    static String note(JSONObject response, String field) {
        if (!response.optBoolean("is_favorite")) return null;
        return response.isNull(field) ? "" : response.optString(field);
    }

    static boolean confirmed(JSONObject response, String desiredNote) {
        return (desiredNote == null || response.has("comment"))
                && Objects.equals(desiredNote, note(response, "comment"));
    }

    static JSONObject body(int pcId, String note) {
        if (pcId <= 0 || (note != null && note.codePointCount(0, note.length()) > MAX_NOTE)) {
            throw new IllegalArgumentException("Invalid favorite");
        }
        Map<String, Object> data = new HashMap<>();
        data.put("id", pcId);
        if (note == null) data.put("remove", true);
        else data.put("comment", note);
        return new JSONObject(data);
    }
}
