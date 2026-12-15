package com.zygisk_enc.notivault.dialog;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.zygisk_enc.notivault.BaseActivity;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.repository.NotificationRepository;
import com.zygisk_enc.notivault.util.MultiDateCalendarLogic;
import com.zygisk_enc.notivault.view.SwipeableCalendarContainer;
import com.zygisk_enc.notivault.viewmodel.NotificationViewModel;

import java.text.DateFormatSymbols;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Frosted-glass multi-select calendar dialog supporting both log deletion and feed date filtering
 * across multiple separate or range-selected dates while locking out-of-range and empty 0-log days.
 */
public final class MultiDateDeleteDialog {

    public enum Mode {
        DELETE,
        FILTER
    }

    public interface Callbacks {
        void onDeleteSelectedDays(@NonNull List<Long> selectedDaysUtc);
        void onClearAllRequested();
    }

    public interface LoggedDatesProvider {
        void getLoggedLocalDatesBetween(
                long startTimestamp,
                long endTimestamp,
                @NonNull NotificationRepository.LoggedDatesCallback callback);
    }

    private static final int GRID_ROWS = 6;
    private static final int GRID_COLS = 7;

    private MultiDateDeleteDialog() {}

    @NonNull
    public static Dialog show(
            @NonNull Context context,
            @NonNull NotificationViewModel viewModel,
            @Nullable Long oldestTimestamp,
            @NonNull Callbacks callbacks) {
        return show(context, viewModel::getLoggedLocalDatesBetween, oldestTimestamp, callbacks);
    }

    @NonNull
    public static Dialog show(
            @NonNull Context context,
            @NonNull LoggedDatesProvider datesProvider,
            @Nullable Long oldestTimestamp,
            @NonNull Callbacks callbacks) {
        return showInternal(context, Mode.DELETE, datesProvider, oldestTimestamp, null, callbacks);
    }

    @NonNull
    public static Dialog showForFilter(
            @NonNull Context context,
            @NonNull NotificationViewModel viewModel,
            @Nullable Long oldestTimestamp,
            @Nullable Collection<Long> preselectedDaysUtc,
            @NonNull Callbacks callbacks) {
        return showForFilter(context, viewModel::getLoggedLocalDatesBetween, oldestTimestamp, preselectedDaysUtc, callbacks);
    }

    @NonNull
    public static Dialog showForFilter(
            @NonNull Context context,
            @NonNull LoggedDatesProvider datesProvider,
            @Nullable Long oldestTimestamp,
            @Nullable Collection<Long> preselectedDaysUtc,
            @NonNull Callbacks callbacks) {
        return showInternal(context, Mode.FILTER, datesProvider, oldestTimestamp, preselectedDaysUtc, callbacks);
    }

    @NonNull
    private static Dialog showInternal(
            @NonNull Context context,
            @NonNull Mode mode,
            @NonNull LoggedDatesProvider datesProvider,
            @Nullable Long oldestTimestamp,
            @Nullable Collection<Long> preselectedDaysUtc,
            @NonNull Callbacks callbacks) {
        View view = LayoutInflater.from(context).inflate(R.layout.dialog_multi_date_delete, null);
        Controller controller = new Controller(context, view, mode, datesProvider, oldestTimestamp, preselectedDaysUtc, callbacks);
        Dialog dialog = BaseActivity.showFrostedCardDialog(context, view, 0.92f);
        controller.attachDialog(dialog);
        return dialog;
    }

    private static final class Controller {
        private final Context context;
        private final Mode mode;
        private final LoggedDatesProvider datesProvider;
        private final Callbacks callbacks;
        private final Handler mainHandler = new Handler(Looper.getMainLooper());

        private final TextView tvTitle;
        private final TextView tvSubtitle;
        private final Chip chipRangeMode;
        private final MaterialButton btnResetSelection;
        private final View btnYearToggle;
        private final ImageView ivYearDropdown;
        private final ImageButton btnPrevMonth;
        private final ImageButton btnNextMonth;
        private final TextView tvMonthYear;
        private final LinearProgressIndicator progressLoading;
        private final SwipeableCalendarContainer calendarContainer;
        private final View layoutDaysPage;
        private final LinearLayout layoutCalendarGrid;
        private final ScrollView scrollYears;
        private final LinearLayout layoutYearsGrid;
        private final MaterialButton btnClearAll;
        private final MaterialButton btnCancel;
        private final MaterialButton btnDelete;

        private final TextView[] dayCells = new TextView[GRID_ROWS * GRID_COLS];
        private final int[] cellYear = new int[GRID_ROWS * GRID_COLS];
        private final int[] cellMonth = new int[GRID_ROWS * GRID_COLS];
        private final int[] cellDay = new int[GRID_ROWS * GRID_COLS];

        private final int minYear, minMonth, minDay;
        private final int maxYear, maxMonth, maxDay;
        private int displayYear, displayMonth;
        private final int firstDayOfWeek;

        private final Set<String> loggedDateKeys = new HashSet<>();
        private final Set<String> loadedMonths = new HashSet<>();
        private final Set<Long> selectedDaysUtc = new HashSet<>();
        @Nullable
        private Long rangeAnchorUtc = null;
        private boolean isYearPickerOpen = false;
        private int loadToken = 0;

        private final int colorOnSurface;
        private final int colorOnSurfaceVariant;
        private final int colorOnPrimary;
        private final int colorError;
        private final int glassSurfaceLow;
        private final int glassStroke;
        private final int colorPrimary;
        private final GradientDrawable loggedBg;
        private final GradientDrawable selectedBg;
        private final GradientDrawable rangeAnchorBg;

        @Nullable
        private Dialog dialog;

        Controller(
                @NonNull Context context,
                @NonNull View root,
                @NonNull Mode mode,
                @NonNull LoggedDatesProvider datesProvider,
                @Nullable Long oldestTimestamp,
                @Nullable Collection<Long> preselectedDaysUtc,
                @NonNull Callbacks callbacks) {
            this.context = context;
            this.mode = mode;
            this.datesProvider = datesProvider;
            this.callbacks = callbacks;

            tvTitle = root.findViewById(R.id.tv_multi_date_title);
            tvSubtitle = root.findViewById(R.id.tv_multi_date_subtitle);
            chipRangeMode = root.findViewById(R.id.chip_multi_date_range);
            btnResetSelection = root.findViewById(R.id.btn_multi_date_reset);
            btnYearToggle = root.findViewById(R.id.btn_calendar_year_toggle);
            ivYearDropdown = root.findViewById(R.id.iv_calendar_year_dropdown);
            btnPrevMonth = root.findViewById(R.id.btn_calendar_prev_month);
            btnNextMonth = root.findViewById(R.id.btn_calendar_next_month);
            tvMonthYear = root.findViewById(R.id.tv_calendar_month_year);
            progressLoading = root.findViewById(R.id.progress_calendar_loading);
            calendarContainer = root.findViewById(R.id.container_calendar_pages);
            layoutDaysPage = root.findViewById(R.id.layout_calendar_days_page);
            layoutCalendarGrid = root.findViewById(R.id.layout_calendar_grid);
            scrollYears = root.findViewById(R.id.scroll_calendar_years);
            layoutYearsGrid = root.findViewById(R.id.layout_calendar_years_grid);
            btnClearAll = root.findViewById(R.id.btn_calendar_clear_all);
            btnCancel = root.findViewById(R.id.btn_calendar_cancel);
            btnDelete = root.findViewById(R.id.btn_calendar_delete);

            colorOnSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.WHITE);
            colorOnSurfaceVariant = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.LTGRAY);
            colorOnPrimary = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnPrimary, Color.WHITE);
            colorError = MaterialColors.getColor(context, com.google.android.material.R.attr.colorError, Color.RED);
            colorPrimary = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimary, Color.CYAN);
            glassSurfaceLow = MaterialColors.getColor(context, R.attr.glassSurfaceLow, 0x22FFFFFF);
            glassStroke = MaterialColors.getColor(context, R.attr.glassStroke, 0x33FFFFFF);

            int strokePx = dp(1);
            int anchorStrokePx = dp(2);

            loggedBg = new GradientDrawable();
            loggedBg.setShape(GradientDrawable.OVAL);
            loggedBg.setColor(glassSurfaceLow);
            loggedBg.setStroke(strokePx, glassStroke);

            selectedBg = new GradientDrawable();
            selectedBg.setShape(GradientDrawable.OVAL);
            selectedBg.setColor(colorPrimary);

            rangeAnchorBg = new GradientDrawable();
            rangeAnchorBg.setShape(GradientDrawable.OVAL);
            rangeAnchorBg.setColor((colorPrimary & 0x00FFFFFF) | 0x33000000);
            rangeAnchorBg.setStroke(anchorStrokePx, colorPrimary);

            Calendar today = Calendar.getInstance();
            maxYear = today.get(Calendar.YEAR);
            maxMonth = today.get(Calendar.MONTH);
            maxDay = today.get(Calendar.DAY_OF_MONTH);

            Calendar oldest = Calendar.getInstance();
            if (oldestTimestamp != null && oldestTimestamp > 0L) {
                oldest.setTimeInMillis(oldestTimestamp);
                if (oldest.after(today)) {
                    oldest.setTimeInMillis(today.getTimeInMillis());
                }
            }
            minYear = oldest.get(Calendar.YEAR);
            minMonth = oldest.get(Calendar.MONTH);
            minDay = oldest.get(Calendar.DAY_OF_MONTH);

            displayYear = maxYear;
            displayMonth = maxMonth;
            if (preselectedDaysUtc != null && !preselectedDaysUtc.isEmpty()) {
                long latestPreselected = Long.MIN_VALUE;
                for (Long d : preselectedDaysUtc) {
                    if (d != null) {
                        selectedDaysUtc.add(d);
                        if (d > latestPreselected) latestPreselected = d;
                    }
                }
                if (latestPreselected != Long.MIN_VALUE) {
                    Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
                    utc.setTimeInMillis(latestPreselected);
                    int[] clamped = MultiDateCalendarLogic.clampMonthToBounds(
                            utc.get(Calendar.YEAR), utc.get(Calendar.MONTH),
                            minYear, minMonth, maxYear, maxMonth);
                    displayYear = clamped[0];
                    displayMonth = clamped[1];
                }
            }
            firstDayOfWeek = today.getFirstDayOfWeek();

            if (mode == Mode.FILTER) {
                tvTitle.setText(R.string.select_dates_to_show_logs);
                boolean hasInitial = !selectedDaysUtc.isEmpty();
                if (hasInitial) {
                    btnClearAll.setVisibility(View.VISIBLE);
                    btnClearAll.setText(R.string.filter_show_all_dates);
                    btnClearAll.setTextColor(colorPrimary);
                } else {
                    btnClearAll.setVisibility(View.GONE);
                }
            } else {
                tvTitle.setText(R.string.select_dates_to_delete_logs);
                btnClearAll.setVisibility(View.VISIBLE);
                btnClearAll.setText(R.string.clear_all);
                btnClearAll.setTextColor(colorError);
            }

            buildWeekdayHeaders(root.findViewById(R.id.layout_calendar_weekdays));
            buildCalendarGrid(layoutCalendarGrid);
            bindControls();
            renderMonth(0);
        }

        void attachDialog(@NonNull Dialog dialog) {
            this.dialog = dialog;
        }

        private void buildWeekdayHeaders(@NonNull LinearLayout weekdayRow) {
            String[] shortWeekdays = DateFormatSymbols.getInstance(Locale.getDefault()).getShortWeekdays();
            for (int col = 0; col < GRID_COLS; col++) {
                int calDay = ((firstDayOfWeek - 1 + col) % 7) + 1;
                String label = shortWeekdays[calDay];
                if (label.length() > 3) {
                    label = label.substring(0, 3);
                }
                TextView tv = new TextView(context);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                tv.setLayoutParams(lp);
                tv.setGravity(Gravity.CENTER);
                tv.setText(label);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                tv.setTextColor(colorOnSurfaceVariant);
                tv.setPadding(0, dp(4), 0, dp(4));
                weekdayRow.addView(tv);
            }
        }

        private void buildCalendarGrid(@NonNull LinearLayout gridContainer) {
            int cellHeight = dp(40);
            int margin = dp(2);

            for (int r = 0; r < GRID_ROWS; r++) {
                LinearLayout rowLayout = new LinearLayout(context);
                rowLayout.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                rowLayout.setOrientation(LinearLayout.HORIZONTAL);

                for (int c = 0; c < GRID_COLS; c++) {
                    final int idx = r * GRID_COLS + c;
                    android.widget.FrameLayout cellSlot = new android.widget.FrameLayout(context);
                    cellSlot.setLayoutParams(new LinearLayout.LayoutParams(
                            0, cellHeight + margin * 2, 1f));

                    TextView cell = new TextView(context);
                    android.widget.FrameLayout.LayoutParams cellLp = new android.widget.FrameLayout.LayoutParams(
                            cellHeight, cellHeight, Gravity.CENTER);
                    cell.setLayoutParams(cellLp);
                    cell.setGravity(Gravity.CENTER);
                    cell.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                    cell.setOnClickListener(v -> onDayCellTapped(idx));

                    cellSlot.addView(cell);
                    rowLayout.addView(cellSlot);
                    dayCells[idx] = cell;
                }
                gridContainer.addView(rowLayout);
            }
        }

        private void bindControls() {
            btnPrevMonth.setOnClickListener(v -> stepMonth(-1));
            btnNextMonth.setOnClickListener(v -> stepMonth(1));
            btnYearToggle.setOnClickListener(v -> setYearPickerOpen(!isYearPickerOpen));

            calendarContainer.setDragTarget(layoutCalendarGrid);
            calendarContainer.setOnHorizontalSwipeListener(new SwipeableCalendarContainer.OnHorizontalSwipeListener() {
                @Override
                public boolean canSwipeDirection(int delta) {
                    return !isYearPickerOpen && MultiDateDeleteDialog.Controller.this.canStepMonth(delta);
                }

                @Override
                public void onSwipeMonth(int delta) {
                    if (!isYearPickerOpen) {
                        stepMonth(delta);
                    }
                }
            });

            updateRangeChipAppearance(chipRangeMode.isChecked());

            chipRangeMode.setOnCheckedChangeListener((buttonView, isChecked) -> {
                rangeAnchorUtc = null;
                updateRangeChipAppearance(isChecked);
                refreshCellsVisualState();
                updateSelectionSummaryUi();
            });

            btnResetSelection.setOnClickListener(v -> {
                selectedDaysUtc.clear();
                rangeAnchorUtc = null;
                refreshCellsVisualState();
                updateSelectionSummaryUi();
            });

            btnCancel.setOnClickListener(v -> {
                if (dialog != null) dialog.dismiss();
            });

            btnClearAll.setOnClickListener(v -> {
                if (dialog != null) dialog.dismiss();
                callbacks.onClearAllRequested();
            });

            btnDelete.setOnClickListener(v -> {
                if (selectedDaysUtc.isEmpty()) return;
                List<Long> sorted = new ArrayList<>(selectedDaysUtc);
                Collections.sort(sorted);
                if (dialog != null) dialog.dismiss();
                callbacks.onDeleteSelectedDays(sorted);
            });
        }

        private void updateRangeChipAppearance(boolean isChecked) {
            chipRangeMode.setCheckedIconVisible(false);
            if (isChecked) {
                chipRangeMode.setChipBackgroundColor(ColorStateList.valueOf(colorPrimary));
                chipRangeMode.setChipStrokeColor(ColorStateList.valueOf(colorPrimary));
                chipRangeMode.setTextColor(colorOnPrimary);
                chipRangeMode.setTypeface(null, Typeface.BOLD);
            } else {
                chipRangeMode.setChipBackgroundColor(ColorStateList.valueOf(glassSurfaceLow));
                chipRangeMode.setChipStrokeColor(ColorStateList.valueOf(glassStroke));
                chipRangeMode.setTextColor(colorOnSurfaceVariant);
                chipRangeMode.setTypeface(null, Typeface.NORMAL);
            }
        }

        private void setYearPickerOpen(boolean open) {
            if (isYearPickerOpen == open) return;
            isYearPickerOpen = open;
            calendarContainer.setSwipeEnabled(!open);
            ivYearDropdown.animate().cancel();
            ivYearDropdown.animate().rotation(open ? 180f : 0f).setDuration(180).start();

            if (open) {
                populateYearsGrid();
                layoutDaysPage.setVisibility(View.GONE);
                scrollYears.setVisibility(View.VISIBLE);
                updateMonthArrowsState();
            } else {
                scrollYears.setVisibility(View.GONE);
                layoutDaysPage.setVisibility(View.VISIBLE);
                updateMonthArrowsState();
            }
        }

        private void populateYearsGrid() {
            layoutYearsGrid.removeAllViews();
            final int cols = 3;
            LinearLayout currentRow = null;
            int totalYears = Math.max(1, maxYear - minYear + 1);
            int padCount = (cols - (totalYears % cols)) % cols;

            for (int y = minYear; y <= maxYear; y++) {
                int idx = y - minYear;
                if (idx % cols == 0) {
                    currentRow = new LinearLayout(context);
                    currentRow.setLayoutParams(new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    currentRow.setOrientation(LinearLayout.HORIZONTAL);
                    layoutYearsGrid.addView(currentRow);
                }

                final int chosenYear = y;
                boolean isCurrent = (y == displayYear);
                TextView pill = new TextView(context);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
                lp.setMargins(dp(4), dp(4), dp(4), dp(4));
                pill.setLayoutParams(lp);
                pill.setGravity(Gravity.CENTER);
                pill.setText(String.valueOf(y));
                pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                pill.setTypeface(null, isCurrent ? Typeface.BOLD : Typeface.NORMAL);
                pill.setTextColor(isCurrent ? colorOnPrimary : colorOnSurface);

                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(21));
                if (isCurrent) {
                    bg.setColor(colorPrimary);
                } else {
                    bg.setColor(glassSurfaceLow);
                    bg.setStroke(dp(1), glassStroke);
                }
                pill.setBackground(bg);
                pill.setOnClickListener(v -> {
                    int[] clamped = MultiDateCalendarLogic.clampMonthToBounds(
                            chosenYear, displayMonth, minYear, minMonth, maxYear, maxMonth);
                    int oldYm = displayYear * 12 + displayMonth;
                    int newYm = clamped[0] * 12 + clamped[1];
                    displayYear = clamped[0];
                    displayMonth = clamped[1];
                    setYearPickerOpen(false);
                    renderMonth(Integer.compare(newYm, oldYm));
                });
                currentRow.addView(pill);
            }

            if (currentRow != null) {
                for (int p = 0; p < padCount; p++) {
                    View spacer = new View(context);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
                    lp.setMargins(dp(4), dp(4), dp(4), dp(4));
                    spacer.setLayoutParams(lp);
                    currentRow.addView(spacer);
                }
            }
        }

        private boolean canStepMonth(int delta) {
            Calendar cal = Calendar.getInstance();
            cal.set(displayYear, displayMonth, 1);
            cal.add(Calendar.MONTH, delta);
            int ny = cal.get(Calendar.YEAR);
            int nm = cal.get(Calendar.MONTH);
            return MultiDateCalendarLogic.compareYearMonth(ny, nm, minYear, minMonth) >= 0
                    && MultiDateCalendarLogic.compareYearMonth(ny, nm, maxYear, maxMonth) <= 0;
        }

        private void stepMonth(int delta) {
            if (isYearPickerOpen) return;
            Calendar cal = Calendar.getInstance();
            cal.set(displayYear, displayMonth, 1);
            cal.add(Calendar.MONTH, delta);
            int ny = cal.get(Calendar.YEAR);
            int nm = cal.get(Calendar.MONTH);
            if (MultiDateCalendarLogic.compareYearMonth(ny, nm, minYear, minMonth) < 0
                    || MultiDateCalendarLogic.compareYearMonth(ny, nm, maxYear, maxMonth) > 0) {
                return;
            }
            displayYear = ny;
            displayMonth = nm;
            renderMonth(delta);
        }

        private void updateMonthArrowsState() {
            boolean canGoPrev = !isYearPickerOpen
                    && MultiDateCalendarLogic.compareYearMonth(displayYear, displayMonth, minYear, minMonth) > 0;
            boolean canGoNext = !isYearPickerOpen
                    && MultiDateCalendarLogic.compareYearMonth(displayYear, displayMonth, maxYear, maxMonth) < 0;
            btnPrevMonth.setEnabled(canGoPrev);
            btnPrevMonth.setAlpha(canGoPrev ? 1f : 0.3f);
            btnNextMonth.setEnabled(canGoNext);
            btnNextMonth.setAlpha(canGoNext ? 1f : 0.3f);
        }

        private void renderMonth(int slideDirection) {
            Calendar monthCal = Calendar.getInstance();
            monthCal.set(displayYear, displayMonth, 1, 0, 0, 0);
            monthCal.set(Calendar.MILLISECOND, 0);

            SimpleDateFormat monthFmt = new SimpleDateFormat("MMMM yyyy", Locale.getDefault());
            tvMonthYear.setText(monthFmt.format(monthCal.getTime()));
            updateMonthArrowsState();

            int daysInMonth = monthCal.getActualMaximum(Calendar.DAY_OF_MONTH);
            int firstDow = monthCal.get(Calendar.DAY_OF_WEEK);
            int leadingEmpty = (firstDow - firstDayOfWeek + 7) % 7;

            for (int i = 0; i < dayCells.length; i++) {
                int dayNum = i - leadingEmpty + 1;
                if (dayNum < 1 || dayNum > daysInMonth) {
                    cellYear[i] = -1;
                    cellMonth[i] = -1;
                    cellDay[i] = -1;
                } else {
                    cellYear[i] = displayYear;
                    cellMonth[i] = displayMonth;
                    cellDay[i] = dayNum;
                }
            }

            refreshCellsVisualState();
            updateSelectionSummaryUi();
            animateMonthSlide(slideDirection);
            loadLoggedDaysForMonth(displayYear, displayMonth);
        }

        private void animateMonthSlide(int slideDirection) {
            layoutCalendarGrid.animate().cancel();
            if (slideDirection == 0) {
                layoutCalendarGrid.setTranslationX(0f);
                layoutCalendarGrid.setAlpha(1f);
                return;
            }
            int width = calendarContainer.getWidth();
            float shift = width > 0 ? width * 0.28f : dp(84);
            layoutCalendarGrid.setTranslationX(slideDirection > 0 ? shift : -shift);
            layoutCalendarGrid.setAlpha(0.25f);
            layoutCalendarGrid.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(150)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        }

        private void loadLoggedDaysForMonth(int year, int monthZeroBased) {
            String monthKey = String.format(Locale.US, "%04d-%02d", year, monthZeroBased + 1);
            if (loadedMonths.contains(monthKey)) {
                progressLoading.setVisibility(View.INVISIBLE);
                return;
            }

            final int token = ++loadToken;
            progressLoading.setVisibility(View.VISIBLE);
            long[] bounds = MultiDateCalendarLogic.getLocalMonthBounds(year, monthZeroBased);
            datesProvider.getLoggedLocalDatesBetween(bounds[0], bounds[1], logged -> mainHandler.post(() -> {
                if (dialog == null || !dialog.isShowing()) return;
                if (logged != null) {
                    loggedDateKeys.addAll(logged);
                }
                loadedMonths.add(monthKey);
                if (token == loadToken) {
                    progressLoading.setVisibility(View.INVISIBLE);
                    refreshCellsVisualState();
                }
            }));
        }

        private void refreshCellsVisualState() {
            for (int i = 0; i < dayCells.length; i++) {
                TextView cell = dayCells[i];
                int y = cellYear[i];
                int m = cellMonth[i];
                int d = cellDay[i];
                if (y < 0) {
                    cell.setVisibility(View.INVISIBLE);
                    cell.setEnabled(false);
                    cell.setClickable(false);
                    continue;
                }

                cell.setVisibility(View.VISIBLE);
                cell.setText(String.valueOf(d));

                boolean selectable = MultiDateCalendarLogic.isDaySelectable(
                        y, m, d, minYear, minMonth, minDay, maxYear, maxMonth, maxDay, loggedDateKeys);

                if (!selectable) {
                    cell.setEnabled(false);
                    cell.setClickable(false);
                    cell.setBackground(null);
                    cell.setTypeface(null, Typeface.NORMAL);
                    cell.setTextColor(colorOnSurfaceVariant);
                    cell.setAlpha(0.28f);
                    continue;
                }

                long dayUtc = MultiDateCalendarLogic.toUtcMidnightMillis(y, m, d);
                boolean isAnchor = rangeAnchorUtc != null && rangeAnchorUtc == dayUtc;
                boolean isSelected = selectedDaysUtc.contains(dayUtc);

                cell.setEnabled(true);
                cell.setClickable(true);
                cell.setAlpha(1f);

                if (isSelected && !isAnchor) {
                    cell.setBackground(selectedBg);
                    cell.setTypeface(null, Typeface.BOLD);
                    cell.setTextColor(colorOnPrimary);
                } else if (isAnchor) {
                    cell.setBackground(rangeAnchorBg);
                    cell.setTypeface(null, Typeface.BOLD);
                    cell.setTextColor(colorOnSurface);
                } else {
                    cell.setBackground(loggedBg);
                    cell.setTypeface(null, Typeface.BOLD);
                    cell.setTextColor(colorOnSurface);
                }
            }
        }

        private void onDayCellTapped(int index) {
            int y = cellYear[index];
            int m = cellMonth[index];
            int d = cellDay[index];
            if (y < 0) return;

            if (!MultiDateCalendarLogic.isDaySelectable(
                    y, m, d, minYear, minMonth, minDay, maxYear, maxMonth, maxDay, loggedDateKeys)) {
                return;
            }

            long dayUtc = MultiDateCalendarLogic.toUtcMidnightMillis(y, m, d);
            if (chipRangeMode.isChecked()) {
                handleRangeTap(dayUtc);
            } else {
                if (selectedDaysUtc.contains(dayUtc)) {
                    selectedDaysUtc.remove(dayUtc);
                } else {
                    selectedDaysUtc.add(dayUtc);
                }
                refreshCellsVisualState();
                updateSelectionSummaryUi();
            }
        }

        private void handleRangeTap(long dayUtc) {
            if (rangeAnchorUtc == null) {
                rangeAnchorUtc = dayUtc;
                selectedDaysUtc.add(dayUtc);
                refreshCellsVisualState();
                updateSelectionSummaryUi();
                return;
            }

            final long anchorUtc = rangeAnchorUtc;
            rangeAnchorUtc = null;
            long startUtc = Math.min(anchorUtc, dayUtc);
            long endUtc = Math.max(anchorUtc, dayUtc);

            // Ensure any intermediate unvisited months inside the chosen range have their logged dates loaded
            long[] startBounds = MultiDateCalendarLogic.utcDayToLocalBounds(startUtc);
            long[] endBounds = MultiDateCalendarLogic.utcDayToLocalBounds(endUtc);

            final int token = ++loadToken;
            progressLoading.setVisibility(View.VISIBLE);
            datesProvider.getLoggedLocalDatesBetween(startBounds[0], endBounds[1], logged -> mainHandler.post(() -> {
                if (dialog == null || !dialog.isShowing()) return;
                if (logged != null) {
                    loggedDateKeys.addAll(logged);
                }
                List<Long> inRange = MultiDateCalendarLogic.collectSelectableLoggedDaysInRange(
                        startUtc, endUtc,
                        minYear, minMonth, minDay,
                        maxYear, maxMonth, maxDay,
                        loggedDateKeys);
                selectedDaysUtc.addAll(inRange);
                if (token == loadToken) {
                    progressLoading.setVisibility(View.INVISIBLE);
                }
                refreshCellsVisualState();
                updateSelectionSummaryUi();
            }));
        }

        private void updateSelectionSummaryUi() {
            int count = selectedDaysUtc.size();
            boolean hasSelection = count > 0;
            btnResetSelection.setVisibility(hasSelection ? View.VISIBLE : View.GONE);
            btnDelete.setEnabled(hasSelection);
            btnDelete.setAlpha(hasSelection ? 1f : 0.4f);

            if (rangeAnchorUtc != null) {
                SimpleDateFormat anchorFmt = new SimpleDateFormat("MMM d", Locale.getDefault());
                anchorFmt.setTimeZone(TimeZone.getTimeZone("UTC"));
                String startLabel = anchorFmt.format(new Date(rangeAnchorUtc));
                tvSubtitle.setText(context.getString(R.string.multi_date_range_pick_end, startLabel));
            } else if (!hasSelection) {
                tvSubtitle.setText(mode == Mode.FILTER
                        ? R.string.multi_date_filter_subtitle_hint
                        : R.string.multi_date_subtitle_hint);
            } else if (count == 1) {
                String summary = MultiDateCalendarLogic.formatSelectedDatesSummary(selectedDaysUtc, Locale.getDefault());
                tvSubtitle.setText(context.getString(R.string.multi_date_selected_single, summary));
            } else {
                String summary = MultiDateCalendarLogic.formatSelectedDatesSummary(selectedDaysUtc, Locale.getDefault());
                tvSubtitle.setText(context.getString(R.string.multi_date_selected_count, count, summary));
            }

            if (mode == Mode.FILTER) {
                btnDelete.setText(hasSelection
                        ? context.getString(R.string.multi_date_show_count, count)
                        : context.getString(R.string.multi_date_show_action));
                btnDelete.setTextColor(colorPrimary);
            } else {
                btnDelete.setText(hasSelection
                        ? context.getString(R.string.multi_date_clear_count, count)
                        : context.getString(R.string.clear));
                btnDelete.setTextColor(colorError);
            }
        }

        private int dp(int dp) {
            return Math.round(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, dp, context.getResources().getDisplayMetrics()));
        }
    }
}
