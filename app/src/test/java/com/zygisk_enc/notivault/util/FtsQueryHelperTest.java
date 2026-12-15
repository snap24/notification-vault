package com.zygisk_enc.notivault.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class FtsQueryHelperTest {

    @Test
    public void buildPrefixMatchQuery_returnsNullForBlankOrPunctuationOnly() {
        assertNull(FtsQueryHelper.buildPrefixMatchQuery(null));
        assertNull(FtsQueryHelper.buildPrefixMatchQuery(""));
        assertNull(FtsQueryHelper.buildPrefixMatchQuery("   "));
        assertNull(FtsQueryHelper.buildPrefixMatchQuery("... --- !!! () \"\""));
    }

    @Test
    public void buildPrefixMatchQuery_sanitizesOperatorsDeduplicatesAndPreservesPrefixMatching() {
        assertEquals("\"otp\"* \"alert\"*",
                FtsQueryHelper.buildPrefixMatchQuery("  OTP, alert! otp "));

        // Reserved FTS4 boolean words must stay safely quoted as literal search prefixes
        assertEquals("\"not\"* \"or\"* \"and\"*",
                FtsQueryHelper.buildPrefixMatchQuery("NOT OR AND"));

        // Special FTS syntax characters (*, quotes, hyphens, colons, parens) cannot cause malformed MATCH
        assertEquals("\"user\"* \"name\"* \"promo\"*",
                FtsQueryHelper.buildPrefixMatchQuery("\"user-name\": (promo*)"));
    }

    @Test
    public void buildPrefixMatchQuery_supportsSingleCharAndUnicodeTokens() {
        assertEquals("\"a\"*", FtsQueryHelper.buildPrefixMatchQuery("A"));
        assertEquals("\"café\"* \"123\"*", FtsQueryHelper.buildPrefixMatchQuery("Café 123"));
    }
}
