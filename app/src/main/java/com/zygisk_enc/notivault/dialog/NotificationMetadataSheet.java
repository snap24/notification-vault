package com.zygisk_enc.notivault.dialog;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.zygisk_enc.notivault.AppRuleEditActivity;
import com.zygisk_enc.notivault.BaseActivity;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.database.NotificationEntity;
import com.zygisk_enc.notivault.util.AppIconLoader;
import com.zygisk_enc.notivault.util.EncryptionHelper;
import com.zygisk_enc.notivault.util.ProfileUtil;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class NotificationMetadataSheet {

    private NotificationMetadataSheet() {}

    public static void show(@NonNull Context context, @NonNull NotificationEntity entity) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View view = LayoutInflater.from(context).inflate(R.layout.dialog_notification_metadata, null);
        dialog.setContentView(view);
        dialog.getBehavior().setSkipCollapsed(true);
        dialog.getBehavior().setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
        BaseActivity.applyGlassBottomSheetWindow(dialog);
        dialog.setOnShowListener(d -> {
            BaseActivity.styleShownBottomSheet(dialog);
            dialog.getBehavior().setSkipCollapsed(true);
            dialog.getBehavior().setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
        });

        ImageView ivIcon = view.findViewById(R.id.iv_meta_icon);
        TextView tvAppName = view.findViewById(R.id.tv_meta_app_name);
        TextView tvPkgName = view.findViewById(R.id.tv_meta_package_name);
        TextView tvProfileBadge = view.findViewById(R.id.tv_meta_profile_badge);
        View btnCopyJson = view.findViewById(R.id.btn_copy_json);

        // 2x2 Quick Specs Boxes
        TextView tvBoxSpace = view.findViewById(R.id.tv_meta_box_space);
        TextView tvBoxDbId = view.findViewById(R.id.tv_meta_box_db_id);
        TextView tvBoxPriority = view.findViewById(R.id.tv_meta_box_priority);
        TextView tvBoxDuplicates = view.findViewById(R.id.tv_meta_box_duplicates);

        // Identity card
        TextView tvRowPkg = view.findViewById(R.id.tv_meta_row_pkg);
        TextView tvRowUserId = view.findViewById(R.id.tv_meta_row_user_id);
        TextView tvRowBundleId = view.findViewById(R.id.tv_meta_row_bundle_id);

        // Timing card
        TextView tvRowTimeExact = view.findViewById(R.id.tv_meta_row_time_exact);
        TextView tvRowEpochMs = view.findViewById(R.id.tv_meta_row_epoch_ms);

        // System attributes card
        TextView tvRowChannel = view.findViewById(R.id.tv_meta_row_channel);
        TextView tvRowSystemId = view.findViewById(R.id.tv_meta_row_system_id);
        TextView tvRowCategory = view.findViewById(R.id.tv_meta_row_category);
        TextView tvRowVisibility = view.findViewById(R.id.tv_meta_row_visibility);
        TextView tvRowActions = view.findViewById(R.id.tv_meta_row_actions);
        TextView tvRowFlags = view.findViewById(R.id.tv_meta_row_flags);

        // Security & Content card
        TextView tvRowEncryption = view.findViewById(R.id.tv_meta_row_encryption);
        TextView tvRowChars = view.findViewById(R.id.tv_meta_row_chars);
        TextView tvRowMedia = view.findViewById(R.id.tv_meta_row_media);

        // Header info
        AppIconLoader.getInstance(context).loadInto(ivIcon, entity.packageName, entity.userId, R.drawable.ic_notification);
        tvAppName.setText(entity.appName != null && !entity.appName.isEmpty() ? entity.appName : entity.packageName);
        tvPkgName.setText(entity.packageName);

        boolean isWork = ProfileUtil.isWorkProfile(context, entity.userId);
        if (isWork) {
            tvProfileBadge.setText(ProfileUtil.getProfileBadgeLabel(context, entity.userId));
            tvProfileBadge.setVisibility(View.VISIBLE);
        } else {
            tvProfileBadge.setText(R.string.badge_personal);
            tvProfileBadge.setVisibility(View.VISIBLE);
        }

        // Quick Specs Grid
        String spaceShort = isWork ? context.getString(R.string.meta_space_box_work, entity.userId) : context.getString(R.string.meta_space_box_personal, entity.userId);
        if (tvBoxSpace != null) tvBoxSpace.setText(spaceShort);
        if (tvBoxDbId != null) tvBoxDbId.setText("#" + entity.id);
        if (tvBoxDuplicates != null) {
            String dupStr = entity.duplicateCount == 1
                    ? context.getString(R.string.meta_duplicate_event_singular, entity.duplicateCount)
                    : context.getString(R.string.meta_duplicate_event_plural, entity.duplicateCount);
            tvBoxDuplicates.setText(dupStr);
        }

        // Section 1: Identity
        tvRowPkg.setText(context.getString(R.string.meta_label_package, entity.packageName));
        String spaceLabel = isWork ? context.getString(R.string.meta_space_work, entity.userId) : context.getString(R.string.meta_space_personal, entity.userId);
        tvRowUserId.setText(context.getString(R.string.meta_label_user_id, spaceLabel));
        tvRowBundleId.setText(context.getString(R.string.meta_label_bundle_id, entity.bundleId != null && !entity.bundleId.isEmpty() ? entity.bundleId : context.getString(R.string.meta_none)));

        // Section 2: Timing
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS z", Locale.getDefault());
        tvRowTimeExact.setText(context.getString(R.string.meta_label_exact_time, sdf.format(new Date(entity.timestamp))));
        tvRowEpochMs.setText(context.getString(R.string.meta_label_epoch_ms, String.valueOf(entity.timestamp)));

        // Fast non-blocking initial values before background resolution completes.
        String initialTitle = entity.decryptedTitle != null ? entity.decryptedTitle
                : (!EncryptionHelper.isEncrypted(entity.title) ? entity.title : "");
        String initialText = entity.decryptedText != null ? entity.decryptedText
                : (!EncryptionHelper.isEncrypted(entity.text) ? entity.text : "");
        String initialBig = entity.decryptedBigText != null ? entity.decryptedBigText
                : (entity.bigText != null && !EncryptionHelper.isEncrypted(entity.bigText) ? entity.bigText : "");

        final int[] charCounts = new int[]{
                initialTitle != null ? initialTitle.length() : 0,
                Math.max(initialText != null ? initialText.length() : 0, initialBig != null ? initialBig.length() : 0)
        };
        final JSONObject[] parsedMetaHolder = new JSONObject[]{null};

        tvRowEncryption.setText(R.string.meta_encryption_value);
        tvRowChars.setText(context.getString(R.string.meta_label_content_length, charCounts[0], charCounts[1]));
        tvRowMedia.setText(context.getString(R.string.meta_label_media_none));

        tvRowChannel.setText(context.getString(R.string.meta_label_channel_id, context.getString(R.string.meta_not_recorded)));
        tvRowSystemId.setText(context.getString(R.string.meta_label_system_id_simple));
        tvRowCategory.setText(context.getString(R.string.meta_label_category, context.getString(R.string.meta_none)));
        tvRowVisibility.setText(context.getString(R.string.meta_label_visibility_ongoing, context.getString(R.string.meta_visibility_default), context.getString(R.string.meta_yes), context.getString(R.string.meta_no)));
        tvRowActions.setText(context.getString(R.string.meta_label_actions, "0"));
        tvRowFlags.setText(context.getString(R.string.meta_label_flags, context.getString(R.string.meta_not_recorded)));
        if (tvBoxPriority != null) tvBoxPriority.setText(context.getString(R.string.meta_priority_default));

        final Context appCtx = context.getApplicationContext();
        final java.lang.ref.WeakReference<BottomSheetDialog> dialogRef = new java.lang.ref.WeakReference<>(dialog);
        final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
            String decTitle = entity.decryptedTitle != null ? entity.decryptedTitle : EncryptionHelper.decrypt(entity.title);
            String decText = entity.decryptedText != null ? entity.decryptedText : EncryptionHelper.decrypt(entity.text);
            String decBig = entity.decryptedBigText != null
                    ? entity.decryptedBigText
                    : (entity.bigText != null ? EncryptionHelper.decrypt(entity.bigText) : "");
            entity.decryptedTitle = decTitle;
            entity.decryptedText = decText;
            entity.decryptedBigText = decBig;

            final int resolvedTitleLen = decTitle != null ? decTitle.length() : 0;
            final int resolvedContentLen = Math.max(decText != null ? decText.length() : 0, decBig != null ? decBig.length() : 0);

            JSONObject metaObj = null;
            if (entity.metadata != null && !entity.metadata.trim().isEmpty()) {
                try {
                    metaObj = new JSONObject(entity.metadata);
                } catch (Exception ignored) {}
            }

            long mediaBytes = 0L;
            int mediaCount = 0;
            if (entity.imagePath != null && !entity.imagePath.trim().isEmpty()) {
                String[] parts = entity.imagePath.split("\\|");
                for (String p : parts) {
                    if (p != null && !p.trim().isEmpty()) {
                        File f = new File(p.trim());
                        if (f.exists()) {
                            mediaBytes += f.length();
                            mediaCount++;
                        }
                    }
                }
            }

            final JSONObject resolvedMeta = metaObj;
            final int resolvedMediaCount = mediaCount;
            final long resolvedMediaKb = mediaBytes / 1024;

            mainHandler.post(() -> {
                BottomSheetDialog activeDialog = dialogRef.get();
                if (activeDialog == null || !activeDialog.isShowing()) return;

                charCounts[0] = resolvedTitleLen;
                charCounts[1] = resolvedContentLen;
                parsedMetaHolder[0] = resolvedMeta;

                tvRowChars.setText(appCtx.getString(R.string.meta_label_content_length, resolvedTitleLen, resolvedContentLen));
                if (resolvedMediaCount > 0 || (entity.imagePath != null && !entity.imagePath.trim().isEmpty())) {
                    tvRowMedia.setText(appCtx.getString(R.string.meta_label_media_details, resolvedMediaCount, resolvedMediaKb));
                }

                String resolvedPriority = appCtx.getString(R.string.meta_priority_default);
                if (resolvedMeta != null) {
                    String channelId = resolvedMeta.optString("channelId", appCtx.getString(R.string.meta_none));
                    tvRowChannel.setText(appCtx.getString(R.string.meta_label_channel_id, channelId));

                    int notifId = resolvedMeta.optInt("notificationId", 0);
                    String tag = resolvedMeta.optString("tag", null);
                    String tagStr = (tag == null || tag.equals("null")) ? appCtx.getString(R.string.meta_none) : tag;
                    tvRowSystemId.setText(appCtx.getString(R.string.meta_label_system_id, notifId, tagStr));

                    String category = resolvedMeta.optString("category", appCtx.getString(R.string.meta_none));
                    tvRowCategory.setText(appCtx.getString(R.string.meta_label_category, category));

                    resolvedPriority = resolvedMeta.optString("priority", appCtx.getString(R.string.meta_priority_default));

                    String visibility = resolvedMeta.optString("visibility", appCtx.getString(R.string.meta_visibility_default));
                    boolean clearable = resolvedMeta.optBoolean("isClearable", true);
                    boolean ongoing = resolvedMeta.optBoolean("isOngoing", false);
                    String clearableStr = clearable ? appCtx.getString(R.string.meta_yes) : appCtx.getString(R.string.meta_no);
                    String ongoingStr = ongoing ? appCtx.getString(R.string.meta_yes) : appCtx.getString(R.string.meta_no);
                    tvRowVisibility.setText(appCtx.getString(R.string.meta_label_visibility_ongoing, visibility, clearableStr, ongoingStr));

                    int actionsCount = resolvedMeta.optInt("actionsCount", 0);
                    JSONArray actionTitles = resolvedMeta.optJSONArray("actionTitles");
                    StringBuilder actionsSb = new StringBuilder(String.valueOf(actionsCount));
                    if (actionTitles != null && actionTitles.length() > 0) {
                        actionsSb.append(" (");
                        for (int i = 0; i < actionTitles.length(); i++) {
                            if (i > 0) actionsSb.append(", ");
                            actionsSb.append(actionTitles.optString(i));
                        }
                        actionsSb.append(")");
                    }
                    tvRowActions.setText(appCtx.getString(R.string.meta_label_actions, actionsSb.toString()));

                    JSONArray flagsArr = resolvedMeta.optJSONArray("flags");
                    if (flagsArr != null && flagsArr.length() > 0) {
                        StringBuilder flagsSb = new StringBuilder();
                        for (int i = 0; i < flagsArr.length(); i++) {
                            if (i > 0) flagsSb.append(", ");
                            flagsSb.append(flagsArr.optString(i));
                        }
                        tvRowFlags.setText(appCtx.getString(R.string.meta_label_flags, flagsSb.toString()));
                    } else {
                        tvRowFlags.setText(appCtx.getString(R.string.meta_label_flags, appCtx.getString(R.string.meta_none)));
                    }
                }
                if (tvBoxPriority != null) tvBoxPriority.setText(resolvedPriority);
            });
        });

        // Copy Full JSON
        btnCopyJson.setOnClickListener(v -> {
            try {
                JSONObject fullJson = new JSONObject();
                fullJson.put("databaseId", entity.id);
                fullJson.put("packageName", entity.packageName);
                fullJson.put("appName", entity.appName);
                fullJson.put("userId", entity.userId);
                fullJson.put("isWorkProfile", isWork);
                fullJson.put("bundleId", entity.bundleId);
                fullJson.put("timestamp", entity.timestamp);
                fullJson.put("formattedTime", sdf.format(new Date(entity.timestamp)));
                fullJson.put("duplicateCount", entity.duplicateCount);
                fullJson.put("titleLength", charCounts[0]);
                fullJson.put("textLength", charCounts[1]);
                fullJson.put("encryption", "AES-256-GCM");

                if (parsedMetaHolder[0] != null) {
                    fullJson.put("systemAttributes", parsedMetaHolder[0]);
                }

                ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("notification_metadata", fullJson.toString(2)));
                    Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        });

        View btnMetaFilterRule = view.findViewById(R.id.btn_meta_filter_rule);
        if (btnMetaFilterRule != null) {
            btnMetaFilterRule.setOnClickListener(v -> {
                java.util.List<String> suggestions = buildMetadataFilterSuggestions(parsedMetaHolder[0], entity.userId);
                if (suggestions.isEmpty()) {
                    openRuleEditor(context, entity, null, dialog);
                    return;
                }
                java.util.List<String> labels = new java.util.ArrayList<>(suggestions);
                labels.add(context.getString(R.string.meta_filter_open_editor));
                androidx.appcompat.app.AlertDialog chooser = new MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.meta_filter_chooser_title)
                        .setItems(labels.toArray(new CharSequence[0]), (d, which) -> {
                            String selectedToken = which < suggestions.size() ? suggestions.get(which) : null;
                            openRuleEditor(context, entity, selectedToken, dialog);
                        })
                        .setNegativeButton(R.string.cancel, null)
                        .create();
                BaseActivity.showDialog(context, chooser);
            });
        }

        BaseActivity.showDialog(context, dialog);
    }

    private static java.util.List<String> buildMetadataFilterSuggestions(JSONObject meta, int userId) {
        java.util.List<String> tokens = new java.util.ArrayList<>();
        if (meta != null) {
            String channelId = meta.optString("channelId", "");
            if (!channelId.isEmpty() && !"null".equalsIgnoreCase(channelId)) {
                tokens.add("channelId:" + channelId);
            }
            String category = meta.optString("category", "");
            if (!category.isEmpty() && !"null".equalsIgnoreCase(category)) {
                tokens.add("category:" + category);
            }
            String priority = meta.optString("priority", "");
            if (!priority.isEmpty()) {
                int parenIdx = priority.indexOf('(');
                String shortPrio = parenIdx > 0 ? priority.substring(0, parenIdx).trim() : priority;
                tokens.add("priority:" + shortPrio.toLowerCase(Locale.ROOT));
            }
            if (meta.optBoolean("isOngoing", false)) {
                tokens.add("ongoing:true");
            }
            if (!meta.optBoolean("isClearable", true)) {
                tokens.add("clearable:false");
            }
            JSONArray flags = meta.optJSONArray("flags");
            if (flags != null) {
                for (int i = 0; i < flags.length() && tokens.size() < 6; i++) {
                    String f = flags.optString(i, "");
                    if (!f.isEmpty()) {
                        tokens.add("flag:" + f);
                    }
                }
            }
            String tag = meta.optString("tag", "");
            if (!tag.isEmpty() && !"null".equalsIgnoreCase(tag)) {
                tokens.add("tag:" + tag);
            }
        }
        tokens.add("userId:" + userId);
        return tokens;
    }

    private static void openRuleEditor(
            @NonNull Context context,
            @NonNull NotificationEntity entity,
            String prefillToken,
            @NonNull BottomSheetDialog sheet) {
        Intent intent = new Intent(context, AppRuleEditActivity.class);
        intent.putExtra(AppRuleEditActivity.EXTRA_PACKAGE_NAME, entity.packageName);
        intent.putExtra(AppRuleEditActivity.EXTRA_APP_NAME, entity.appName);
        intent.putExtra(AppRuleEditActivity.EXTRA_USER_ID, entity.userId);
        if (prefillToken != null && !prefillToken.isEmpty()) {
            intent.putExtra(AppRuleEditActivity.EXTRA_PREFILL_BLOCK_TOKEN, prefillToken);
        }
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        sheet.dismiss();
        context.startActivity(intent);
    }
}
