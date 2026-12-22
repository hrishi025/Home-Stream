package com.homestream;

import android.text.format.DateFormat;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Date;

final class ActivityPage {
    final ScrollView view;

    private final MainActivity host;
    private final Ui ui;
    private final TextView subtitle;
    private final TextView sessionCaption;
    private final TextView sessionClock;
    private final TextView sessionDetail;
    private final LinearLayout autoStopRow;
    private final TextView autoStopText;
    private final TextView streamedValue;
    private final TextView playsValue;
    private final TextView devicesNowValue;
    private final TextView devicesSeenValue;
    private final ImageView playingIcon;
    private final TextView playingCaption;
    private final TextView playingTitle;
    private final TextView playingDetail;

    ActivityPage(MainActivity host) {
        this.host = host;
        this.ui = host.ui;
        view = new ScrollView(host);
        view.setFillViewport(true);
        view.setVerticalScrollBarEnabled(false);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout page = ui.column();
        page.setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(16));
        view.addView(page);

        page.addView(ui.single("Activity", 22, Ui.TEXT, 800));
        subtitle = ui.single("", 12, Ui.MUTED, 600);
        page.addView(subtitle, ui.lp(-1, -2, 4));

        LinearLayout session = ui.card(22, 18, 18);
        sessionCaption = ui.caption("SESSION");
        session.addView(sessionCaption);
        sessionClock = ui.number("00:00", 40);
        session.addView(sessionClock, ui.lp(-2, -2, 8));
        sessionDetail = ui.single("", 12, Ui.SOFT, 500);
        session.addView(sessionDetail, ui.lp(-1, -2, 8));
        autoStopRow = ui.row();
        autoStopRow.setPadding(ui.dp(10), ui.dp(6), ui.dp(12), ui.dp(6));
        autoStopRow.setBackground(ui.pill(0x1FFFB25C, 0x40FFB25C));
        autoStopRow.addView(ui.icon(R.drawable.ic_ui_timer, Ui.ACCENT, 14));
        autoStopText = ui.single("", 12, Ui.TEXT, 700);
        LinearLayout.LayoutParams autoParams = Ui.lp(-2, -2);
        autoParams.leftMargin = ui.dp(6);
        autoStopRow.addView(autoStopText, autoParams);
        session.addView(autoStopRow, ui.lp(-2, -2, 12));
        page.addView(session, ui.lp(-1, -2, 16));

        LinearLayout rowOne = ui.row();
        streamedValue = stat(rowOne, R.drawable.ic_ui_data, "STREAMED", false);
        playsValue = stat(rowOne, R.drawable.ic_ui_play, "PLAYS", true);
        page.addView(rowOne, ui.lp(-1, -2, 12));
        LinearLayout rowTwo = ui.row();
        devicesNowValue = stat(rowTwo, R.drawable.ic_ui_tv, "TVS NOW", false);
        devicesSeenValue = stat(rowTwo, R.drawable.ic_ui_wifi, "TVS SEEN", true);
        page.addView(rowTwo, ui.lp(-1, -2, 10));

        LinearLayout playing = ui.row();
        playing.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14));
        playing.setBackground(ui.glass(20));
        playingIcon = ui.tile(R.drawable.ic_ui_play, Ui.TONE_MOVIES, 44, 22, 14);
        playing.addView(playingIcon);
        LinearLayout copy = ui.column();
        playingCaption = ui.caption("NOW PLAYING");
        copy.addView(playingCaption);
        playingTitle = ui.single("", 15, Ui.TEXT, 700);
        copy.addView(playingTitle, ui.lp(-1, -2, 5));
        playingDetail = ui.single("", 12, Ui.MUTED, 500);
        copy.addView(playingDetail, ui.lp(-1, -2, 4));
        playing.addView(copy, ui.weight(1f, 14));
        page.addView(playing, ui.lp(-1, -2, 12));
    }

    private TextView stat(LinearLayout parent, int icon, String label, boolean gap) {
        LinearLayout tile = ui.card(18, 14, 13);
        LinearLayout top = ui.row();
        top.addView(ui.icon(icon, Ui.MUTED, 13));
        TextView caption = ui.caption(label);
        LinearLayout.LayoutParams captionParams = Ui.lp(-2, -2);
        captionParams.leftMargin = ui.dp(6);
        top.addView(caption, captionParams);
        tile.addView(top);
        TextView value = ui.number("0", 20);
        tile.addView(value, ui.lp(-2, -2, 8));
        parent.addView(tile, gap ? ui.weight(1f, 10) : Ui.weight(1f));
        return value;
    }

    void refresh() {
        tick();
    }

    void tick() {
        boolean live = host.state == PowerOrbView.LIVE && host.startedAt > 0;
        if (live) {
            subtitle.setText(R.string.activity_live);
            sessionCaption.setText(R.string.caption_live_for);
            sessionClock.setText(Ui.clock(System.currentTimeMillis() - host.startedAt));
            sessionClock.setTextColor(Ui.TEXT);
            sessionDetail.setText(host.getString(R.string.activity_started,
                    DateFormat.getTimeFormat(host).format(new Date(host.startedAt)), host.serverName()));
        } else {
            subtitle.setText(host.lastSessionMs > 0 ? R.string.activity_last : R.string.activity_idle);
            sessionCaption.setText(R.string.caption_last_session);
            sessionClock.setText(host.lastSessionMs > 0 ? Ui.clock(host.lastSessionMs) : "00:00");
            sessionClock.setTextColor(Ui.SOFT);
            sessionDetail.setText(R.string.activity_go_live);
        }
        int minutes = host.autoStopMinutes();
        if (live && minutes > 0) {
            long remaining = host.startedAt + minutes * 60_000L - System.currentTimeMillis();
            autoStopText.setText(host.getString(R.string.activity_auto_stop, Ui.duration(Math.max(0, remaining))));
            autoStopRow.setVisibility(View.VISIBLE);
        } else {
            autoStopRow.setVisibility(View.GONE);
        }

        streamedValue.setText(Ui.bytes(ServerStats.bytes()));
        playsValue.setText(String.valueOf(ServerStats.plays()));
        devicesNowValue.setText(String.valueOf(host.running ? ServerStats.activeDevices() : 0));
        devicesSeenValue.setText(String.valueOf(ServerStats.devicesSeen()));

        String title = ServerStats.lastTitle();
        if (title.isEmpty()) {
            playingCaption.setText(R.string.caption_now_playing);
            playingTitle.setText(R.string.nothing_playing);
            playingDetail.setText(R.string.nothing_playing_detail);
            playingIcon.setAlpha(0.5f);
        } else {
            boolean active = host.running && ServerStats.activeStreams() > 0;
            playingCaption.setText(active ? R.string.caption_now_playing : R.string.caption_last_played);
            playingTitle.setText(title);
            playingDetail.setText(host.getString(active ? R.string.playing_on : R.string.played_on,
                    ServerStats.lastDevice(), Ui.ago(ServerStats.lastPlayedAt())));
            playingIcon.setAlpha(1f);
        }
    }
}
