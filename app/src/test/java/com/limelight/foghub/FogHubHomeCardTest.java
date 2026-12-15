package com.limelight.foghub;

import com.limelight.R;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class FogHubHomeCardTest {
    @Test public void resumeOnlyForAnUnambiguousActiveSessionOnThisComputer() throws Exception {
        FogHubHomeCard.Info card = new FogHubHomeCard.Info();
        String active = "{items:[{id:12,pc_id:5,status:1}],_meta:{currentPage:1,pageCount:1}}";
        card.status(new JSONObject(active), 5);
        assertEquals(R.string.foghub_home_active, card.state);
        assertEquals(R.string.foghub_continue_pc, card.action);

        card.status(new JSONObject(active), 7);
        assertEquals(R.string.foghub_home_check, card.action);
        card.status(new JSONObject("{items:[],_meta:{currentPage:1,pageCount:0}}"), 5);
        assertEquals(R.string.foghub_home_ended, card.state);
        assertEquals(R.string.foghub_pair_again, card.action);

        card.status(null, 5);
        assertEquals(R.string.foghub_home_unknown, card.state);
        assertEquals(R.string.foghub_home_check, card.action);
    }

    @Test public void onlyShowReportedDetailsForTheSelectedPc() throws Exception {
        FogHubHomeCard.Info card = new FogHubHomeCard.Info();
        JSONObject pc = new JSONObject("{id:5,gpu:' RTX 5070 ',cpu:null,games:[{game_id:1},{game_id:2}]}");
        card.details(pc, 7, 100);
        assertTrue(card.needsDetails(101));
        assertNull(card.gpu);
        assertNull(card.games);
        card.details(pc, 5, 100);
        assertFalse(card.needsDetails(60099));
        assertTrue(card.needsDetails(60100));
        assertEquals("RTX 5070", card.gpu);
        assertEquals("", card.cpu);
        assertEquals(Integer.valueOf(2), card.games);
    }
}
