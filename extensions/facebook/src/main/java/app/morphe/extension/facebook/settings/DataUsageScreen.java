/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.preference.Preference;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

import app.morphe.extension.facebook.media.DataBudgetTracker;
import app.morphe.extension.facebook.media.DataBudgetTracker.DayUsage;
import app.morphe.extension.facebook.settings.SettingsRows.Row;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.ToastText;
import app.morphe.extension.shared.Utils;

/**
 * Shows Facebook's daily data usage for today and every day back to last month (31 days), with
 * Mobile Data vs Wi-Fi filtering, horizontal bar chart, totals, average, and a zero-battery note.
 *
 * <p>Opened from Facebook's Menu tab ({@code MenuSettingsRow}), the Hushfacebook settings header
 * badge ({@code SettingsHeader}), or the Data Saver &amp; Focus settings page.
 */
@SuppressWarnings("deprecation")
public final class DataUsageScreen {
    static final String ROW_KEY = "action_data_usage_30d";

    private enum Filter { ALL, MOBILE, WIFI }

    private DataUsageScreen() {
    }

    /** True when the Menu row should appear alongside Hushfacebook settings. */
    public static boolean menuRowWanted() {
        try {
            return Utils.settingsReady() && Settings.DATA_USAGE_MENU_ROW.get();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Compact label used inside Facebook's Menu row. */
    public static String menuRowTitle(Context context) {
        String today = DataBudgetTracker.formatBytes(DataBudgetTracker.todayTotalBytes());
        return L10n.f(context, "Data usage (%1$s)", L10n.isolate(today));
    }

    /** Opens the 31-day usage dialog straight over a Facebook screen (Menu or Settings header). */
    public static boolean openOver(@Nullable Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return false;
        try {
            ScreenColors colors = ScreenColors.forScreen(activity);
            if (colors == null) colors = ScreenColors.black();
            Context themed = new ContextThemeWrapper(activity, colors.theme());
            showDialog(themed, colors);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static Preference row(HushfacebookPreferenceFragment page, Context context) {
        Row row = new Row(context);
        row.setKey(ROW_KEY);
        row.setPersistent(false);
        row.setTitle(L10n.t("Daily data usage (last 30 days)"));
        String today = DataBudgetTracker.formatBytes(DataBudgetTracker.todayTotalBytes());
        row.setSummary(L10n.f("Today: %1$s. Tap to see every day back to last month.", L10n.isolate(today)));
        row.setOnPreferenceClickListener(ignored -> {
            Activity activity = page.getActivity();
            Context ui = activity != null ? activity : context;
            showDialog(ui, ScreenColors.current());
            return true;
        });
        return row;
    }

    static void refreshRow(@Nullable Preference row) {
        if (row == null) return;
        String today = DataBudgetTracker.formatBytes(DataBudgetTracker.todayTotalBytes());
        row.setSummary(L10n.f("Today: %1$s. Tap to see every day back to last month.", L10n.isolate(today)));
    }

    private static void showDialog(Context context, ScreenColors colors) {
        @SuppressWarnings("unchecked")
        List<DayUsage>[] daysRef = new List[]{DataBudgetTracker.history(DataBudgetTracker.HISTORY_DAYS)};
        Filter[] activeFilter = {Filter.ALL};

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(context, 16);
        root.setPadding(pad, dp(context, 10), pad, dp(context, 6));

        // Summary header container (rebuilt on filter tap or refresh).
        LinearLayout summaryBox = new LinearLayout(context);
        summaryBox.setOrientation(LinearLayout.VERTICAL);
        summaryBox.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        GradientDrawable summaryBg = new GradientDrawable();
        summaryBg.setColor(blendSurface(colors));
        summaryBg.setCornerRadius(dp(context, 12));
        summaryBox.setBackground(summaryBg);
        root.addView(summaryBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Filter chips: All / Mobile / Wi-Fi.
        LinearLayout chips = new LinearLayout(context);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams chipsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipsLp.topMargin = dp(context, 10);
        chipsLp.bottomMargin = dp(context, 8);
        root.addView(chips, chipsLp);

        TextView chipAll = chip(context, L10n.t("All"));
        TextView chipMobile = chip(context, L10n.t("Mobile data"));
        TextView chipWifi = chip(context, L10n.t("Wi-Fi"));
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        chipLp.setMarginEnd(dp(context, 6));
        chips.addView(chipAll, new LinearLayout.LayoutParams(chipLp));
        chips.addView(chipMobile, new LinearLayout.LayoutParams(chipLp));
        chips.addView(chipWifi, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Scrollable 31-day list container.
        ScrollView scroll = new ScrollView(context);
        LinearLayout listBox = new LinearLayout(context);
        listBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listBox);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 340));
        root.addView(scroll, scrollLp);

        Runnable render = () -> {
            styleChip(context, chipAll, activeFilter[0] == Filter.ALL, colors);
            styleChip(context, chipMobile, activeFilter[0] == Filter.MOBILE, colors);
            styleChip(context, chipWifi, activeFilter[0] == Filter.WIFI, colors);
            renderSummary(context, summaryBox, daysRef[0], activeFilter[0], colors);
            renderDays(context, listBox, daysRef[0], activeFilter[0], colors);
        };
        chipAll.setOnClickListener(v -> { activeFilter[0] = Filter.ALL; render.run(); });
        chipMobile.setOnClickListener(v -> { activeFilter[0] = Filter.MOBILE; render.run(); });
        chipWifi.setOnClickListener(v -> { activeFilter[0] = Filter.WIFI; render.run(); });
        render.run();

        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(L10n.t("Facebook data usage"))
                .setView(root)
                .setPositiveButton(L10n.t("OK"), null)
                .setNeutralButton(L10n.t("Refresh"), null)
                .setNegativeButton(L10n.t("Reset history"), (d, w) -> new AlertDialog.Builder(context)
                        .setTitle(L10n.t("Reset history"))
                        .setMessage(L10n.t("Clear all saved daily data usage records for the past month?"))
                        .setPositiveButton(L10n.t("Clear"), (d2, w2) -> {
                            DataBudgetTracker.resetAllHistory();
                            ToastText.show(context, L10n.t("Usage history cleared."), Toast.LENGTH_SHORT);
                        })
                        .setNegativeButton(L10n.t("Cancel"), null)
                        .show())
                .create();
        dialog.show();
        android.widget.Button refreshBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (refreshBtn != null) {
            refreshBtn.setOnClickListener(v -> {
                daysRef[0] = DataBudgetTracker.history(DataBudgetTracker.HISTORY_DAYS);
                render.run();
                ToastText.show(context, L10n.t("Refreshed."), Toast.LENGTH_SHORT);
            });
        }
    }

    private static void renderSummary(Context context, LinearLayout box, List<DayUsage> days,
                                      Filter filter, ScreenColors colors) {
        box.removeAllViews();
        long todayVal = valueOf(days.get(0), filter);
        long weekVal = sum(days, 7, filter);
        long monthVal = sum(days, days.size(), filter);
        long avgVal = days.isEmpty() ? 0L : monthVal / days.size();

        TextView headline = new TextView(context);
        headline.setText(L10n.f("Today: %1$s", L10n.isolate(DataBudgetTracker.formatBytes(todayVal))));
        headline.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        headline.setTypeface(Typeface.DEFAULT_BOLD);
        headline.setTextColor(colors.heading);
        headline.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        box.addView(headline);

        if (filter == Filter.ALL && !days.isEmpty()) {
            DayUsage t = days.get(0);
            TextView split = new TextView(context);
            split.setText(L10n.f("Mobile: %1$s  ·  Wi-Fi: %2$s",
                    L10n.isolate(DataBudgetTracker.formatBytes(t.mobileBytes)),
                    L10n.isolate(DataBudgetTracker.formatBytes(t.wifiBytes))));
            split.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            split.setTextColor(colors.summary);
            split.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            split.setPadding(0, dp(context, 2), 0, 0);
            box.addView(split);
        }

        TextView totals = new TextView(context);
        totals.setText(L10n.f("Last 7 days: %1$s  ·  Past month: %2$s",
                L10n.isolate(DataBudgetTracker.formatBytes(weekVal)),
                L10n.isolate(DataBudgetTracker.formatBytes(monthVal))));
        totals.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        totals.setTextColor(colors.title);
        totals.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        totals.setPadding(0, dp(context, 6), 0, 0);
        box.addView(totals);

        TextView avg = new TextView(context);
        avg.setText(L10n.f("Daily average: %1$s", L10n.isolate(DataBudgetTracker.formatBytes(avgVal))));
        avg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        avg.setTextColor(colors.summary);
        avg.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        avg.setPadding(0, dp(context, 2), 0, 0);
        box.addView(avg);

        TextView battery = new TextView(context);
        battery.setText(L10n.t("Zero-battery method: reads Android's built-in counter only on open, close, and when viewed."));
        battery.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        battery.setTextColor(colors.summary);
        battery.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        battery.setPadding(0, dp(context, 5), 0, 0);
        box.addView(battery);

        if (!DataBudgetTracker.isCounterSupported()) {
            TextView unsupported = new TextView(context);
            unsupported.setText(L10n.t("This device does not expose Android's app data counter."));
            unsupported.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            unsupported.setTextColor(colors.heading);
            unsupported.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            unsupported.setPadding(0, dp(context, 4), 0, 0);
            box.addView(unsupported);
        }
    }

    private static void renderDays(Context context, LinearLayout box, List<DayUsage> days,
                                   Filter filter, ScreenColors colors) {
        box.removeAllViews();
        long peak = 1L;
        for (DayUsage d : days) {
            peak = Math.max(peak, valueOf(d, filter));
        }
        int barColor = filter == Filter.MOBILE ? Color.rgb(245, 158, 11)
                : filter == Filter.WIFI ? Color.rgb(59, 130, 246)
                : Color.rgb(16, 185, 129);
        int trackColor = isDark(colors.background) ? Color.argb(40, 255, 255, 255) : Color.argb(26, 0, 0, 0);

        for (int i = 0; i < days.size(); i++) {
            DayUsage d = days.get(i);
            long val = valueOf(d, filter);

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(context, 2), dp(context, 7), dp(context, 2), dp(context, 7));

            LinearLayout top = new LinearLayout(context);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            TextView label = new TextView(context);
            label.setText(dayLabel(i, d.dayKey));
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            label.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            label.setTextColor(i == 0 ? colors.heading : colors.title);
            label.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            top.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView amount = new TextView(context);
            amount.setText(L10n.isolate(DataBudgetTracker.formatBytes(val)));
            amount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            amount.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.MONOSPACE);
            amount.setTextColor(val > 0 ? colors.title : colors.summary);
            top.addView(amount);
            row.addView(top);

            // Simple proportional horizontal bar.
            LinearLayout track = new LinearLayout(context);
            track.setOrientation(LinearLayout.HORIZONTAL);
            GradientDrawable trackBg = new GradientDrawable();
            trackBg.setColor(trackColor);
            trackBg.setCornerRadius(dp(context, 4));
            track.setBackground(trackBg);
            LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 6));
            trackLp.topMargin = dp(context, 4);

            float weight = val > 0 ? Math.max(0.02f, (float) val / (float) peak) : 0f;
            if (weight > 0f) {
                View fill = new View(context);
                GradientDrawable fillBg = new GradientDrawable();
                fillBg.setColor(barColor);
                fillBg.setCornerRadius(dp(context, 4));
                fill.setBackground(fillBg);
                track.addView(fill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight));
                if (weight < 1f) {
                    View empty = new View(context);
                    track.addView(empty, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f - weight));
                }
            }
            row.addView(track, trackLp);

            if (val > 0 && filter == Filter.ALL) {
                TextView detail = new TextView(context);
                detail.setText(L10n.f("Down: %1$s · Up: %2$s · Mobile: %3$s · Wi-Fi: %4$s",
                        L10n.isolate(DataBudgetTracker.formatBytes(d.rxBytes)),
                        L10n.isolate(DataBudgetTracker.formatBytes(d.txBytes)),
                        L10n.isolate(DataBudgetTracker.formatBytes(d.mobileBytes)),
                        L10n.isolate(DataBudgetTracker.formatBytes(d.wifiBytes))));
                detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                detail.setTextColor(colors.summary);
                detail.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                detail.setPadding(0, dp(context, 2), 0, 0);
                row.addView(detail);
            }
            box.addView(row);

            if (i < days.size() - 1) {
                View divider = new View(context);
                divider.setBackgroundColor(trackColor);
                box.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            }
        }
    }

    static String buildTextReport(List<DayUsage> days) {
        StringBuilder out = new StringBuilder();
        out.append(L10n.t("Facebook data usage")).append('\n');
        out.append(L10n.f("Last 7 days: %1$s  ·  Past month: %2$s",
                DataBudgetTracker.formatBytes(sum(days, 7, Filter.ALL)),
                DataBudgetTracker.formatBytes(sum(days, days.size(), Filter.ALL)))).append("\n\n");
        for (int i = 0; i < days.size(); i++) {
            DayUsage d = days.get(i);
            out.append(dayLabel(i, d.dayKey)).append(": ")
                    .append(DataBudgetTracker.formatBytes(d.totalBytes()));
            if (d.mobileBytes > 0 || d.wifiBytes > 0) {
                out.append(' ').append(L10n.f("(%1$s: %2$s, %3$s: %4$s)",
                        L10n.t("Mobile data"),
                        DataBudgetTracker.formatBytes(d.mobileBytes),
                        L10n.t("Wi-Fi"),
                        DataBudgetTracker.formatBytes(d.wifiBytes)));
            }
            out.append('\n');
        }
        return out.toString();
    }

    private static String dayLabel(int offset, String dayKey) {
        if (offset == 0) return L10n.t("Today");
        if (offset == 1) return L10n.t("Yesterday");
        try {
            LocalDate date = LocalDate.parse(dayKey);
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern("d MMM", L10n.locale());
            return L10n.isolate(date.format(fmt));
        } catch (Throwable ignored) {
            return L10n.isolate(dayKey);
        }
    }

    private static long valueOf(DayUsage day, Filter filter) {
        switch (filter) {
            case MOBILE: return day.mobileBytes;
            case WIFI: return day.wifiBytes;
            case ALL:
            default: return day.totalBytes();
        }
    }

    private static long sum(List<DayUsage> days, int limit, Filter filter) {
        long total = 0L;
        int n = Math.min(days.size(), limit);
        for (int i = 0; i < n; i++) total += valueOf(days.get(i), filter);
        return total;
    }

    private static TextView chip(Context context, String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(context, 8), dp(context, 6), dp(context, 8), dp(context, 6));
        return tv;
    }

    private static void styleChip(Context context, TextView chip, boolean selected, ScreenColors colors) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(context, 16));
        if (selected) {
            bg.setColor(Color.rgb(16, 185, 129));
            chip.setTextColor(Color.WHITE);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
        } else {
            bg.setColor(blendSurface(colors));
            chip.setTextColor(colors.title);
            chip.setTypeface(Typeface.DEFAULT);
        }
        chip.setBackground(bg);
    }

    private static int blendSurface(ScreenColors colors) {
        return isDark(colors.background) ? Color.argb(38, 255, 255, 255) : Color.argb(18, 0, 0, 0);
    }

    private static boolean isDark(int color) {
        double luminance = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color);
        return luminance < 128;
    }

    private static int dp(Context context, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }
}
