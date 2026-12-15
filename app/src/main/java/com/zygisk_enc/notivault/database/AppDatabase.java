package com.zygisk_enc.notivault.database;

import android.content.Context;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;

@Database(entities = {NotificationEntity.class, AppRuleEntity.class, ToastEntity.class, NotificationFtsEntity.class}, version = 14, exportSchema = false)
public abstract class AppDatabase extends RoomDatabase {

    static {
        try {
            System.loadLibrary("sqlcipher");
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    private static volatile AppDatabase INSTANCE;
    private static final java.util.concurrent.atomic.AtomicBoolean FREELIST_CLEANUP_RUNNING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    public abstract NotificationDao notificationDao();
    public abstract AppRuleDao appRuleDao();
    public abstract ToastDao toastDao();

    public static final androidx.room.migration.Migration MIGRATION_1_8 = new androidx.room.migration.Migration(1, 8) {
        @Override
        public void migrate(@androidx.annotation.NonNull androidx.sqlite.db.SupportSQLiteDatabase database) {
            // 1. Add new columns to the existing 'notifications' table
            database.execSQL("ALTER TABLE `notifications` ADD COLUMN `duplicateCount` INTEGER NOT NULL DEFAULT 1");
            database.execSQL("ALTER TABLE `notifications` ADD COLUMN `imagePath` TEXT DEFAULT NULL");

            // 2. Create the missing indexes for the 'notifications' table
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_notifications_packageName` ON `notifications` (`packageName`)");
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_notifications_timestamp` ON `notifications` (`timestamp`)");

            // 3. Create the new 'app_rules' table
            database.execSQL("CREATE TABLE IF NOT EXISTS `app_rules` (" +
                    "`packageName` TEXT NOT NULL, " +
                    "`appName` TEXT, " +
                    "`blockAll` INTEGER NOT NULL, " +
                    "`blockKeywords` TEXT, " +
                    "`allowKeywords` TEXT, " +
                    "`isRuleEnabled` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`packageName`))");

            // 4. Create the new 'toasts' table
            database.execSQL("CREATE TABLE IF NOT EXISTS `toasts` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`packageName` TEXT, " +
                    "`appName` TEXT, " +
                    "`text` TEXT, " +
                    "`timestamp` INTEGER NOT NULL, " +
                    "`duplicateCount` INTEGER NOT NULL DEFAULT 1)");

            // 5. Create the indexes for the 'toasts' table
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_toasts_packageName` ON `toasts` (`packageName`)");
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_toasts_timestamp` ON `toasts` (`timestamp`)");
        }
    };

    public static final androidx.room.migration.Migration MIGRATION_7_8 = new androidx.room.migration.Migration(7, 8) {
        @Override
        public void migrate(@androidx.annotation.NonNull androidx.sqlite.db.SupportSQLiteDatabase database) {
            // Create indexes for notifications
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_notifications_packageName` ON `notifications` (`packageName`)");
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_notifications_timestamp` ON `notifications` (`timestamp`)");

            // Create indexes for toasts
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_toasts_packageName` ON `toasts` (`packageName`)");
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_toasts_timestamp` ON `toasts` (`timestamp`)");
        }
    };

    public static final androidx.room.migration.Migration MIGRATION_8_9 = new androidx.room.migration.Migration(8, 9) {
        @Override
        public void migrate(@androidx.annotation.NonNull androidx.sqlite.db.SupportSQLiteDatabase database) {
            database.execSQL("CREATE TABLE IF NOT EXISTS `search_tokens` (" +
                    "`tokenHash` INTEGER NOT NULL, " +
                    "`notificationId` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`tokenHash`, `notificationId`), " +
                    "FOREIGN KEY(`notificationId`) REFERENCES `notifications`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )");
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_search_tokens_tokenHash` ON `search_tokens` (`tokenHash`)");
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_search_tokens_notificationId` ON `search_tokens` (`notificationId`)");
        }
    };

    public static final androidx.room.migration.Migration MIGRATION_9_10 = new androidx.room.migration.Migration(9, 10) {
        @Override
        public void migrate(@androidx.annotation.NonNull androidx.sqlite.db.SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE `toasts` ADD COLUMN `duplicateCount` INTEGER NOT NULL DEFAULT 1");
        }
    };

    public static final androidx.room.migration.Migration MIGRATION_10_11 = new androidx.room.migration.Migration(10, 11) {
        @Override
        public void migrate(@androidx.annotation.NonNull androidx.sqlite.db.SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE `notifications` ADD COLUMN `bundleId` TEXT DEFAULT NULL");
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_notifications_bundleId` ON `notifications` (`bundleId`)");
        }
    };

    public static final androidx.room.migration.Migration MIGRATION_11_12 = new androidx.room.migration.Migration(11, 12) {
        @Override
        public void migrate(@androidx.annotation.NonNull androidx.sqlite.db.SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE `notifications` ADD COLUMN `userId` INTEGER NOT NULL DEFAULT 0");
            database.execSQL("ALTER TABLE `toasts` ADD COLUMN `userId` INTEGER NOT NULL DEFAULT 0");
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_notifications_userId` ON `notifications` (`userId`)");
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_toasts_userId` ON `toasts` (`userId`)");
        }
    };

    public static final androidx.room.migration.Migration MIGRATION_12_13 = new androidx.room.migration.Migration(12, 13) {
        @Override
        public void migrate(@androidx.annotation.NonNull androidx.sqlite.db.SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE `notifications` ADD COLUMN `metadata` TEXT DEFAULT NULL");
        }
    };

    /**
     * Migrates search indexing from bloated blind-index `search_tokens` (~200 MB at 80k logs)
     * to a compact external-content SQLite FTS4 index (`notifications_fts`), rebuilds it cleanly
     * from `notifications`, and drops `search_tokens` so disk space can be reclaimed.
     */
    public static final androidx.room.migration.Migration MIGRATION_13_14 = new androidx.room.migration.Migration(13, 14) {
        @Override
        public void migrate(@androidx.annotation.NonNull androidx.sqlite.db.SupportSQLiteDatabase database) {
            com.zygisk_enc.notivault.util.DatabaseCompactionHelper.onFtsMigrationStarted();
            database.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `notifications_fts` USING FTS4(" +
                    "`appName` TEXT, `title` TEXT, `text` TEXT, `bigText` TEXT, " +
                    "tokenize=unicode61, content=`notifications`)");
            database.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_notifications_fts_BEFORE_UPDATE " +
                    "BEFORE UPDATE ON `notifications` BEGIN DELETE FROM `notifications_fts` WHERE `docid`=OLD.`rowid`; END");
            database.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_notifications_fts_BEFORE_DELETE " +
                    "BEFORE DELETE ON `notifications` BEGIN DELETE FROM `notifications_fts` WHERE `docid`=OLD.`rowid`; END");
            database.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_notifications_fts_AFTER_UPDATE " +
                    "AFTER UPDATE ON `notifications` BEGIN INSERT INTO `notifications_fts`(`docid`, `appName`, `title`, `text`, `bigText`) " +
                    "VALUES (NEW.`rowid`, NEW.`appName`, NEW.`title`, NEW.`text`, NEW.`bigText`); END");
            database.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_notifications_fts_AFTER_INSERT " +
                    "AFTER INSERT ON `notifications` BEGIN INSERT INTO `notifications_fts`(`docid`, `appName`, `title`, `text`, `bigText`) " +
                    "VALUES (NEW.`rowid`, NEW.`appName`, NEW.`title`, NEW.`text`, NEW.`bigText`); END");
            database.execSQL("INSERT INTO `notifications_fts`(`notifications_fts`) VALUES('rebuild')");
            database.execSQL("DROP TABLE IF EXISTS `search_tokens`");
        }
    };

    public static void addAllMigrations(@androidx.annotation.NonNull RoomDatabase.Builder<AppDatabase> builder) {
        builder.addMigrations(
                MIGRATION_1_8,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
                MIGRATION_10_11,
                MIGRATION_11_12,
                MIGRATION_12_13,
                MIGRATION_13_14
        );
    }

    public static final String DATABASE_NAME = "notivault_database_encrypted.db";

    public static AppDatabase getInstance(Context context) {
        if (INSTANCE == null) {
            synchronized (AppDatabase.class) {
                if (INSTANCE == null) {
                    Context appContext = context.getApplicationContext();
                    com.zygisk_enc.notivault.util.DatabaseCompactionHelper.prepareAppContext(appContext);
                    com.zygisk_enc.notivault.util.DatabaseMigrationHelper.ensureMigrated(appContext);

                    if (INSTANCE == null) {
                        byte[] passphrase = com.zygisk_enc.notivault.util.DatabaseKeyManager.getDatabasePassphrase(appContext);
                        net.zetetic.database.sqlcipher.SupportOpenHelperFactory factory =
                                new net.zetetic.database.sqlcipher.SupportOpenHelperFactory(passphrase);

                        RoomDatabase.Builder<AppDatabase> builder = Room.databaseBuilder(
                                appContext,
                                AppDatabase.class,
                                DATABASE_NAME
                        )
                        .openHelperFactory(factory)
                        .addCallback(new Callback() {
                            @Override
                            public void onOpen(@androidx.annotation.NonNull androidx.sqlite.db.SupportSQLiteDatabase db) {
                                super.onOpen(db);
                                boolean ftsUpgradePending = com.zygisk_enc.notivault.util.DatabaseCompactionHelper.beginCompactionIfPending(appContext);
                                long freePages = 0L;
                                if (!ftsUpgradePending) {
                                    try (android.database.Cursor c = db.query("PRAGMA freelist_count;", null)) {
                                        if (c != null && c.moveToFirst()) {
                                            freePages = c.getLong(0);
                                        }
                                    } catch (Exception ignored) {}
                                }
                                if (ftsUpgradePending || freePages > 1000L) {
                                    triggerVacuumCleanupAsync(appContext, ftsUpgradePending);
                                }
                            }
                        });
                        addAllMigrations(builder);
                        INSTANCE = builder.build();
                    }
                }
            }
        }
        return INSTANCE;
    }

    public static void setInstance(AppDatabase instance) {
        synchronized (AppDatabase.class) {
            INSTANCE = instance;
        }
    }

    public static void destroyInstance() {
        synchronized (AppDatabase.class) {
            if (INSTANCE != null) {
                try {
                    if (INSTANCE.isOpen()) {
                        INSTANCE.close();
                    }
                } catch (Exception ignored) {}
                INSTANCE = null;
            }
        }
    }

    /**
     * Flushes committed WAL pages into the main encrypted database and truncates the -wal file.
     */
    public void checkpointWal() {
        try {
            androidx.sqlite.db.SupportSQLiteDatabase sdb = getOpenHelper().getWritableDatabase();
            try (android.database.Cursor c = sdb.query("PRAGMA wal_checkpoint(TRUNCATE);", null)) {
                if (c != null) {
                    while (c.moveToNext()) {}
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * Runs WAL checkpoint + SQLite VACUUM in a single background task when disk reclamation
     * is pending after FTS migration or heavy deletion, then notifies any attached UI listener.
     */
    public static void triggerVacuumCleanupAsync(@androidx.annotation.NonNull Context appContext, boolean notifyFtsCompaction) {
        if (!FREELIST_CLEANUP_RUNNING.compareAndSet(false, true)) {
            return;
        }
        final Context safeAppCtx = appContext.getApplicationContext();
        com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
            try {
                Thread.sleep(400);
                AppDatabase liveDb = INSTANCE;
                if (liveDb == null) {
                    liveDb = getInstance(safeAppCtx);
                }
                if (liveDb != null && liveDb.isOpen()) {
                    liveDb.checkpointAndVacuum();
                }
            } catch (Exception ignored) {
            } finally {
                FREELIST_CLEANUP_RUNNING.set(false);
                if (notifyFtsCompaction
                        || com.zygisk_enc.notivault.util.DatabaseCompactionHelper.beginCompactionIfPending(safeAppCtx)) {
                    com.zygisk_enc.notivault.util.DatabaseCompactionHelper.onFtsCompactionFinished(safeAppCtx);
                }
            }
        });
    }

    public void checkpointAndVacuum() {
        try {
            androidx.sqlite.db.SupportSQLiteDatabase sdb = getOpenHelper().getWritableDatabase();
            // 1. Truncate WAL file down to 0 bytes
            try (android.database.Cursor c = sdb.query("PRAGMA wal_checkpoint(TRUNCATE);", null)) {
                if (c != null) {
                    while (c.moveToNext()) {}
                }
            } catch (Exception ignored) {}

            // 2. Allow Room's InvalidationTracker background cursor to close
            try {
                Thread.sleep(120);
            } catch (InterruptedException ignored) {}

            // 3. Rebuild and shrink the encrypted database file via VACUUM with retry
            for (int i = 0; i < 3; i++) {
                try {
                    sdb.execSQL("VACUUM;");
                    break;
                } catch (Exception ex) {
                    try {
                        Thread.sleep(150);
                    } catch (InterruptedException ignored) {}
                }
            }

            // 4. Final WAL truncation to clean any temp vacuum journal pages
            try (android.database.Cursor c = sdb.query("PRAGMA wal_checkpoint(TRUNCATE);", null)) {
                if (c != null) {
                    while (c.moveToNext()) {}
                }
            } catch (Exception ignored) {}
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
