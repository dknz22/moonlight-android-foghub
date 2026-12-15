package com.limelight.foghub;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class FogHubPcFeatures {
    private FogHubPcFeatures() {}

    static String modes(JSONObject pc) {
        List<String> modes = new ArrayList<>();
        for (String part : FogHubDisplay.text(pc, "resolution_text").replaceAll("(?i)FULLHD", "FHD").split("\\|")) {
            String mode = part.trim();
            if (!mode.isEmpty()) modes.add(mode);
        }
        if (Boolean.TRUE.equals(pc.opt("virtual_display")) && !modes.contains("*")) modes.add("*");
        return String.join("|", modes);
    }

    static Boolean flag(JSONObject object, String key) {
        Object value = object == null ? null : object.opt(key);
        return value instanceof Boolean ? (Boolean) value : null;
    }

    static Boolean microphone(JSONObject pc) {
        Boolean mic = flag(pc, "microphone");
        Boolean stream = flag(pc, "streaming_microphone");
        return mic == null || stream == null ? null : mic && stream;
    }

    static Boolean booking(JSONObject pc) {
        return flag(pc.optJSONObject("booking"), "enabled");
    }

    static String launcher(JSONObject pc, int gameId) {
        if (gameId <= 0) return "";
        JSONArray games = pc.optJSONArray("games");
        for (int i = 0; games != null && i < games.length(); i++) {
            JSONObject game = games.optJSONObject(i);
            if (game != null && game.optInt("game_id") == gameId) return FogHubDisplay.text(game, "launcher_type");
        }
        return "";
    }
}
