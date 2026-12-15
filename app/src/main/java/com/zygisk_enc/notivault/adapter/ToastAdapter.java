package com.zygisk_enc.notivault.adapter;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.database.ToastEntity;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ToastAdapter extends ListAdapter<ToastEntity, ToastAdapter.ViewHolder> {

    private final SimpleDateFormat timeFormat = new SimpleDateFormat("hh:mm a", Locale.getDefault());
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("MMM dd, hh:mm a", Locale.getDefault());
    private final SimpleDateFormat datePrefixFormat = new SimpleDateFormat("MMM dd, ", Locale.getDefault());
    private boolean redactContent = false;
    private final java.util.Set<Long> revealedToastIds = new java.util.HashSet<>();

    public void setRedactContent(boolean redact) {
        if (this.redactContent != redact) {
            this.redactContent = redact;
            this.revealedToastIds.clear();
            int count = getItemCount();
            if (count > 0) {
                notifyItemRangeChanged(0, count);
            }
        }
    }

    public void clearRevealed() {
        if (!this.revealedToastIds.isEmpty()) {
            this.revealedToastIds.clear();
            int count = getItemCount();
            if (count > 0) {
                notifyItemRangeChanged(0, count);
            }
        }
    }

    public ToastAdapter() {
        super(new DiffUtil.ItemCallback<ToastEntity>() {
            @Override
            public boolean areItemsTheSame(@NonNull ToastEntity oldItem, @NonNull ToastEntity newItem) {
                return oldItem.id == newItem.id;
            }

            @Override
            public boolean areContentsTheSame(@NonNull ToastEntity oldItem, @NonNull ToastEntity newItem) {
                return oldItem.id == newItem.id
                        && oldItem.timestamp == newItem.timestamp
                        && oldItem.duplicateCount == newItem.duplicateCount
                        && java.util.Objects.equals(oldItem.packageName, newItem.packageName)
                        && java.util.Objects.equals(oldItem.appName, newItem.appName)
                        && java.util.Objects.equals(oldItem.decryptedText, newItem.decryptedText);
            }
        });
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_toast, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(getItem(position));
    }

    class ViewHolder extends RecyclerView.ViewHolder {
        private final ImageView ivAppIcon;
        private final TextView tvAppName;
        private final TextView tvWorkBadge;
        private final TextView tvPackageName;
        private final TextView tvTimestamp;
        private final TextView tvDuplicateCount;
        private final TextView tvToastText;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            ivAppIcon = itemView.findViewById(R.id.iv_app_icon);
            tvAppName = itemView.findViewById(R.id.tv_app_name);
            tvWorkBadge = itemView.findViewById(R.id.tv_work_badge);
            tvPackageName = itemView.findViewById(R.id.tv_package_name);
            tvTimestamp = itemView.findViewById(R.id.tv_timestamp);
            tvDuplicateCount = itemView.findViewById(R.id.tv_duplicate_count);
            tvToastText = itemView.findViewById(R.id.tv_toast_text);
        }

        public void bind(ToastEntity toast) {
            Context context = itemView.getContext();
            tvAppName.setText(toast.appName);
            tvPackageName.setText(toast.packageName);
            boolean isMasked = redactContent && !revealedToastIds.contains(toast.id);
            tvToastText.setText(isMasked
                    ? context.getString(R.string.redacted_body_placeholder)
                    : (toast.decryptedText != null ? toast.decryptedText : ""));
            boolean isWork = com.zygisk_enc.notivault.util.ProfileUtil.isWorkProfile(context, toast.userId);
            if (tvWorkBadge != null) {
                tvWorkBadge.setVisibility(isWork ? View.VISIBLE : View.GONE);
                if (isWork) {
                    tvWorkBadge.setText(com.zygisk_enc.notivault.util.ProfileUtil.getProfileBadgeLabel(context, toast.userId));
                }
            }

            if (toast.duplicateCount > 1) {
                tvDuplicateCount.setVisibility(View.VISIBLE);
                tvDuplicateCount.setText("x" + toast.duplicateCount);
            } else {
                tvDuplicateCount.setVisibility(View.GONE);
            }

            // Format timestamp matching system 12h/24h format (if today, show only time, if yesterday, show Yesterday + time, else show date + time)
            java.util.Calendar toastCal = java.util.Calendar.getInstance();
            toastCal.setTimeInMillis(toast.timestamp);

            java.util.Calendar today = java.util.Calendar.getInstance();
            java.util.Calendar yesterday = java.util.Calendar.getInstance();
            yesterday.add(java.util.Calendar.DAY_OF_YEAR, -1);

            String formattedTime = com.zygisk_enc.notivault.util.DateUtils.getTimeString(context, toast.timestamp);

            if (toastCal.get(java.util.Calendar.YEAR) == today.get(java.util.Calendar.YEAR) &&
                    toastCal.get(java.util.Calendar.DAY_OF_YEAR) == today.get(java.util.Calendar.DAY_OF_YEAR)) {
                tvTimestamp.setText(formattedTime);
            } else if (toastCal.get(java.util.Calendar.YEAR) == yesterday.get(java.util.Calendar.YEAR) &&
                    toastCal.get(java.util.Calendar.DAY_OF_YEAR) == yesterday.get(java.util.Calendar.DAY_OF_YEAR)) {
                tvTimestamp.setText(context.getString(R.string.time_yesterday_format, formattedTime));
            } else {
                tvTimestamp.setText(datePrefixFormat.format(new java.util.Date(toast.timestamp)) + formattedTime);
            }

            // Load and cache App Icon asynchronously using memory-safe AppIconLoader
            com.zygisk_enc.notivault.util.AppIconLoader.getInstance(context).loadInto(
                    ivAppIcon, toast.packageName, toast.userId, R.drawable.ic_code);

            itemView.setOnClickListener(v -> {
                if (redactContent && !revealedToastIds.contains(toast.id)) {
                    revealedToastIds.add(toast.id);
                    int adapterPos = getBindingAdapterPosition();
                    if (adapterPos != RecyclerView.NO_POSITION) {
                        notifyItemChanged(adapterPos);
                    }
                    return;
                }
                if (toast.decryptedText != null && !toast.decryptedText.isEmpty()) {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        android.content.ClipData clip = android.content.ClipData.newPlainText("Toast Message", toast.decryptedText);
                        cm.setPrimaryClip(clip);
                        android.widget.Toast.makeText(context, R.string.copied_to_clipboard, android.widget.Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }
    }
}
