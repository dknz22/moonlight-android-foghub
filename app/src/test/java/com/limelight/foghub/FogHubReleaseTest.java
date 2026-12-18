package com.limelight.foghub;

import org.json.JSONException;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class FogHubReleaseTest {
    private static final String MANIFEST = """
            {"versionCode":329,"versionName":"beta.1","size":3,"mandatory":true,
             "minSdk":21,"notes":"Fixes","beta":true,
             "sha256":"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"}
            """;

    @Test public void metadataAndTag() throws Exception {
        FogHubRelease release = new FogHubRelease(MANIFEST);
        assertEquals("v329-beta.1", release.tag);
        assertTrue(release.mandatory);
        assertTrue(release.beta);
        assertEquals("Fixes", release.notes);
    }

    @Test public void rejectsInvalidMetadata() {
        for (String invalid : new String[]{MANIFEST.replace("beta.1", "../x"),
                MANIFEST.replace("329", "-1"), MANIFEST.replace("ba78", "xxxx"),
                MANIFEST.replace(":3,", ":0,"), "{}"}) {
            assertThrows(JSONException.class, () -> new FogHubRelease(invalid));
        }
    }

    @Test public void betaIncludesNewerStableAndSkipsDrafts() throws Exception {
        assertEquals("v331-stable", FogHubRelease.newestTag("""
                [{"tag_name":"v332-beta","draft":true},{"tag_name":"v330-beta","prerelease":true},
                 {"tag_name":"v331-stable"},{"tag_name":"legacy"}]
                """));
        assertNull(FogHubRelease.newestTag("[]"));
    }

    @Test public void streamAndVerify() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        List<Integer> progress = new ArrayList<>();
        new FogHubRelease(MANIFEST).verify(new ByteArrayInputStream("abc".getBytes()), output, progress::add);
        assertEquals("abc", output.toString());
        assertEquals(Integer.valueOf(100), progress.get(progress.size() - 1));
    }

    @Test public void rejectsCorruptionTruncationAndExtraBytes() throws Exception {
        FogHubRelease release = new FogHubRelease(MANIFEST);
        for (String data : new String[]{"abd", "ab", "abcd"}) {
            assertThrows(IOException.class, () -> release.verify(
                    new ByteArrayInputStream(data.getBytes()), null, ignored -> {}));
        }
    }
}
