package com.homestream;

import android.animation.ObjectAnimator;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class HomePage {
    final LinearLayout view;

    private final MainActivity host;
    private final Ui ui;
    private final PowerOrbView orb;
    private final LinearLayout statusPill;
    private final View statusDot;
    private final TextView statusText;
    private final TextView title;
    private final TextView detail;
    private final LinearLayout chip;
    private final TextView chipText;
    private final TextView uptimeCaption;
    private final TextView uptimeValue;
    private final TextView devicesValue;
    private final TextView dataValue;
    private final LinearLayout banner;
    private final ImageView bannerIcon;
    private final TextView bannerTitle;
    private final TextView bannerBody;
    private ObjectAnimator dotPulse;
    private int bannerKind = -1;

    HomePage(MainActivity host) {
        this.host = host;
        this.ui = host.ui;
        view = ui.column();
        view.setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(14));

        LinearLayout header = ui.row();
        ImageView logo = new ImageView(host);
        logo.setImageResource(R.drawable.ic_homestream);
        logo.setContentDescription(host.getString(R.string.app_name));
        header.addView(logo, Ui.lp(ui.dp(36), ui.dp(36)));
        LinearLayout brand = ui.column();
        brand.addView(ui.single(host.getString(R.string.app_name), 18, Ui.TEXT, 800));
        brand.addView(ui.single("Media server", 11, Ui.MUTED, 600), ui.lp(-2, -2, 2));
        header.addView(brand, ui.weight(1f, 10));
        statusPill = ui.row();
        statusPill.setPadding(ui.dp(10), ui.dp(6), ui.dp(11), ui.dp(6));
        statusDot = new View(host);
        statusPill.addView(statusDot, Ui.lp(ui.dp(7), ui.dp(7)));
        statusText = ui.single("OFFLINE", 10, Ui.SOFT, 800);
        statusText.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams statusParams = Ui.lp(-2, -2);
        statusParams.leftMargin = ui.dp(6);
        statusPill.addView(statusText, statusParams);
        header.addView(statusPill);
        view.addView(header);

        LinearLayout stage = ui.column();
        stage.setGravity(Gravity.CENTER_HORIZONTAL);
        orb = new PowerOrbView(host);
        ui.pressable(orb, 0.94f);
        orb.setOnClickListener(v -> {
            orb.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            host.toggleServer();
        });
        stage.addView(orb, new LinearLayout.LayoutParams(-1, 0, 1f));
        title = ui.single("", 20, Ui.TEXT, 800);
        title.setGravity(Gravity.CENTER);
        stage.addView(title, Ui.lp(-1, -2));
        detail = ui.text("", 13, Ui.SOFT, 500);
        detail.setGravity(Gravity.CENTER);
        detail.setMaxLines(2);
        detail.setLineSpacing(0, 1.15f);
        stage.addView(detail, ui.lp(-1, -2, 6));
        chip = ui.row();
        chip.setPadding(ui.dp(12), ui.dp(7), ui.dp(12), ui.dp(7));
        chip.setBackground(Ui.ripple(ui.pill(0x1FFFB25C, 0x4DFFB25C)));
        chip.addView(ui.icon(R.drawable.ic_ui_wifi, Ui.ACCENT, 14));
        chipText = ui.single("", 13, Ui.TEXT, 700);
        chipText.setFontFeatureSettings("tnum");
        LinearLayout.LayoutParams chipParams = Ui.lp(-2, -2);
        chipParams.leftMargin = ui.dp(7);
        chipParams.rightMargin = ui.dp(8);
        chip.addView(chipText, chipParams);
        chip.addView(ui.icon(R.drawable.ic_ui_copy, Ui.MUTED, 13));
        chip.setContentDescription("Copy server address");
        chip.setOnClickListener(v -> host.copyAddress());
        ui.pressable(chip, 0.96f);
        stage.addView(chip, ui.lp(-2, -2, 10));
        LinearLayout.LayoutParams stageParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        stageParams.topMargin = ui.dp(4);
        view.addView(stage, stageParams);

        LinearLayout tiles = ui.row();
        LinearLayout uptimeTile = tile();
        uptimeCaption = ui.caption("UPTIME");
        uptimeTile.addView(uptimeCaption);
        uptimeValue = ui.number("-", 17);
        uptimeTile.addView(uptimeValue, ui.lp(-2, -2, 5));
        tiles.addView(uptimeTile, Ui.weight(1f));
        LinearLayout devicesTile = tile();
        devicesTile.addView(ui.caption("TVS NOW"));
        devicesValue = ui.number("0", 17);
        devicesTile.addView(devicesValue, ui.lp(-2, -2, 5));
        tiles.addView(devicesTile, ui.weight(1f, 10));
        LinearLayout dataTile = tile();
        dataTile.addView(ui.caption("STREAMED"));
        dataValue = ui.number("0 B", 17);
        dataTile.addView(dataValue, ui.lp(-2, -2, 5));
        tiles.addView(dataTile, ui.weight(1f, 10));
        view.addView(tiles, ui.lp(-1, -2, 14));

        banner = ui.row();
        banner.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        banner.setBackground(Ui.ripple(ui.glass(18)));
        bannerIcon = ui.tile(R.drawable.ic_ui_tv, Ui.TONE_NAVY, 38, 19, 12);
        banner.addView(bannerIcon);
        LinearLayout bannerCopy = ui.column();
        bannerTitle = ui.single("", 14, Ui.TEXT, 700);
        bannerCopy.addView(bannerTitle);
        bannerBody = ui.single("", 12, Ui.MUTED, 500);
        bannerCopy.addView(bannerBody, ui.lp(-1, -2, 3));
        banner.addView(bannerCopy, ui.weight(1f, 12));
        banner.addView(ui.icon(R.drawable.ic_ui_chevron, Ui.MUTED, 18));
        ui.pressable(banner, 0.98f);
        view.addView(banner, ui.lp(-1, -2, 10));
    }

    private LinearLayout tile() {
        LinearLayout tile = ui.card(16, 12, 11);
        return tile;
    }

    void setAnimating(boolean animating) {
        orb.setAnimating(animating);
    }

    void refresh() {
        int state = host.state;
        orb.setState(state);
        detail.setTextColor(Ui.SOFT);
        switch (state) {
            case PowerOrbView.STARTING:
                title.setText(R.string.orb_starting_title);
                detail.setText(R.string.orb_starting_detail);
                break;
            case PowerOrbView.LIVE:
                title.setText(R.string.orb_live_title);
                detail.setText(host.getString(R.string.orb_live_detail, host.serverName()));
                break;
            case PowerOrbView.STOPPING:
                title.setText(R.string.orb_stopping_title);
                detail.setText(R.string.orb_stopping_detail);
                break;
            default:
                title.setText(host.roots.isEmpty() ? R.string.orb_empty_title : R.string.orb_off_title);
                detail.setText(host.roots.isEmpty() ? R.string.orb_empty_detail : R.string.orb_off_detail);
                if (host.hasError()) {
                    detail.setText(host.message);
                    detail.setTextColor(Ui.WARN);
                }
                break;
        }
        orb.setContentDescription(state == PowerOrbView.LIVE ? "Stop HomeStream" : "Start HomeStream");
        chipText.setText(host.address.isEmpty() ? "This Wi-Fi" : host.address + ":" + host.port);
        chip.setVisibility(state == PowerOrbView.LIVE ? View.VISIBLE : View.INVISIBLE);
        updatePill(state);
        tick();
    }

    void tick() {
        if (host.state == PowerOrbView.LIVE && host.startedAt > 0) {
            uptimeCaption.setText(R.string.caption_live_for);
            uptimeValue.setText(Ui.clock(System.currentTimeMillis() - host.startedAt));
        } else if (host.lastSessionMs > 0) {
            uptimeCaption.setText(R.string.caption_last_live);
            uptimeValue.setText(Ui.duration(host.lastSessionMs));
        } else {
            uptimeCaption.setText(R.string.caption_uptime);
            uptimeValue.setText(R.string.dash);
        }
        devicesValue.setText(String.valueOf(host.running ? ServerStats.activeDevices() : 0));
        dataValue.setText(Ui.bytes(ServerStats.bytes()));
        updateBanner();
    }

    private void updateBanner() {
        int kind;
        if (!host.batteryUnrestricted()) {
            kind = 0;
        } else if (host.running && ServerStats.activeStreams() > 0) {
            kind = 1;
        } else if (host.roots.isEmpty()) {
            kind = 2;
        } else {
            kind = 3;
        }
        if (kind == 1) {
            bannerTitle.setText(ServerStats.lastTitle());
            bannerBody.setText(host.getString(R.string.now_playing_on, ServerStats.lastDevice()));
        }
        if (kind == bannerKind) {
            return;
        }
        bannerKind = kind;
        switch (kind) {
            case 0:
                setBanner(R.drawable.ic_ui_battery, Ui.TONE_CAMERA, "Allow background streaming",
                        "Remove battery limits so streams never drop", v -> host.fixBattery());
                break;
            case 1:
                setBanner(R.drawable.ic_ui_play, Ui.TONE_MOVIES, ServerStats.lastTitle(),
                        host.getString(R.string.now_playing_on, ServerStats.lastDevice()), v -> host.navigate(MainActivity.TAB_ACTIVITY));
                break;
            case 2:
                setBanner(R.drawable.ic_ui_folder, Ui.BRAND, "Add your first folder",
                        "Movies, music or photos to watch on TV", v -> host.navigate(MainActivity.TAB_LIBRARY));
                break;
            default:
                setBanner(R.drawable.ic_ui_tv, Ui.TONE_NAVY, "Watch on your TV",
                        "VLC > Browse > Local network > UPnP", v -> host.navigate(MainActivity.TAB_ACTIVITY));
                break;
        }
    }

    private void setBanner(int icon, int[] tone, String heading, String body, View.OnClickListener action) {
        bannerIcon.setImageResource(icon);
        bannerIcon.setBackground(Ui.gradient(tone, ui.dp(12)));
        bannerTitle.setText(heading);
        bannerBody.setText(body);
        banner.setOnClickListener(action);
        banner.setAlpha(0f);
        banner.animate().alpha(1f).setDuration(260).start();
    }

    private void updatePill(int state) {
        int color;
        String label;
        switch (state) {
            case PowerOrbView.STARTING:
                color = Ui.AMBER;
                label = "STARTING";
                break;
            case PowerOrbView.LIVE:
                color = Ui.GREEN;
                label = "LIVE";
                break;
            case PowerOrbView.STOPPING:
                color = Ui.AMBER;
                label = "STOPPING";
                break;
            default:
                color = Ui.MUTED;
                label = "OFFLINE";
                break;
        }
        statusText.setText(label);
        statusText.setTextColor(state == PowerOrbView.OFF ? Ui.SOFT : color);
        statusDot.setBackground(Ui.oval(color));
        statusPill.setBackground(state == PowerOrbView.OFF ? ui.pill(0x14FFFFFF, 0x24FFFFFF)
                : ui.pill((color & 0x00FFFFFF) | 0x1F000000, (color & 0x00FFFFFF) | 0x55000000));
        if (state == PowerOrbView.LIVE) {
            if (dotPulse == null) {
                dotPulse = ObjectAnimator.ofFloat(statusDot, View.ALPHA, 1f, 0.25f);
                dotPulse.setDuration(900);
                dotPulse.setRepeatMode(ObjectAnimator.REVERSE);
                dotPulse.setRepeatCount(ObjectAnimator.INFINITE);
                dotPulse.start();
            }
        } else if (dotPulse != null) {
            dotPulse.cancel();
            dotPulse = null;
            statusDot.setAlpha(1f);
        }
    }
}
