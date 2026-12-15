package com.zygisk_enc.notivault.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PreferenceRuleKeyTest {

    @Test
    public void autoDeleteRuleKey_roundTripsPersonalAndWorkUsers() {
        String personalKey = PreferenceUtil.makeAutoDeleteRuleKey("com.example.chat", 0);
        assertEquals("com.example.chat", personalKey);
        assertEquals("com.example.chat", PreferenceUtil.extractPackageFromRuleKey(personalKey));
        assertEquals(0, PreferenceUtil.extractUserIdFromRuleKey(personalKey));

        String workKey = PreferenceUtil.makeAutoDeleteRuleKey("com.example.chat", 10);
        assertEquals("com.example.chat#10", workKey);
        assertEquals("com.example.chat", PreferenceUtil.extractPackageFromRuleKey(workKey));
        assertEquals(10, PreferenceUtil.extractUserIdFromRuleKey(workKey));
    }

    @Test
    public void extractUserIdFromRuleKey_fallsBackToZeroOnMalformedSuffix() {
        assertEquals(0, PreferenceUtil.extractUserIdFromRuleKey("com.example.chat#"));
        assertEquals(0, PreferenceUtil.extractUserIdFromRuleKey("com.example.chat#abc"));
        assertEquals(0, PreferenceUtil.extractUserIdFromRuleKey("#10"));
    }

    @Test
    public void appIconLoaderMakeCacheKey_separatesProfiles() {
        assertEquals("com.whatsapp", AppIconLoader.makeCacheKey("com.whatsapp", 0));
        assertEquals("com.whatsapp#12", AppIconLoader.makeCacheKey("com.whatsapp", 12));
    }

    @Test
    public void profileModes_parseFormatAndResolveSelectedSubset() {
        java.util.List<Integer> available = java.util.Arrays.asList(0, 10, 999, -1);

        // Unconfigured (null) enables all detected profiles + All
        assertEquals(available, PreferenceUtil.resolveEnabledProfileModes(null, available, 10));

        // Custom selection of Personal + Clone + All keeps canonical order
        java.util.List<Integer> subset = PreferenceUtil.resolveEnabledProfileModes("999,-1,0", available, 10);
        assertEquals(java.util.Arrays.asList(0, 999, -1), subset);

        // Legacy mode 1 upgrades cleanly to real primary work profile (10)
        java.util.List<Integer> migrated = PreferenceUtil.resolveEnabledProfileModes("0,1", available, 10);
        assertEquals(java.util.Arrays.asList(0, 10), migrated);

        // Removed/unknown profile IDs fall back to all available instead of empty list
        assertEquals(available, PreferenceUtil.resolveEnabledProfileModes("777", available, 10));
        assertEquals("0,999,-1", PreferenceUtil.formatProfileModesString(subset));
    }

    @Test
    public void computeNextProfileMode_cyclesOnlySelectedModesSafely() {
        java.util.List<Integer> cycle = java.util.Arrays.asList(0, 999, -1);
        assertEquals(999, PreferenceUtil.computeNextProfileMode(0, cycle, 10));
        assertEquals(-1, PreferenceUtil.computeNextProfileMode(999, cycle, 10));
        assertEquals(0, PreferenceUtil.computeNextProfileMode(-1, cycle, 10));

        // Legacy 1 -> 10 if in cycle, or jumps cleanly to cycle start if current mode isn't in cycle
        java.util.List<Integer> workCycle = java.util.Arrays.asList(0, 10);
        assertEquals(0, PreferenceUtil.computeNextProfileMode(1, workCycle, 10));
        assertEquals(0, PreferenceUtil.computeNextProfileMode(10, cycle, 10));
    }

    @Test
    public void packageAllowedByRule_evaluatesGlobalExcludeAndIncludeModes() {
        java.util.Set<String> excluded = new java.util.HashSet<>(java.util.Arrays.asList("com.excluded.app"));
        java.util.Set<String> included = new java.util.HashSet<>(java.util.Arrays.asList("com.included.app"));

        // Global off -> always false, while per-app rule inspection preserves saved allow/exclude state
        org.junit.Assert.assertFalse(PreferenceUtil.isPackageAllowedByRule(false, true, excluded, included, "com.other.app"));
        org.junit.Assert.assertTrue(PreferenceUtil.isPackageAllowedByPerAppRule(true, excluded, included, "com.other.app"));

        // Default-all mode with exclusion list
        org.junit.Assert.assertTrue(PreferenceUtil.isPackageAllowedByRule(true, true, excluded, included, "com.other.app"));
        org.junit.Assert.assertFalse(PreferenceUtil.isPackageAllowedByRule(true, true, excluded, included, "com.excluded.app"));

        // Allowlist-only mode (defaultAll = false)
        org.junit.Assert.assertTrue(PreferenceUtil.isPackageAllowedByRule(true, false, excluded, included, "com.included.app"));
        org.junit.Assert.assertFalse(PreferenceUtil.isPackageAllowedByRule(true, false, excluded, included, "com.other.app"));

        // Null/empty package guards
        org.junit.Assert.assertFalse(PreferenceUtil.isPackageAllowedByRule(true, true, excluded, included, null));
        org.junit.Assert.assertFalse(PreferenceUtil.isPackageAllowedByRule(true, true, excluded, included, ""));
    }
}
