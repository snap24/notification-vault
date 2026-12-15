package com.zygisk_enc.notivault.util;

import java.util.Arrays;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppRuleDecisionTest {

    @Test
    public void blockAll_alwaysSkipsRegardlessOfRuleOrAllowKeywords() {
        assertTrue(AppRuleDecision.shouldSkip(true, false, null, null, "Hello world"));
        assertTrue(AppRuleDecision.shouldSkip(true, true, "", "hello", "Hello world"));
    }

    @Test
    public void disabledRule_neverSkipsWhenNotBlockedAll() {
        assertFalse(AppRuleDecision.shouldSkip(false, false, "otp, secret", "other", "Your OTP code is 1234"));
    }

    @Test
    public void blockKeywords_matchesWholeWordsCaseInsensitivelyAndIgnoresSubstrings() {
        assertTrue(AppRuleDecision.shouldSkip(false, true, "otp, promo", null, "Your OTP is 987654"));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "otp , promo", null, "Special [PROMO]!"));
        // Partial word inside another word should not match whole-word boundaries
        assertFalse(AppRuleDecision.shouldSkip(false, true, "otp", null, "hotspot active"));
    }

    @Test
    public void allowKeywords_actsAsWhitelistAndYieldsToBlockKeywords() {
        assertFalse(AppRuleDecision.shouldSkip(false, true, "", "payment, receipt", "Your Payment was processed"));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "", "payment, receipt", "Weekly newsletter"));
        // Block keyword overrides allow keyword
        assertTrue(AppRuleDecision.shouldSkip(false, true, "promo", "payment", "Payment promo alert"));
    }

    @Test
    public void regexMetacharactersAndNullContent_handledSafely() {
        assertFalse(AppRuleDecision.shouldSkip(false, true, "$100, c++", null, null));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "$100, [alert]", null, "You got $100 today"));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "$100, [alert]", null, "System [alert] triggered"));
    }

    @Test
    public void metadataChannelCategoryAndWildcards_matchStructuredFieldsOnly() {
        AppRuleDecision.RuleMetadata meta = AppRuleDecision.RuleMetadata.builder()
                .channelId("com.shop.promo_deals")
                .category("promo")
                .priority("Low (-1)")
                .priorityRaw(-1)
                .visibility("Private")
                .flags(Arrays.asList("FLAG_ONGOING_EVENT", "FLAG_GROUP_SUMMARY"))
                .isOngoing(true)
                .isClearable(false)
                .isGroupSummary(true)
                .tag("summary_tag")
                .shortcutId("conv_42")
                .groupKey("grp_sales")
                .actionsCount(1)
                .actionTitles(Arrays.asList("Mark as Read"))
                .userId(10)
                .build();

        // Plain keywords do NOT accidentally match metadata fields unless prefixed
        assertFalse(AppRuleDecision.shouldSkip(false, true, "promo, default, ongoing", null, "Order delivered", meta));

        // Channel ID (segment token, exact, wildcard)
        assertTrue(AppRuleDecision.shouldSkip(false, true, "channelId:promo", null, "Order delivered", meta));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "channelId:*deals", null, "Order delivered", meta));
        assertFalse(AppRuleDecision.shouldSkip(false, true, "channelId:promotions", null, "Order delivered", meta));

        // Allowlist using channelId or category
        assertFalse(AppRuleDecision.shouldSkip(false, true, "", "category:promo", "Simple text", meta));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "", "category:msg", "Simple text", meta));
    }

    @Test
    public void metadataPriorityFlagsBooleansAndProfile_matchAccurately() {
        AppRuleDecision.RuleMetadata meta = AppRuleDecision.RuleMetadata.builder()
                .priority("Low (-1)")
                .priorityRaw(-1)
                .visibility("Secret")
                .flags(Arrays.asList("FLAG_GROUP_SUMMARY", "FLAG_ONLY_ALERT_ONCE"))
                .isOngoing(false)
                .isClearable(true)
                .isGroupSummary(true)
                .actionTitles(Arrays.asList("Quick Reply"))
                .actionsCount(1)
                .userId(10)
                .build();

        // Priority -1 must not match +1 or 1
        assertTrue(AppRuleDecision.shouldSkip(false, true, "priority:low", null, "hi", meta));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "priority:-1", null, "hi", meta));
        assertFalse(AppRuleDecision.shouldSkip(false, true, "priority:1", null, "hi", meta));
        assertFalse(AppRuleDecision.shouldSkip(false, true, "priority:+1", null, "hi", meta));

        // Flags full, shorthand, and segment
        assertTrue(AppRuleDecision.shouldSkip(false, true, "flag:FLAG_GROUP_SUMMARY", null, "hi", meta));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "flag:GROUP_SUMMARY", null, "hi", meta));

        // Booleans, visibility, action, work profile
        assertTrue(AppRuleDecision.shouldSkip(false, true, "groupSummary:true", null, "hi", meta));
        assertFalse(AppRuleDecision.shouldSkip(false, true, "ongoing:true", null, "hi", meta));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "visibility:secret", null, "hi", meta));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "action:Reply", null, "hi", meta));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "profile:work", null, "hi", meta));
        assertFalse(AppRuleDecision.shouldSkip(false, true, "profile:personal", null, "hi", meta));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "userId:10", null, "hi", meta));
    }

    @Test
    public void plainColonTextAndNullMetadata_handledSafely() {
        // Non-metadata colons like 12:30 remain ordinary content keywords
        assertFalse(AppRuleDecision.hasMetadataFilters("12:30, Note: urgent"));
        assertTrue(AppRuleDecision.hasMetadataFilters("otp, channelId:promo"));
        assertTrue(AppRuleDecision.shouldSkip(false, true, "12:30", null, "Meeting at 12:30 PM", null));

        // Incomplete metadata filter token (nothing after :) must never match everything
        AppRuleDecision.RuleMetadata meta = AppRuleDecision.RuleMetadata.builder()
                .channelId("messages")
                .build();
        assertFalse(AppRuleDecision.shouldSkip(false, true, "channelId:", null, "channelId: messages", meta));

        // Helper formatting
        assertEquals("channelId:", AppRuleDecision.appendRuleToken("", "channelId:"));
        assertEquals("otp, channelId:promo", AppRuleDecision.appendRuleToken("otp,", "channelId:promo"));
    }
}
