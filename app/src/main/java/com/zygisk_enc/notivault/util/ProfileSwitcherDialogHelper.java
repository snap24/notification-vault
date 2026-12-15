package com.zygisk_enc.notivault.util;

import android.app.Dialog;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.color.MaterialColors;
import com.zygisk_enc.notivault.BaseActivity;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.viewmodel.NotificationViewModel;
import com.zygisk_enc.notivault.widget.WidgetHelper;
import java.util.ArrayList;
import java.util.List;

/**
 * Shows the frosted Profile Switcher dialog: lets the user switch directly to any profile
 * (Personal, Work, Clone, Private, All) and choose which profiles belong in the quick-switch cycle.
 */
public final class ProfileSwitcherDialogHelper {

    private ProfileSwitcherDialogHelper() {}

    public static void show(@NonNull Context context, @Nullable NotificationViewModel viewModel) {
        show(context, viewModel, null);
    }

    public static void show(
            @NonNull Context context,
            @Nullable NotificationViewModel viewModel,
            @Nullable Runnable onCycleUpdated) {
        BaseActivity activity = BaseActivity.findBaseActivity(context);
        if (activity != null && (activity.isFinishing() || activity.isDestroyed())) {
            return;
        }

        List<ProfileUtil.ProfileOption> options = ProfileUtil.getSwitchableProfiles(context);
        List<Integer> enabledModes = new ArrayList<>(PreferenceUtil.getEnabledProfileSwitchModes(context));
        int currentActiveMode = (viewModel != null && viewModel.getProfileMode().getValue() != null)
                ? PreferenceUtil.normalizeProfileMode(
                        viewModel.getProfileMode().getValue(),
                        ProfileUtil.getPrimaryNonPersonalUserId(context))
                : PreferenceUtil.getActiveProfileMode(context);

        View dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_profile_switcher, null);
        ImageButton btnClose = dialogView.findViewById(R.id.btn_profile_switcher_close);
        LinearLayout container = dialogView.findViewById(R.id.layout_profile_options_container);
        View scrollView = dialogView.findViewById(R.id.scroll_profile_options);
        final Dialog[] dialogHolder = new Dialog[1];

        int cardBgDefault = MaterialColors.getColor(context, R.attr.glassSurface, android.graphics.Color.TRANSPARENT);
        int cardStrokeDefault = MaterialColors.getColor(context, R.attr.glassStroke, android.graphics.Color.GRAY);
        int cardBgActive = MaterialColors.getColor(context, R.attr.glassSurfaceTonal, cardBgDefault);
        int cardStrokeActive = MaterialColors.getColor(context, R.attr.glassStrokeTonal, cardStrokeDefault);
        int primaryColor = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimary, android.graphics.Color.BLUE);
        int secondaryIconColor = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, android.graphics.Color.GRAY);
        float density = context.getResources().getDisplayMetrics().density;

        LayoutInflater inflater = LayoutInflater.from(context);
        for (ProfileUtil.ProfileOption option : options) {
            View row = inflater.inflate(R.layout.item_profile_switch_option, container, false);
            MaterialCardView card = row.findViewById(R.id.card_profile_option);
            ImageView ivIcon = row.findViewById(R.id.iv_profile_option_icon);
            TextView tvTitle = row.findViewById(R.id.tv_profile_option_title);
            TextView tvActive = row.findViewById(R.id.tv_profile_option_active);
            TextView tvSubtitle = row.findViewById(R.id.tv_profile_option_subtitle);
            MaterialCheckBox cbCycle = row.findViewById(R.id.cb_profile_cycle_enabled);

            boolean isActive = (option.mode == currentActiveMode)
                    || (currentActiveMode == ProfileUtil.MODE_WORK_LEGACY && option.mode > 1
                            && option.mode == ProfileUtil.getPrimaryNonPersonalUserId(context));

            tvTitle.setText(option.label);
            tvActive.setVisibility(isActive ? View.VISIBLE : View.GONE);

            if (option.type == ProfileUtil.ProfileType.ALL) {
                ivIcon.setImageResource(R.drawable.ic_profile_switch);
                tvSubtitle.setText(R.string.profile_switcher_all_desc);
            } else if (option.type == ProfileUtil.ProfileType.PERSONAL) {
                ivIcon.setImageResource(R.drawable.ic_history);
                tvSubtitle.setText(context.getString(R.string.profile_switcher_user_desc, 0));
            } else {
                ivIcon.setImageResource(R.drawable.ic_work_bag);
                int displayUid = option.userId > 0 ? option.userId : 10;
                tvSubtitle.setText(context.getString(R.string.profile_switcher_user_desc, displayUid));
            }

            if (isActive) {
                card.setCardBackgroundColor(cardBgActive);
                card.setStrokeColor(cardStrokeActive);
                card.setStrokeWidth(Math.round(1.5f * density));
                ivIcon.setColorFilter(primaryColor);
                tvTitle.setTextColor(primaryColor);
            } else {
                card.setCardBackgroundColor(cardBgDefault);
                card.setStrokeColor(cardStrokeDefault);
                card.setStrokeWidth(Math.round(1f * density));
                ivIcon.setColorFilter(secondaryIconColor);
            }

            boolean[] suppressCheck = new boolean[]{false};
            cbCycle.setOnCheckedChangeListener(null);
            cbCycle.setChecked(enabledModes.contains(option.mode));
            cbCycle.setOnCheckedChangeListener((btn, checked) -> {
                if (suppressCheck[0]) return;
                if (checked) {
                    if (!enabledModes.contains(option.mode)) {
                        enabledModes.add(option.mode);
                    }
                } else {
                    if (enabledModes.size() <= 1 && enabledModes.contains(option.mode)) {
                        suppressCheck[0] = true;
                        cbCycle.setChecked(true);
                        suppressCheck[0] = false;
                        Toast.makeText(context, R.string.profile_switcher_min_one, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    enabledModes.remove(Integer.valueOf(option.mode));
                }
                PreferenceUtil.setEnabledProfileSwitchModes(context, enabledModes);
                if (onCycleUpdated != null) {
                    onCycleUpdated.run();
                }
            });

            row.setOnClickListener(v -> {
                if (viewModel != null) {
                    viewModel.setProfileMode(option.mode);
                } else {
                    PreferenceUtil.setActiveProfileMode(context, option.mode);
                }
                WidgetHelper.updateAllWidgets(context);
                if (onCycleUpdated != null) {
                    onCycleUpdated.run();
                }
                if (dialogHolder[0] != null) {
                    dialogHolder[0].dismiss();
                }
            });

            container.addView(row);
        }

        if (scrollView != null) {
            android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
            int dialogInnerWidth = Math.max(1, Math.round(dm.widthPixels * 0.90f) - Math.round(40f * density));
            container.measure(
                    View.MeasureSpec.makeMeasureSpec(dialogInnerWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int maxScrollHeightPx = Math.round(dm.heightPixels * 0.44f);
            if (container.getMeasuredHeight() > maxScrollHeightPx) {
                ViewGroup.LayoutParams lp = scrollView.getLayoutParams();
                lp.height = maxScrollHeightPx;
                scrollView.setLayoutParams(lp);
            }
        }

        Dialog dialog = BaseActivity.showFrostedCardDialog(context, dialogView, 0.90f);
        dialogHolder[0] = dialog;
        if (btnClose != null) {
            btnClose.setOnClickListener(v -> dialog.dismiss());
        }
    }
}
