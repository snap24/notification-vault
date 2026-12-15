package com.zygisk_enc.notivault;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.TextView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.textfield.TextInputEditText;
import com.zygisk_enc.notivault.adapter.AppFilterAdapter;
import com.zygisk_enc.notivault.database.AppDatabase;

/**
 * Full-screen app picker for filtering toast logs by recorded app.
 */
public class ToastAppFilterActivity extends BaseActivity {

    public static final String EXTRA_SELECTED_PACKAGE = "extra_selected_package";
    public static final String EXTRA_SHOW_ALL = "extra_show_all";

    private AppFilterAdapter appAdapter;
    private RecyclerView rvApps;
    private TextView tvNoApps;
    private TextInputEditText etSearch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_toast_app_filter);

        MaterialToolbar toolbar = findViewById(R.id.toolbar_toast_app_filter);
        toolbar.setNavigationOnClickListener(v -> finish());

        rvApps = findViewById(R.id.rv_apps);
        tvNoApps = findViewById(R.id.tv_no_apps);
        etSearch = findViewById(R.id.et_search_apps);
        View btnShowAll = findViewById(R.id.btn_show_all_apps);

        appAdapter = new AppFilterAdapter();
        rvApps.setLayoutManager(new LinearLayoutManager(this));
        rvApps.setAdapter(appAdapter);

        appAdapter.setOnAppClickListener(summary -> {
            Intent data = new Intent();
            data.putExtra(EXTRA_SELECTED_PACKAGE, summary.packageName);
            data.putExtra(EXTRA_SHOW_ALL, false);
            setResult(RESULT_OK, data);
            finish();
        });

        btnShowAll.setOnClickListener(v -> {
            Intent data = new Intent();
            data.putExtra(EXTRA_SHOW_ALL, true);
            setResult(RESULT_OK, data);
            finish();
        });

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                appAdapter.filter(s != null ? s.toString() : "");
                updateEmptyState();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        AppDatabase.getInstance(this).toastDao().getToastAppSummaries().observe(this, summaries -> {
            if (summaries == null || summaries.isEmpty()) {
                appAdapter.submitList(new java.util.ArrayList<>());
            } else {
                appAdapter.submitList(summaries);
                String q = etSearch.getText() != null ? etSearch.getText().toString() : "";
                if (!q.isEmpty()) {
                    appAdapter.filter(q);
                }
            }
            updateEmptyState();
        });
    }

    private void updateEmptyState() {
        boolean empty = appAdapter.getItemCount() == 0;
        if (!empty) {
            rvApps.setVisibility(View.VISIBLE);
            tvNoApps.setVisibility(View.GONE);
            return;
        }
        String query = etSearch.getText() != null ? etSearch.getText().toString().trim() : "";
        tvNoApps.setText(query.isEmpty() ? R.string.empty_apps_title : R.string.empty_search_apps);
        rvApps.setVisibility(View.GONE);
        tvNoApps.setVisibility(View.VISIBLE);
    }
}
