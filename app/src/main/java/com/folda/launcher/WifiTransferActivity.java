package com.folda.launcher;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.util.ArrayList;
import java.util.List;

/** Local Wi-Fi Transfer Activity: shares picked SAF files over LAN with generated QR code. */
public final class WifiTransferActivity extends FoldaBaseActivity {
    private static final int REQ_PICK = 951;

    private View root;
    private View activePanel;
    private View stopBtn;
    private ImageView qrImage;
    private TextView urlView;
    private TextView statsView;

    private LocalHttpFileServer server;
    private String currentUrl = "";
    private int currentFileCount = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_wifi_transfer);

        root = findViewById(R.id.wifi_root);
        activePanel = findViewById(R.id.wifi_active_panel);
        stopBtn = findViewById(R.id.wifi_btn_stop);
        qrImage = findViewById(R.id.wifi_qr_image);
        urlView = findViewById(R.id.wifi_url);
        statsView = findViewById(R.id.wifi_stats);

        FoldaUiKit.applyEdgeToEdgePadding(root, 0, 0, 0, 0);
        FoldaUiKit.applyWeight(findViewById(R.id.wifi_title), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.wifi_btn_pick), 600);

        findViewById(R.id.wifi_btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.wifi_btn_pick).setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(intent, REQ_PICK);
        });
        stopBtn.setOnClickListener(v -> stopServer());
        findViewById(R.id.wifi_btn_copy).setOnClickListener(v ->
                FoldaToolDialogs.copyToClipboard(this, "FOLDA Wi-Fi", currentUrl));

        PrefsStore.recordRecentTool(this, "wifi");
    }

    private void startServer(List<SafFileHelper.DocEntry> files) {
        stopServer();
        currentFileCount = files.size();
        AsyncTaskRunner.runBackground(() -> {
            try {
                LocalHttpFileServer s = new LocalHttpFileServer(this, files,
                        served -> statsView.setText(getString(R.string.wifi_stats, currentFileCount, served)));
                String url = s.start();
                Bitmap qr = generateQrBitmap(url, 480);
                AsyncTaskRunner.runOnMain(() -> {
                    server = s;
                    currentUrl = url;
                    urlView.setText(url);
                    statsView.setText(getString(R.string.wifi_stats, currentFileCount, 0));
                    if (qr != null) qrImage.setImageBitmap(qr);
                    activePanel.setVisibility(View.VISIBLE);
                    stopBtn.setVisibility(View.VISIBLE);
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> toast(getString(R.string.action_error, e.getMessage())));
            }
        });
    }

    private void stopServer() {
        if (server != null) {
            server.stop();
            server = null;
        }
        activePanel.setVisibility(View.GONE);
        stopBtn.setVisibility(View.GONE);
    }

    private static Bitmap generateQrBitmap(String text, int size) {
        try {
            BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size);
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565);
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    bmp.setPixel(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
                }
            }
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    protected void onDestroy() {
        stopServer();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK || resultCode != Activity.RESULT_OK || data == null) return;
        List<SafFileHelper.DocEntry> files = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) {
                    SafFileHelper.DocEntry e = SafFileHelper.querySingleDocument(this, u);
                    if (e != null && !e.isDirectory) files.add(e);
                }
            }
        } else if (data.getData() != null) {
            SafFileHelper.DocEntry e = SafFileHelper.querySingleDocument(this, data.getData());
            if (e != null && !e.isDirectory) files.add(e);
        }
        if (!files.isEmpty()) startServer(files);
    }
}
