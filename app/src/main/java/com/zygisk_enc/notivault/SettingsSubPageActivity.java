package com.zygisk_enc.notivault;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import com.google.android.material.appbar.MaterialToolbar;
import com.zygisk_enc.notivault.fragment.SubSettingsFragment;

/**
 * Hosts dedicated Capture and Rules preference sub-pages inside the app's glass chrome.
 */
public class SettingsSubPageActivity extends BaseActivity {

    public static final String EXTRA_PAGE_TYPE = "extra_page_type";
    public static final int PAGE_CAPTURE = 0;
    public static final int PAGE_RULES = 1;

    public static void launch(Context context, int pageType) {
        if (context == null) return;
        Intent intent = new Intent(context, SettingsSubPageActivity.class);
        intent.putExtra(EXTRA_PAGE_TYPE, pageType);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings_subpage);

        int pageType = getIntent().getIntExtra(EXTRA_PAGE_TYPE, PAGE_CAPTURE);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(pageType == PAGE_RULES
                ? R.string.settings_rules_title
                : R.string.settings_capture_title);
        toolbar.setNavigationOnClickListener(v -> finish());

        if (savedInstanceState == null) {
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.fragment_container_subpage, SubSettingsFragment.newInstance(pageType))
                    .commit();
        }
    }
}
