package com.homestream;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class SettingsPage {
    final ScrollView view;

    private final MainActivity host;
    private final Ui ui;
    private final TextView nameValue;
    private final TextView autoStopValue;
    private final TextView batteryValue;
    private final TextView notificationsValue;

    SettingsPage(MainActivity host) {
        this.host = host;
        this.ui = host.ui;
        view = new ScrollView(host);
        view.setFillViewport(true);
        view.setVerticalScrollBarEnabled(false);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout page = ui.column();
        page.setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(16));
        view.addView(page);

        page.addView(ui.single("Settings", 22, Ui.TEXT, 800));
        page.addView(ui.single("Tune how HomeStream runs", 12, Ui.MUTED, 600), ui.lp(-1, -2, 4));

        page.addView(ui.caption("SERVER"), ui.lp(-1, -2, 20));
        LinearLayout server = group(page);
        nameValue = item(server, R.drawable.ic_ui_edit, "Name on TV", v -> host.editServerName(), true);
        autoStopValue = item(server, R.drawable.ic_ui_timer, "Auto-stop", v -> host.pickAutoStop(), false);

        page.addView(ui.caption("BACKGROUND"), ui.lp(-1, -2, 18));
        LinearLayout background = group(page);
        batteryValue = item(background, R.drawable.ic_ui_battery, "Battery optimization",
                v -> host.fixBattery(), true);
        notificationsValue = item(background, R.drawable.ic_ui_bell, "Notifications",
                v -> host.openNotificationSettings(), true);
        TextView appValue = item(background, R.drawable.ic_ui_open, "Background & auto-launch",
                v -> host.openAppSettings(), false);
        appValue.setText(R.string.settings_app_detail);

        page.addView(ui.caption("ABOUT"), ui.lp(-1, -2, 18));
        LinearLayout about = group(page);
        TextView aboutValue = item(about, R.drawable.ic_ui_info, host.getString(R.string.settings_about_title),
                null, false);
        aboutValue.setText(R.string.settings_about_detail);
    }

    private LinearLayout group(LinearLayout page) {
        LinearLayout group = ui.column();
        group.setBackground(ui.glass(20));
        page.addView(group, ui.lp(-1, -2, 8));
        return group;
    }

    private TextView item(LinearLayout group, int icon, String title, View.OnClickListener action, boolean divider) {
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12));
        LinearLayout iconBox = ui.row();
        iconBox.setGravity(android.view.Gravity.CENTER);
        iconBox.setBackground(ui.rounded(0x14FFFFFF, 11));
        iconBox.addView(ui.icon(icon, Ui.ACCENT, 18));
        row.addView(iconBox, Ui.lp(ui.dp(36), ui.dp(36)));
        LinearLayout copy = ui.column();
        copy.addView(ui.single(title, 14, Ui.TEXT, 700));
        TextView value = ui.single("", 12, Ui.MUTED, 500);
        copy.addView(value, ui.lp(-1, -2, 4));
        row.addView(copy, ui.weight(1f, 12));
        if (action != null) {
            row.addView(ui.icon(R.drawable.ic_ui_chevron, Ui.MUTED, 18));
            row.setBackground(Ui.ripple(ui.rounded(0x00000000, 20)));
            row.setOnClickListener(action);
        }
        group.addView(row, Ui.lp(-1, -2));
        if (divider) {
            View line = new View(host);
            line.setBackgroundColor(0x12FFFFFF);
            LinearLayout.LayoutParams params = Ui.lp(-1, ui.dp(1));
            params.leftMargin = ui.dp(62);
            group.addView(line, params);
        }
        return value;
    }

    void refresh() {
        nameValue.setText(host.serverName());
        autoStopValue.setText(host.autoStopMinutes() > 0
                ? host.getString(R.string.settings_auto_stop_on, AutoStop.label(host.autoStopMinutes()))
                : host.getString(R.string.settings_auto_stop_off));
        boolean battery = host.batteryUnrestricted();
        batteryValue.setText(battery ? R.string.settings_battery_ok : R.string.settings_battery_fix);
        batteryValue.setTextColor(battery ? Ui.GREEN : Ui.AMBER);
        boolean notifications = host.notificationsEnabled();
        notificationsValue.setText(notifications ? R.string.settings_notifications_on
                : R.string.settings_notifications_off);
        notificationsValue.setTextColor(notifications ? Ui.GREEN : Ui.AMBER);
    }
}
