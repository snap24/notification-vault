package com.zygisk_enc.notivault.database;

import androidx.room.Entity;
import androidx.room.Fts4;
import androidx.room.FtsOptions;

/**
 * External-content SQLite FTS4 index backed directly by {@link NotificationEntity}.
 * Storing only the inverted index (without duplicating text columns) shrinks large databases
 * dramatically while SQLCipher encrypts all database pages transparently at rest.
 */
@Fts4(contentEntity = NotificationEntity.class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "notifications_fts")
public class NotificationFtsEntity {
    public String appName;
    public String title;
    public String text;
    public String bigText;
}
