package com.homestream;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class LibraryPage {
    final LinearLayout view;

    private final MainActivity host;
    private final Ui ui;
    private final TextView subtitle;
    private final LinearLayout addButton;
    private final LinearLayout folderList;
    private final View emptyState;
    private final List<View> chips = new ArrayList<>();
    private final Set<String> rendered = new HashSet<>();
    private boolean firstRender = true;

    LibraryPage(MainActivity host) {
        this.host = host;
        this.ui = host.ui;
        view = ui.column();
        view.setPadding(ui.dp(20), ui.dp(14), ui.dp(20), 0);

        LinearLayout header = ui.row();
        LinearLayout copy = ui.column();
        copy.addView(ui.single("Library", 22, Ui.TEXT, 800));
        subtitle = ui.single("", 12, Ui.MUTED, 600);
        copy.addView(subtitle, ui.lp(-1, -2, 4));
        header.addView(copy, Ui.weight(1f));
        addButton = ui.gradientButton(R.drawable.ic_ui_add, "Add");
        addButton.setContentDescription("Add folder");
        addButton.setOnClickListener(v -> host.chooseFolder(null));
        header.addView(addButton);
        view.addView(header);

        view.addView(ui.caption("QUICK ADD"), ui.lp(-1, -2, 18));
        HorizontalScrollView scroller = new HorizontalScrollView(host);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroller.setClipToPadding(false);
        scroller.setPadding(ui.dp(20), 0, ui.dp(12), 0);
        LinearLayout chipRow = ui.row();
        scroller.addView(chipRow);
        addChip(chipRow, R.drawable.ic_ui_movie, "Movies", "Movies", Ui.TONE_MOVIES);
        addChip(chipRow, R.drawable.ic_ui_music, "Music", "Music", Ui.TONE_MUSIC);
        addChip(chipRow, R.drawable.ic_ui_download, "Downloads", "Download", Ui.TONE_DOWNLOADS);
        addChip(chipRow, R.drawable.ic_ui_camera, "Camera", "DCIM/Camera", Ui.TONE_CAMERA);
        addChip(chipRow, R.drawable.ic_ui_image, "Pictures", "Pictures", Ui.TONE_PICTURES);
        addChip(chipRow, R.drawable.ic_ui_folder_open, "Browse", null, Ui.TONE_NAVY);
        LinearLayout.LayoutParams scrollParams = ui.lp(-1, -2, 10);
        scrollParams.leftMargin = -ui.dp(20);
        scrollParams.rightMargin = -ui.dp(20);
        view.addView(scroller, scrollParams);

        view.addView(ui.caption("SHARED FOLDERS"), ui.lp(-1, -2, 20));
        ScrollView list = new ScrollView(host);
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, ui.dp(14));
        LinearLayout listContent = ui.column();
        list.addView(listContent);
        folderList = ui.column();
        listContent.addView(folderList, Ui.lp(-1, -2));
        emptyState = buildEmptyState();
        listContent.addView(emptyState, ui.lp(-1, -2, 8));
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        listParams.topMargin = ui.dp(2);
        view.addView(list, listParams);
    }

    private void addChip(LinearLayout parent, int icon, String label, String path, int[] tone) {
        LinearLayout chip = ui.row();
        chip.setPadding(ui.dp(6), ui.dp(6), ui.dp(14), ui.dp(6));
        chip.setBackground(Ui.ripple(ui.pill(0x12FFFFFF, 0x22FFFFFF)));
        chip.addView(ui.tile(icon, tone, 28, 14, 999));
        TextView name = ui.single(label, 13, Ui.TEXT, 700);
        LinearLayout.LayoutParams nameParams = Ui.lp(-2, -2);
        nameParams.leftMargin = ui.dp(8);
        chip.addView(name, nameParams);
        chip.setContentDescription("Add " + label + " folder");
        chip.setOnClickListener(v -> host.chooseFolder(path));
        ui.pressable(chip, 0.95f);
        LinearLayout.LayoutParams params = Ui.lp(-2, -2);
        params.rightMargin = ui.dp(8);
        parent.addView(chip, params);
        chips.add(chip);
    }

    private View buildEmptyState() {
        LinearLayout empty = ui.column();
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        empty.setPadding(ui.dp(22), ui.dp(26), ui.dp(22), ui.dp(26));
        GradientDrawable dashed = new GradientDrawable();
        dashed.setColor(0x0AFFFFFF);
        dashed.setCornerRadius(ui.dp(22));
        dashed.setStroke(ui.dp(1.5f), 0x47FFB25C, ui.dp(7), ui.dp(6));
        empty.setBackground(Ui.ripple(dashed));
        empty.addView(ui.tile(R.drawable.ic_ui_folder, Ui.BRAND, 52, 24, 18));
        TextView title = ui.single("No folders yet", 16, Ui.TEXT, 800);
        empty.addView(title, ui.lp(-2, -2, 12));
        TextView body = ui.text("Use Quick add or tap here to pick any folder.", 13, Ui.MUTED, 500);
        body.setGravity(Gravity.CENTER);
        empty.addView(body, ui.lp(-2, -2, 5));
        empty.setOnClickListener(v -> host.chooseFolder(null));
        return empty;
    }

    void refresh() {
        Set<String> roots = host.roots;
        String count = host.getResources().getQuantityString(R.plurals.folder_count, roots.size(), roots.size());
        int media = host.mediaCount();
        subtitle.setText(roots.isEmpty() ? host.getString(R.string.library_empty)
                : host.locked ? host.getString(R.string.library_locked, count)
                : host.getString(R.string.library_summary, count,
                host.getResources().getQuantityString(R.plurals.media_count, media, media)));
        addButton.setAlpha(host.locked ? 0.45f : 1f);
        for (View chip : chips) {
            chip.setAlpha(host.locked ? 0.45f : 1f);
        }

        List<String> ordered = new ArrayList<>(roots);
        ordered.sort((a, b) -> host.folderName(a).compareToIgnoreCase(host.folderName(b)));
        folderList.removeAllViews();
        for (String root : ordered) {
            View row = buildRow(root);
            folderList.addView(row, ui.lp(-1, -2, folderList.getChildCount() == 0 ? 8 : 10));
            if (!firstRender && !rendered.contains(root)) {
                row.setAlpha(0f);
                row.setTranslationY(ui.dp(14));
                row.animate().alpha(1f).translationY(0f).setDuration(360)
                        .setInterpolator(new DecelerateInterpolator(2f)).start();
            }
        }
        rendered.clear();
        rendered.addAll(roots);
        firstRender = false;
        emptyState.setVisibility(roots.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private View buildRow(String root) {
        FolderScanner.Info info = host.folderInfo.get(root);
        String name = host.folderName(root);
        String path = FolderScanner.path(root);
        String hint = (name + " " + path).toLowerCase(Locale.ROOT);

        LinearLayout row = ui.row();
        row.setPadding(ui.dp(12), ui.dp(11), ui.dp(8), ui.dp(11));
        row.setBackground(ui.glass(18));
        row.addView(ui.tile(FolderScanner.icon(hint), FolderScanner.tone(hint), 44, 20, 14));

        LinearLayout copy = ui.column();
        copy.addView(ui.single(name, 15, Ui.TEXT, 700));
        TextView location = ui.single(path, 11, Ui.MUTED, 500);
        location.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        copy.addView(location, ui.lp(-1, -2, 3));
        copy.addView(ui.single(info == null ? host.getString(R.string.scanning) : info.summary, 12,
                info != null && info.failed ? Ui.WARN : Ui.ACCENT, 700), ui.lp(-1, -2, 5));
        LinearLayout.LayoutParams copyParams = ui.weight(1f, 12);
        copyParams.rightMargin = ui.dp(6);
        row.addView(copy, copyParams);

        ImageView remove = ui.icon(R.drawable.ic_ui_close, Ui.SOFT, 34);
        remove.setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9));
        remove.setBackground(Ui.ripple(Ui.oval(0x10FFFFFF)));
        remove.setContentDescription(host.getString(R.string.remove_folder, name));
        remove.setAlpha(host.locked ? 0.35f : 1f);
        remove.setOnClickListener(v -> {
            if (host.locked) {
                host.showLockedHint();
                return;
            }
            row.animate().alpha(0f).translationX(ui.dp(48)).setDuration(200)
                    .withEndAction(() -> host.removeFolder(root)).start();
        });
        row.addView(remove);
        return row;
    }
}
