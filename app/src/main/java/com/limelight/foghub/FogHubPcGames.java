package com.limelight.foghub;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;

final class FogHubPcGames {
    final JSONObject pc;
    final List<JSONObject> games;
    private final IntFunction<String> numberedTitle;

    private FogHubPcGames(JSONObject pc, List<JSONObject> games, IntFunction<String> numberedTitle) {
        this.pc = pc;
        this.games = games;
        this.numberedTitle = numberedTitle;
    }

    static FogHubPcGames read(JSONObject pc, int expectedId, IntFunction<String> numberedTitle) {
        if (pc == null || pc.optLong("id") != expectedId) return null;
        JSONArray expanded = pc.optJSONArray("games");
        if (expanded == null) return null;
        List<JSONObject> games = new ArrayList<>(expanded.length());
        for (int i = 0; i < expanded.length(); i++) {
            JSONObject game = expanded.optJSONObject(i);
            Object id = game == null ? null : game.opt("game_id");
            if (!(id instanceof Integer || id instanceof Long) ||
                    ((Number) id).longValue() <= 0 || ((Number) id).longValue() > Integer.MAX_VALUE) return null;
            games.add(game);
        }
        return new FogHubPcGames(pc, games, numberedTitle);
    }

    String title(JSONObject game) {
        String name = FogHubDisplay.text(game, "name");
        return name.isEmpty() ? numberedTitle.apply(game.optInt("game_id")) : name;
    }

    List<JSONObject> search(String input) {
        String query = input.trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty()) return games;
        List<JSONObject> matches = new ArrayList<>();
        for (JSONObject game : games) {
            if (title(game).toLowerCase(Locale.ROOT).contains(query)) matches.add(game);
        }
        return matches;
    }

    static int position(List<JSONObject> games, int id, int previous) {
        int position = Math.max(0, Math.min(games.size() - 1, previous));
        if (id > 0 && !games.isEmpty() && games.get(position).optInt("game_id") != id) {
            for (int i = 0; i < games.size(); i++) {
                if (games.get(i).optInt("game_id") == id) return i;
            }
        }
        return position;
    }
}
