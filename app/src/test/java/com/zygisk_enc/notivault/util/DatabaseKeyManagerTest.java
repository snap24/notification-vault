package com.zygisk_enc.notivault.util;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DatabaseKeyManagerTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void hasNonEmptyDatabaseFile_returnsFalseForNullMissingOrEmptyFiles() throws Exception {
        assertFalse(DatabaseKeyManager.hasNonEmptyDatabaseFile((File[]) null));
        assertFalse(DatabaseKeyManager.hasNonEmptyDatabaseFile((File) null));

        File missing = new File(tempFolder.getRoot(), "missing.db");
        File empty = tempFolder.newFile("empty.db");
        assertFalse(DatabaseKeyManager.hasNonEmptyDatabaseFile(missing, empty));
    }

    @Test
    public void hasNonEmptyDatabaseFile_returnsTrueWhenAnyDatabaseFileHasContent() throws Exception {
        File missing = new File(tempFolder.getRoot(), "missing.db");
        File realDb = tempFolder.newFile("notivault_database_encrypted.db");
        try (FileOutputStream fos = new FileOutputStream(realDb)) {
            fos.write(new byte[]{1, 2, 3, 4});
        }
        assertTrue(DatabaseKeyManager.hasNonEmptyDatabaseFile(missing, realDb));
    }
}
