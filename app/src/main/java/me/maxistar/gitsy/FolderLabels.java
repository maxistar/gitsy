package me.maxistar.gitsy;

import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

final class FolderLabels {
    private final Map<String, FolderLabel> cache = new HashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());

    void load(Context context, String key, Consumer<FolderLabel> display) {
        FolderLabel cached = cache.get(key);
        if (cached != null) {
            display.accept(cached);
            return;
        }
        FolderLabel fallback = new FolderLabel(context.getString(R.string.folder_unknown), "");
        display.accept(fallback);
        if (key == null) return;
        Uri uri = Uri.parse(key);
        if (!"content".equals(uri.getScheme()) || !DocumentsContract.isTreeUri(uri)) return;
        String id = DocumentsContract.getTreeDocumentId(uri);
        if ("com.android.externalstorage.documents".equals(uri.getAuthority())) {
            FolderLabel local = FolderLabel.external(id, context.getString(R.string.folder_phone));
            if (local != null) {
                cache.put(key, local);
                display.accept(local);
                return;
            }
        }
        Context app = context.getApplicationContext();
        AsyncTask.SERIAL_EXECUTOR.execute(() -> {
            FolderLabel result = lookup(app, uri, id, fallback);
            main.post(() -> {
                cache.put(key, result);
                display.accept(result);
            });
        });
    }

    private static FolderLabel lookup(Context app, Uri tree, String id, FolderLabel fallback) {
        String provider = fallback.full;
        try {
            ProviderInfo info = app.getPackageManager().resolveContentProvider(tree.getAuthority(), 0);
            if (info != null) provider = info.loadLabel(app.getPackageManager()).toString();
            Uri folder = DocumentsContract.buildDocumentUriUsingTree(tree, id);
            try (Cursor cursor = app.getContentResolver().query(folder,
                    new String[]{Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                    return new FolderLabel(provider, cursor.getString(0));
                }
            }
        } catch (RuntimeException unavailable) {
            // Access may have been revoked since the folder was selected.
        }
        return new FolderLabel(provider, "");
    }
}
