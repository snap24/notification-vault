package com.zygisk_enc.notivault.util;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class EncryptionHelperFormatTest {

    @Test
    public void isEncrypted_rejectsNullShortAndPlainStrings() {
        assertFalse(EncryptionHelper.isEncrypted(null));
        assertFalse(EncryptionHelper.isEncrypted(""));
        assertFalse(EncryptionHelper.isEncrypted("short:string"));
        assertFalse(EncryptionHelper.isEncrypted("Hello world without any colon delimiter"));
        assertFalse(EncryptionHelper.isEncrypted("not16chars:restofthestring"));
        // Invalid Base64 characters (space / symbol) before colon at index 16
        assertFalse(EncryptionHelper.isEncrypted("1234 67890123456:cipherPayloadValue"));
        assertFalse(EncryptionHelper.isEncrypted("1234!67890123456:cipherPayloadValue"));
    }

    @Test
    public void isEncrypted_acceptsValidIvLengthPayloads() {
        // 12-byte IV -> 16 Base64 chars before ':'
        assertTrue(EncryptionHelper.isEncrypted("AAAAAAAAAAAAAAAA:cipherPayload123"));
        // 16-byte / 24-char prefix before ':'
        assertTrue(EncryptionHelper.isEncrypted("AAAAAAAAAAAAAAAAAAAAAAAA:cipher"));
        assertTrue(EncryptionHelper.isEncrypted("AbCd0123+/======:payloadData99"));
    }
}
