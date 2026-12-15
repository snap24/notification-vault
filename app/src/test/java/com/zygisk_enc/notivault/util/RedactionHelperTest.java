package com.zygisk_enc.notivault.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RedactionHelperTest {

    @Test
    public void resolveMode_respectsToggleAndLevel() {
        assertEquals(RedactionHelper.MODE_OFF,
                RedactionHelper.resolveMode(false, RedactionHelper.LEVEL_ALL));
        assertEquals(RedactionHelper.MODE_OFF,
                RedactionHelper.resolveMode(false, RedactionHelper.LEVEL_BODY_AND_MEDIA));
        assertEquals(RedactionHelper.MODE_BODY_AND_MEDIA,
                RedactionHelper.resolveMode(true, RedactionHelper.LEVEL_BODY_AND_MEDIA));
        assertEquals(RedactionHelper.MODE_ALL,
                RedactionHelper.resolveMode(true, RedactionHelper.LEVEL_ALL));
        assertEquals(RedactionHelper.MODE_ALL,
                RedactionHelper.resolveMode(true, null));
    }

    @Test
    public void flagsAndDisplayTitle_behaveConsistentlyAcrossModes() {
        assertFalse(RedactionHelper.shouldRedactTitle(RedactionHelper.MODE_OFF));
        assertFalse(RedactionHelper.shouldRedactBodyOrMedia(RedactionHelper.MODE_OFF));

        assertFalse(RedactionHelper.shouldRedactTitle(RedactionHelper.MODE_BODY_AND_MEDIA));
        assertTrue(RedactionHelper.shouldRedactBodyOrMedia(RedactionHelper.MODE_BODY_AND_MEDIA));

        assertTrue(RedactionHelper.shouldRedactTitle(RedactionHelper.MODE_ALL));
        assertTrue(RedactionHelper.shouldRedactBodyOrMedia(RedactionHelper.MODE_ALL));

        assertEquals("Alice",
                RedactionHelper.getDisplayTitle(RedactionHelper.MODE_BODY_AND_MEDIA, "Alice", "Chat", "Hidden", true));
        assertEquals("Hidden",
                RedactionHelper.getDisplayTitle(RedactionHelper.MODE_ALL, "Alice", "Chat", "Hidden", true));
        assertEquals("Chat",
                RedactionHelper.getDisplayTitle(RedactionHelper.MODE_OFF, "", "Chat", "Hidden", true));
    }

    @Test
    public void getDisplayBody_masksSensitiveTextAndSwitchesLabelForMedia() {
        assertEquals("Expanded body",
                RedactionHelper.getDisplayBody(RedactionHelper.MODE_OFF, "Short", "Expanded body", "Body hidden", "Media hidden", false));
        assertEquals("Body hidden",
                RedactionHelper.getDisplayBody(RedactionHelper.MODE_BODY_AND_MEDIA, "OTP is 1234", null, "Body hidden", "Media hidden", false));
        assertEquals("Media hidden",
                RedactionHelper.getDisplayBody(RedactionHelper.MODE_ALL, "Photo caption", null, "Body hidden", "Media hidden", true));
    }
}
