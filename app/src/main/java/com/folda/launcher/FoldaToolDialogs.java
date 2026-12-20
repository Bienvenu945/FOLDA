package com.folda.launcher;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DecimalFormat;
import java.util.LinkedHashMap;

/** Focused local tool dialogs: Sort Picker, File Details, Hash Result, Unit Converter, Device Info. */
public final class FoldaToolDialogs {
    public interface OnSortChanged {
        void onChanged(ExplorerFilterEngine.SortField field, boolean asc);
    }

    private FoldaToolDialogs() {}

    public static void copyToClipboard(Context context, String label, String text) {
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && text != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            Toast.makeText(context, R.string.action_copied, Toast.LENGTH_SHORT).show();
        }
    }

    public static void showSortDialog(
            Activity activity,
            View backdropRoot,
            ExplorerFilterEngine.SortField currentField,
            boolean currentAsc,
            OnSortChanged callback) {
        Dialog dialog = FoldaDialogs.createGlassDialog(activity, backdropRoot, R.layout.dialog_sort);
        FoldaUiKit.applyWeight(dialog.findViewById(R.id.sort_title), 600);
        TextView closeBtn = dialog.findViewById(R.id.sort_btn_close);
        FoldaUiKit.applyWeight(closeBtn, 600);

        final ExplorerFilterEngine.SortField[] selected = {currentField};
        final boolean[] asc = {currentAsc};

        Runnable refresh = () -> {
            setChip(activity, dialog.findViewById(R.id.sort_name), selected[0] == ExplorerFilterEngine.SortField.NAME);
            setChip(activity, dialog.findViewById(R.id.sort_size), selected[0] == ExplorerFilterEngine.SortField.SIZE);
            setChip(activity, dialog.findViewById(R.id.sort_date), selected[0] == ExplorerFilterEngine.SortField.DATE);
            setChip(activity, dialog.findViewById(R.id.sort_type), selected[0] == ExplorerFilterEngine.SortField.TYPE);
            setChip(activity, dialog.findViewById(R.id.sort_asc), asc[0]);
            setChip(activity, dialog.findViewById(R.id.sort_desc), !asc[0]);
        };
        refresh.run();

        dialog.findViewById(R.id.sort_name).setOnClickListener(v -> { selected[0] = ExplorerFilterEngine.SortField.NAME; refresh.run(); });
        dialog.findViewById(R.id.sort_size).setOnClickListener(v -> { selected[0] = ExplorerFilterEngine.SortField.SIZE; refresh.run(); });
        dialog.findViewById(R.id.sort_date).setOnClickListener(v -> { selected[0] = ExplorerFilterEngine.SortField.DATE; refresh.run(); });
        dialog.findViewById(R.id.sort_type).setOnClickListener(v -> { selected[0] = ExplorerFilterEngine.SortField.TYPE; refresh.run(); });
        dialog.findViewById(R.id.sort_asc).setOnClickListener(v -> { asc[0] = true; refresh.run(); });
        dialog.findViewById(R.id.sort_desc).setOnClickListener(v -> { asc[0] = false; refresh.run(); });
        closeBtn.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            dialog.dismiss();
            if (callback != null) callback.onChanged(selected[0], asc[0]);
        });
        dialog.show();
    }

    private static void setChip(Context ctx, TextView chip, boolean active) {
        chip.setBackgroundResource(active ? R.drawable.bg_chip_active : R.drawable.bg_chip_inactive);
        chip.setTextColor(ctx.getColor(active ? R.color.chip_active_text : R.color.text_secondary));
        FoldaUiKit.applyWeight(chip, active ? 600 : 500);
    }

    public static void showFileDetails(Activity activity, View backdropRoot, SafFileHelper.DocEntry entry) {
        LinkedHashMap<String, String> rows = new LinkedHashMap<>();
        rows.put(activity.getString(R.string.filter_match_name), entry.name);
        rows.put(activity.getString(R.string.preview_size), entry.isDirectory ? "—" : SafFileHelper.formatBytes(entry.size));
        rows.put(activity.getString(R.string.preview_mime), entry.mimeType.isEmpty() ? "—" : entry.mimeType);
        rows.put(activity.getString(R.string.preview_modified), SafFileHelper.formatDate(activity, entry.lastModified));
        rows.put(activity.getString(R.string.preview_location), entry.uri.toString());
        rows.put("SAF", activity.getString(R.string.explorer_saf_note));

        FoldaDialogs.showInfoCard(
                activity,
                backdropRoot,
                activity.getString(R.string.action_details),
                rows,
                activity.getString(R.string.preview_copy_uri),
                () -> copyToClipboard(activity, entry.name, entry.uri.toString()));
    }

    public static void computeAndShowHashes(Activity activity, View backdropRoot, Uri uri) {
        String name = SafFileHelper.queryDisplayName(activity, uri);
        FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                activity, backdropRoot, activity.getString(R.string.tool_hash_title), name);

        AsyncTaskRunner.runBackground(() -> {
            try {
                FoldaToolsEngine.HashResult result = FoldaToolsEngine.computeHashes(activity, uri, progress.cancelled);
                AsyncTaskRunner.runOnMain(() -> {
                    progress.dismiss();
                    LinkedHashMap<String, String> rows = new LinkedHashMap<>();
                    rows.put(name, SafFileHelper.formatBytes(result.bytesRead));
                    rows.put("MD5", result.md5);
                    rows.put("SHA-1", result.sha1);
                    rows.put("SHA-256", result.sha256);
                    FoldaDialogs.showInfoCard(
                            activity,
                            backdropRoot,
                            activity.getString(R.string.tool_hash_title),
                            rows,
                            activity.getString(R.string.action_copy) + " SHA-256",
                            () -> copyToClipboard(activity, "SHA-256", result.sha256));
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> {
                    progress.dismiss();
                    Toast.makeText(activity, activity.getString(R.string.action_error, e.getMessage()), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    public static void showDeviceInfo(Activity activity, View backdropRoot) {
        FoldaToolsEngine.StorageSummary storage = FoldaToolsEngine.readPrimaryStorage();
        int safGrants = SafFileHelper.getPersistedTreePermissions(activity).size();
        LinkedHashMap<String, String> rows = new LinkedHashMap<>();
        rows.put("FOLDA", "v" + BuildConfig.VERSION_NAME + " (build " + BuildConfig.VERSION_CODE + ")");
        rows.put("Android", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        rows.put("Device", Build.MANUFACTURER + " " + Build.MODEL);
        rows.put(activity.getString(R.string.storage_accessible_title),
                storage.totalBytes > 0
                        ? activity.getString(R.string.storage_used_of,
                        SafFileHelper.formatBytes(storage.usedBytes),
                        SafFileHelper.formatBytes(storage.totalBytes),
                        SafFileHelper.formatBytes(storage.freeBytes))
                        : "—");
        rows.put(activity.getString(R.string.explorer_saved_roots), String.valueOf(safGrants));
        rows.put(activity.getString(R.string.settings_privacy_title),
                activity.getString(R.string.settings_privacy_body));
        FoldaDialogs.showInfoCard(activity, backdropRoot,
                activity.getString(R.string.tool_device_title), rows, null, null);
    }

    public static void showUnitConverter(Activity activity, View backdropRoot) {
        Dialog dialog = FoldaDialogs.createGlassDialog(activity, backdropRoot, R.layout.dialog_unit_converter);
        FoldaUiKit.applyWeight(dialog.findViewById(R.id.conv_title), 600);
        EditText input = dialog.findViewById(R.id.conv_input);
        TextView unitBtn = dialog.findViewById(R.id.conv_unit_btn);
        LinearLayout results = dialog.findViewById(R.id.conv_results);
        TextView closeBtn = dialog.findViewById(R.id.conv_btn_close);
        FoldaUiKit.applyWeight(closeBtn, 600);
        FoldaUiKit.applyWeight(unitBtn, 600);

        String[] units = {"B", "KB", "MB", "GB", "KiB", "MiB", "GiB"};
        double[] factors = {
                1.0,
                1_000.0, 1_000_000.0, 1_000_000_000.0,
                1024.0, 1024.0 * 1024.0, 1024.0 * 1024.0 * 1024.0
        };
        final int[] unitIndex = {2}; // MB default
        DecimalFormat df = new DecimalFormat("#,##0.####");

        Runnable render = () -> {
            results.removeAllViews();
            double value;
            try {
                String raw = input.getText().toString().trim().replace(',', '.');
                value = raw.isEmpty() ? 0.0 : Double.parseDouble(raw);
            } catch (NumberFormatException e) {
                value = 0.0;
            }
            double bytes = value * factors[unitIndex[0]];
            for (int i = 0; i < units.length; i++) {
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                int pad = FoldaUiKit.dp(results, 4);
                row.setPadding(0, pad, 0, pad);

                TextView u = new TextView(activity);
                u.setText(units[i]);
                u.setTextColor(activity.getColor(R.color.text_subtle));
                u.setTextSize(12f);
                FoldaUiKit.applyWeight(u, 600);
                u.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.3f));

                TextView val = new TextView(activity);
                val.setText(df.format(bytes / factors[i]));
                val.setTextColor(activity.getColor(R.color.text_primary));
                val.setTextSize(13f);
                val.setFontFeatureSettings("tnum");
                val.setGravity(android.view.Gravity.END);
                val.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.7f));

                row.addView(u);
                row.addView(val);
                results.addView(row);
            }
        };

        input.setText("1024");
        unitBtn.setText(units[unitIndex[0]]);
        render.run();

        unitBtn.setOnClickListener(v -> {
            unitIndex[0] = (unitIndex[0] + 1) % units.length;
            unitBtn.setText(units[unitIndex[0]]);
            render.run();
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                render.run();
            }
        });
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }
}
