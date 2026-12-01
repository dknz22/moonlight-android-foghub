package com.limelight.foghub;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.List;
import java.util.function.IntFunction;

import static org.junit.Assert.*;

public class FogHubPcGamesTest {
    private static final IntFunction<String> ENGLISH_TITLE = id -> "Game #" + id;

    @Test public void searchesAllExpandedGamesInServerOrderIncludingSingleCharacterQueries() throws Exception {
        JSONArray games = new JSONArray();
        for (int i = 1; i <= 258; i++) {
            games.put(new JSONObject().put("game_id", i).put("name", "Game " + i));
        }
        games.getJSONObject(1).put("name", "Ведьмак");
        games.getJSONObject(257).put("name", "ВЕДЬМАК 3");
        JSONObject pc = new JSONObject().put("id", 42).put("game_count", 200).put("games", games);
        FogHubPcGames library = FogHubPcGames.read(pc, 42, ENGLISH_TITLE);

        assertEquals(258, library.search(" ").size());
        List<JSONObject> matches = library.search("  еДьМ  ");
        assertEquals(2, matches.size());
        assertSame(games.getJSONObject(1), matches.get(0));
        assertSame(games.getJSONObject(257), matches.get(1));
        assertEquals(2, library.search("в").size());
        assertTrue(library.search("Fallout").isEmpty());
    }

    @Test public void distinguishesAnEmptyPcLibraryFromAnInvalidOrDifferentPc() throws Exception {
        JSONObject pc = new JSONObject("{id:42,games:[]}");
        assertTrue(FogHubPcGames.read(pc, 42, ENGLISH_TITLE).search("").isEmpty());
        assertNull(FogHubPcGames.read(pc, 74, ENGLISH_TITLE));
        assertNull(FogHubPcGames.read(new JSONObject("{id:42}"), 42, ENGLISH_TITLE));
        assertNull(FogHubPcGames.read(new JSONObject("{id:42,games:[{game_id:0}]}"), 42, ENGLISH_TITLE));
        assertNull(FogHubPcGames.read(new JSONObject("{id:42,games:[{game_id:4294967297}]}"), 42, ENGLISH_TITLE));
        assertNull(FogHubPcGames.read(new JSONObject("{id:42,games:[null]}"), 42, ENGLISH_TITLE));
    }

    @Test public void keepsGamesWithMissingNamesAndRestoresPositionAcrossCatalogUpdates() throws Exception {
        JSONObject pc = new JSONObject("{id:42,games:[{game_id:16,name:null},{game_id:17,name:'Half-Life'}]}");
        List<JSONObject> rows = FogHubPcGames.read(pc, 42, ENGLISH_TITLE).search("");
        assertEquals(2, rows.size());
        assertEquals(1, FogHubPcGames.position(rows, 17, 0));
        assertEquals(0, FogHubPcGames.position(rows, 18, 0));
        assertEquals(1, FogHubPcGames.position(rows, 18, 99));
    }

    @Test public void findsAnUnnamedGameByItsDisplayedNumberAndLabel() throws Exception {
        JSONObject pc = new JSONObject("{id:42,games:[{game_id:16,name:null},{game_id:17,name:'Half-Life'}]}");
        FogHubPcGames english = FogHubPcGames.read(pc, 42, ENGLISH_TITLE);
        FogHubPcGames russian = FogHubPcGames.read(pc, 42, id -> "Игра №" + id);
        JSONObject unnamed = pc.getJSONArray("games").getJSONObject(0);
        assertSame(unnamed, english.search("16").get(0));
        assertSame(unnamed, english.search("game #16").get(0));
        assertSame(unnamed, russian.search("Игра №16").get(0));
        assertTrue(russian.search("Game #16").isEmpty());
        assertTrue(english.search("17").isEmpty());
    }
}
