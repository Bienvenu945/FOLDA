// Huawei EMUI/HarmonyOS requires that Activity names do not contain 'shortcut' to ensure proper icon cropping
package com.folda.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.widget.Toast;

/** Invisible trampoline router opening Android DocumentsUI / Files in browser mode. */
public final class MainActivity extends Activity {
    private static final String ACTION_BROWSE = "android.provider.action.BROWSE";
    private static final String EXTRA_SHOW_ADVANCED = "android.provider.extra.SHOW_ADVANCED";
    private static final String EXTERNAL_STORAGE_AUTHORITY =
            "com.android.externalstorage.documents";
    private static final String[] DOCUMENTS_UI_PACKAGES = {
            "com.google.android.documentsui",
            "com.android.documentsui"
    };

    public static final String EXTRA_FOLDER = "folder";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String folder = sanitizeFolderPath(getIntent().getStringExtra(EXTRA_FOLDER));
        if (!openFileManager(folder)) {
            Toast.makeText(this, R.string.no_file_manager, Toast.LENGTH_SHORT).show();
        }

        finish();
    }

    /** Reject traversal segments and normalize slashes for safe DocumentsContract URIs. */
    public static String sanitizeFolderPath(String raw) {
        if (raw == null) return null;
        String cleaned = raw.trim().replace('\\', '/');
        while (cleaned.startsWith("/")) {
            cleaned = cleaned.substring(1);
        }
        while (cleaned.endsWith("/")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        if (cleaned.isEmpty() || cleaned.contains("..") || cleaned.contains("//")) {
            return null;
        }
        return cleaned;
    }

    private boolean openFileManager(String folder) {
        Uri primaryRoot = DocumentsContract.buildRootUri(EXTERNAL_STORAGE_AUTHORITY, "primary");
        Uri primaryDirectory = DocumentsContract.buildDocumentUri(
                EXTERNAL_STORAGE_AUTHORITY,
                "primary:");

        if (folder != null) {
            Uri folderUri = DocumentsContract.buildDocumentUri(
                    EXTERNAL_STORAGE_AUTHORITY,
                    "primary:" + folder);
            if (tryStartInDocumentsUi(
                    browserIntent(Intent.ACTION_VIEW, folderUri,
                            DocumentsContract.Document.MIME_TYPE_DIR))) {
                return true;
            }
        }

        return tryStartInDocumentsUi(
                        browserIntent(ACTION_BROWSE, primaryRoot,
                                DocumentsContract.Root.MIME_TYPE_ITEM))
                || tryStartInDocumentsUi(
                        browserIntent(Intent.ACTION_VIEW, primaryRoot,
                                DocumentsContract.Root.MIME_TYPE_ITEM))
                || tryStartInDocumentsUi(
                        browserIntent(Intent.ACTION_VIEW, primaryDirectory,
                                DocumentsContract.Document.MIME_TYPE_DIR))
                || launchKnownDocumentsUi();
    }

    private boolean launchKnownDocumentsUi() {
        for (String packageName : DOCUMENTS_UI_PACKAGES) {
            Intent intent = getPackageManager().getLaunchIntentForPackage(packageName);
            if (intent != null && tryStart(intent)) {
                return true;
            }
        }
        return false;
    }

    private static Intent browserIntent(String action, Uri data, String mimeType) {
        Intent intent = new Intent(action);
        intent.setDataAndType(data, mimeType);
        intent.putExtra(EXTRA_SHOW_ADVANCED, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    private boolean tryStartInDocumentsUi(Intent intent) {
        for (String packageName : DOCUMENTS_UI_PACKAGES) {
            Intent packageIntent = new Intent(intent);
            packageIntent.setPackage(packageName);
            if (tryStart(packageIntent)) {
                return true;
            }
        }
        return tryStart(intent);
    }

    private boolean tryStart(Intent intent) {
        if (intent.resolveActivity(getPackageManager()) == null) {
            return false;
        }
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            return false;
        }
    }
}
