package com.homestream;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.text.TextUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class FolderScanner {
    static final String STORAGE_AUTHORITY = "com.android.externalstorage.documents";
    private static final int MAX_SCANNED_FOLDERS = 400;
    private static final Set<String> VIDEO = new HashSet<>(Arrays.asList(
            "mp4", "mkv", "avi", "mov", "webm", "m4v", "ts", "m2ts", "mts", "wmv", "flv", "3gp", "mpg", "mpeg"));
    private static final Set<String> AUDIO = new HashSet<>(Arrays.asList(
            "mp3", "flac", "aac", "m4a", "wav", "ogg", "opus", "wma", "alac", "aiff"));
    private static final Set<String> IMAGE = new HashSet<>(Arrays.asList(
            "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp"));

    static final class Info {
        String name;
        String summary = "";
        int mediaCount;
        boolean failed;
    }

    private FolderScanner() {
    }

    static Info scan(Context context, String root) {
        Info info = new Info();
        try {
            Uri tree = Uri.parse(root);
            String rootId = DocumentsContract.getTreeDocumentId(tree);
            try (Cursor cursor = context.getContentResolver().query(
                    DocumentsContract.buildDocumentUriUsingTree(tree, rootId),
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && !TextUtils.isEmpty(cursor.getString(0))) {
                    info.name = cursor.getString(0);
                }
            }

            int videos = 0;
            int songs = 0;
            int photos = 0;
            int folders = 0;
            int visited = 0;
            ArrayDeque<String> pending = new ArrayDeque<>();
            pending.add(rootId);
            while (!pending.isEmpty() && visited < MAX_SCANNED_FOLDERS) {
                if (Thread.currentThread().isInterrupted()) {
                    return info;
                }
                String parentId = pending.poll();
                visited++;
                try (Cursor cursor = context.getContentResolver().query(
                        DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId),
                        new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                                DocumentsContract.Document.COLUMN_MIME_TYPE,
                                DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                        null, null, null)) {
                    while (cursor != null && cursor.moveToNext()) {
                        String mime = cursor.getString(1);
                        if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                            if (parentId.equals(rootId)) {
                                folders++;
                            }
                            pending.add(cursor.getString(0));
                            continue;
                        }
                        String kind = kind(mime, cursor.getString(2));
                        if ("video".equals(kind)) {
                            videos++;
                        } else if ("audio".equals(kind)) {
                            songs++;
                        } else if ("image".equals(kind)) {
                            photos++;
                        }
                    }
                }
            }
            info.mediaCount = videos + songs + photos;
            List<String> parts = new ArrayList<>();
            addPart(parts, videos, "video", "videos");
            addPart(parts, songs, "song", "songs");
            addPart(parts, photos, "photo", "photos");
            if (parts.isEmpty()) {
                info.summary = folders > 0 ? "No media yet · " + folders + (folders == 1 ? " folder" : " folders")
                        : "No media found";
            } else {
                info.summary = TextUtils.join(" · ", parts) + (visited >= MAX_SCANNED_FOLDERS ? "+" : "");
            }
        } catch (Exception exception) {
            info.failed = true;
            info.summary = "Can't read this folder · remove and add it again";
        }
        return info;
    }

    private static void addPart(List<String> parts, int count, String one, String many) {
        if (count > 0) {
            parts.add(count + " " + (count == 1 ? one : many));
        }
    }

    private static String kind(String mime, String name) {
        if (mime != null) {
            if (mime.startsWith("video/")) {
                return "video";
            }
            if (mime.startsWith("audio/")) {
                return "audio";
            }
            if (mime.startsWith("image/")) {
                return "image";
            }
        }
        if (name == null || name.lastIndexOf('.') < 0) {
            return "";
        }
        String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (VIDEO.contains(extension)) {
            return "video";
        }
        if (AUDIO.contains(extension)) {
            return "audio";
        }
        return IMAGE.contains(extension) ? "image" : "";
    }

    static String fallbackName(String root) {
        Uri tree = Uri.parse(root);
        String id = treeId(tree);
        int colon = id.indexOf(':');
        String relative = colon >= 0 ? id.substring(colon + 1) : "";
        if (!STORAGE_AUTHORITY.equals(tree.getAuthority())) {
            return "Shared folder";
        }
        return relative.isEmpty() ? volumeLabel(id.substring(0, Math.max(colon, 0)))
                : relative.substring(relative.lastIndexOf('/') + 1);
    }

    static String path(String root) {
        Uri tree = Uri.parse(root);
        String authority = tree.getAuthority();
        if (!STORAGE_AUTHORITY.equals(authority)) {
            return authority != null && authority.contains("downloads") ? "Downloads" : "Other storage";
        }
        String id = treeId(tree);
        int colon = id.indexOf(':');
        String volume = volumeLabel(colon >= 0 ? id.substring(0, colon) : id);
        String relative = colon >= 0 ? id.substring(colon + 1) : "";
        return relative.isEmpty() ? volume : volume + " / " + relative.replace("/", " / ");
    }

    private static String treeId(Uri tree) {
        try {
            return DocumentsContract.getTreeDocumentId(tree);
        } catch (RuntimeException exception) {
            return "";
        }
    }

    private static String volumeLabel(String volume) {
        if ("primary".equals(volume)) {
            return "Internal storage";
        }
        if ("home".equals(volume)) {
            return "Documents";
        }
        return volume.matches("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}") ? "SD card" : "Storage";
    }

    static int icon(String hint) {
        if (hint.matches(".*(movie|film|video|cinema|series|show|tv).*")) {
            return R.drawable.ic_ui_movie;
        }
        if (hint.matches(".*(music|song|audio|album|podcast).*")) {
            return R.drawable.ic_ui_music;
        }
        if (hint.matches(".*(camera|dcim).*")) {
            return R.drawable.ic_ui_camera;
        }
        if (hint.matches(".*(picture|photo|image|wallpaper|screenshot).*")) {
            return R.drawable.ic_ui_image;
        }
        return hint.contains("download") ? R.drawable.ic_ui_download : R.drawable.ic_ui_folder;
    }

    static int[] tone(String hint) {
        int icon = icon(hint);
        if (icon == R.drawable.ic_ui_movie) {
            return Ui.TONE_MOVIES;
        }
        if (icon == R.drawable.ic_ui_music) {
            return Ui.TONE_MUSIC;
        }
        if (icon == R.drawable.ic_ui_camera) {
            return Ui.TONE_CAMERA;
        }
        if (icon == R.drawable.ic_ui_image) {
            return Ui.TONE_PICTURES;
        }
        return icon == R.drawable.ic_ui_download ? Ui.TONE_DOWNLOADS : Ui.TONE_FOLDER;
    }
}
