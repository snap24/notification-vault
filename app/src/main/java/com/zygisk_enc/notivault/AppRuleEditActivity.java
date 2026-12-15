package com.zygisk_enc.notivault;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.AppRuleEntity;
import com.zygisk_enc.notivault.util.AppExecutor;

public class AppRuleEditActivity extends BaseActivity {

    public static final String EXTRA_PACKAGE_NAME = "extra_package_name";
    public static final String EXTRA_APP_NAME = "extra_app_name";
    public static final String EXTRA_USER_ID = "extra_user_id";
    public static final String EXTRA_PREFILL_BLOCK_TOKEN = "extra_prefill_block_token";

    private String packageName;
    private String appName;
    private String prefillBlockToken;

    private MaterialSwitch switchDisableCapture;
    private MaterialSwitch switchEnableRule;
    private MaterialCardView cardCustomFilter;
    private MaterialButton btnDeleteRule;
    private TextInputLayout tilBlockKeywords;
    private TextInputEditText tietBlockKeywords;
    private TextInputLayout tilAllowKeywords;
    private TextInputEditText tietAllowKeywords;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_app_rule_edit);

        packageName = getIntent().getStringExtra(EXTRA_PACKAGE_NAME);
        appName = getIntent().getStringExtra(EXTRA_APP_NAME);
        prefillBlockToken = getIntent().getStringExtra(EXTRA_PREFILL_BLOCK_TOKEN);

        if (packageName == null || packageName.isEmpty()) {
            finish();
            return;
        }

        MaterialToolbar toolbar = findViewById(R.id.toolbar_edit_rule);
        toolbar.setTitle(appName != null ? getString(R.string.rule_title_format, appName) : getString(R.string.edit_rule_title));
        toolbar.setNavigationOnClickListener(v -> finish());

        ImageView ivIcon = findViewById(R.id.iv_app_icon);
        TextView tvAppName = findViewById(R.id.tv_app_name);
        TextView tvPackageName = findViewById(R.id.tv_package_name);

        tvAppName.setText(appName != null ? appName : packageName);
        tvPackageName.setText(packageName);

        int userId = getIntent().getIntExtra(EXTRA_USER_ID, 0);
        com.zygisk_enc.notivault.util.AppIconLoader.getInstance(this).loadInto(
                ivIcon, packageName, userId, R.drawable.ic_code);
        if (appName == null || appName.isEmpty()) {
            try {
                PackageManager pm = getPackageManager();
                ApplicationInfo info = pm.getApplicationInfo(packageName, 0);
                appName = pm.getApplicationLabel(info).toString();
                tvAppName.setText(appName);
                toolbar.setTitle(getString(R.string.rule_title_format, appName));
            } catch (Exception ignored) {}
        }

        switchDisableCapture = findViewById(R.id.switch_disable_capture);
        switchEnableRule = findViewById(R.id.switch_enable_rule);
        cardCustomFilter = findViewById(R.id.card_custom_filter);
        tilBlockKeywords = findViewById(R.id.til_block_keywords);
        tietBlockKeywords = findViewById(R.id.tiet_block_keywords);
        tilAllowKeywords = findViewById(R.id.til_allow_keywords);
        tietAllowKeywords = findViewById(R.id.tiet_allow_keywords);

        MaterialButton btnSave = findViewById(R.id.btn_save_rule);
        btnDeleteRule = findViewById(R.id.btn_delete_rule);

        switchDisableCapture.setOnCheckedChangeListener((buttonView, isChecked) -> updateControls());
        switchEnableRule.setOnCheckedChangeListener((buttonView, isChecked) -> updateControls());
        com.zygisk_enc.notivault.util.RuleDialogHelper.bindMetadataFilterChips(
                findViewById(android.R.id.content), tietBlockKeywords, tietAllowKeywords);

        loadExistingRule();

        btnSave.setOnClickListener(v -> saveRule());
        btnDeleteRule.setOnClickListener(v -> deleteRule());
    }

    private void updateControls() {
        boolean captureDisabled = switchDisableCapture.isChecked();
        boolean filtersEnabled = !captureDisabled && switchEnableRule.isChecked();

        switchEnableRule.setEnabled(!captureDisabled);
        cardCustomFilter.setAlpha(captureDisabled ? 0.4f : 1f);
        btnDeleteRule.setEnabled(true);
        btnDeleteRule.setAlpha(1f);
        tilBlockKeywords.setEnabled(filtersEnabled);
        tietBlockKeywords.setEnabled(filtersEnabled);
        tilAllowKeywords.setEnabled(filtersEnabled);
        tietAllowKeywords.setEnabled(filtersEnabled);
        com.zygisk_enc.notivault.util.RuleDialogHelper.setMetadataFilterChipsEnabled(
                findViewById(android.R.id.content), filtersEnabled);
    }

    private void loadExistingRule() {
        AppExecutor.execute(() -> {
            AppDatabase db = AppDatabase.getInstance(this);
            AppRuleEntity existingRule = db.appRuleDao().getRuleSync(packageName);

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (existingRule != null) {
                    switchDisableCapture.setChecked(existingRule.blockAll);
                    switchEnableRule.setChecked(existingRule.isRuleEnabled);
                    tietBlockKeywords.setText(existingRule.blockKeywords);
                    tietAllowKeywords.setText(existingRule.allowKeywords);
                } else {
                    switchDisableCapture.setChecked(false);
                    switchEnableRule.setChecked(false);
                    tietBlockKeywords.setText("");
                    tietAllowKeywords.setText("");
                }
                if (prefillBlockToken != null && !prefillBlockToken.trim().isEmpty()) {
                    if (!switchDisableCapture.isChecked()) {
                        switchEnableRule.setChecked(true);
                    }
                    String existingText = tietBlockKeywords.getText() != null
                            ? tietBlockKeywords.getText().toString() : "";
                    boolean alreadyExists = false;
                    String trimmedPrefill = prefillBlockToken.trim();
                    for (String part : existingText.split(",")) {
                        if (trimmedPrefill.equalsIgnoreCase(part.trim())) {
                            alreadyExists = true;
                            break;
                        }
                    }
                    if (!alreadyExists) {
                        String updated = com.zygisk_enc.notivault.util.AppRuleDecision.appendRuleToken(
                                existingText, trimmedPrefill);
                        tietBlockKeywords.setText(updated);
                    }
                    if (tietBlockKeywords.getText() != null) {
                        tietBlockKeywords.setSelection(tietBlockKeywords.getText().length());
                    }
                }
                updateControls();
            });
        });
    }

    private void saveRule() {
        boolean captureDisabled = switchDisableCapture.isChecked();
        boolean isRuleEnabled = switchEnableRule.isChecked();
        String blockKeywords = tietBlockKeywords.getText() != null ? tietBlockKeywords.getText().toString().trim() : "";
        String allowKeywords = tietAllowKeywords.getText() != null ? tietAllowKeywords.getText().toString().trim() : "";

        AppExecutor.execute(() -> {
            AppDatabase db = AppDatabase.getInstance(this);
            boolean blockAll = captureDisabled;

            AppRuleEntity newRule = new AppRuleEntity(packageName, appName, blockAll, blockKeywords, allowKeywords, isRuleEnabled);
            db.appRuleDao().insert(newRule);

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, R.string.rule_saved, Toast.LENGTH_SHORT).show();
                setResult(RESULT_OK);
                finish();
            });
        });
    }

    private void deleteRule() {
        AppExecutor.execute(() -> {
            AppDatabase db = AppDatabase.getInstance(this);
            db.appRuleDao().deleteByPackage(packageName);

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, R.string.rule_deleted, Toast.LENGTH_SHORT).show();
                setResult(RESULT_OK);
                finish();
            });
        });
    }
}
