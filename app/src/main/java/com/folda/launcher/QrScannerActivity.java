package com.folda.launcher;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.hardware.Camera;
import android.net.Uri;
import android.os.Bundle;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.TextView;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.io.InputStream;

/** Offline QR & Barcode scanner powered by ZXing core (live camera + image picker). */
@SuppressWarnings("deprecation")
public final class QrScannerActivity extends FoldaBaseActivity implements SurfaceHolder.Callback, Camera.PreviewCallback {
    private static final int REQ_CAMERA = 901;
    private static final int REQ_PICK_IMAGE = 902;

    private View root;
    private SurfaceView surfaceView;
    private TextView statusView;
    private View permBtn;
    private View resultPanel;
    private TextView resultText;
    private View openUrlBtn;

    private Camera camera;
    private final MultiFormatReader reader = new MultiFormatReader();
    private long lastDecodeMs = 0L;
    private String lastResult = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_qr_scanner);

        root = findViewById(R.id.qr_root);
        surfaceView = findViewById(R.id.qr_surface);
        statusView = findViewById(R.id.qr_status);
        permBtn = findViewById(R.id.qr_btn_request_perm);
        resultPanel = findViewById(R.id.qr_result_panel);
        resultText = findViewById(R.id.qr_result_text);
        openUrlBtn = findViewById(R.id.qr_btn_open_url);

        FoldaUiKit.applyEdgeToEdgePadding(root, 0, 0, 0, 0);
        FoldaUiKit.applyWeight(findViewById(R.id.qr_title), 600);

        findViewById(R.id.qr_btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.qr_btn_pick_image).setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            startActivityForResult(intent, REQ_PICK_IMAGE);
        });
        permBtn.setOnClickListener(v -> requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA));

        findViewById(R.id.qr_btn_copy).setOnClickListener(v ->
                FoldaToolDialogs.copyToClipboard(this, "QR", lastResult));
        findViewById(R.id.qr_btn_share).setOnClickListener(v -> {
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT, lastResult);
            startActivity(Intent.createChooser(share, getString(R.string.action_share)));
        });
        openUrlBtn.setOnClickListener(v -> FoldaDialogs.showConfirmDialog(
                this, root,
                getString(R.string.action_open),
                lastResult,
                getString(R.string.action_open),
                false,
                () -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(lastResult)));
                    } catch (Exception e) {
                        toast(getString(R.string.action_error, e.getMessage()));
                    }
                }));

        surfaceView.getHolder().addCallback(this);
        PrefsStore.recordRecentTool(this, "qr");
        checkCameraPermission();
    }

    private void checkCameraPermission() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            permBtn.setVisibility(View.GONE);
            statusView.setVisibility(View.GONE);
            surfaceView.setVisibility(View.VISIBLE);
        } else {
            surfaceView.setVisibility(View.GONE);
            statusView.setVisibility(View.VISIBLE);
            permBtn.setVisibility(View.VISIBLE);
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                permBtn.setVisibility(View.GONE);
                statusView.setVisibility(View.GONE);
                surfaceView.setVisibility(View.VISIBLE);
            } else {
                statusView.setText(R.string.qr_camera_denied);
                permBtn.setVisibility(View.VISIBLE);
            }
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        try {
            camera = Camera.open();
            camera.setDisplayOrientation(90);
            camera.setPreviewDisplay(holder);
            camera.setPreviewCallback(this);
            Camera.Parameters params = camera.getParameters();
            if (params.getSupportedFocusModes() != null
                    && params.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
                camera.setParameters(params);
            }
            camera.startPreview();
        } catch (Exception e) {
            statusView.setText(getString(R.string.action_error, e.getMessage()));
            statusView.setVisibility(View.VISIBLE);
        }
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        releaseCamera();
    }

    @Override
    public void onPreviewFrame(byte[] data, Camera cam) {
        long now = System.currentTimeMillis();
        if (now - lastDecodeMs < 350L || data == null) return;
        lastDecodeMs = now;
        try {
            Camera.Size size = cam.getParameters().getPreviewSize();
            PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(
                    data, size.width, size.height, 0, 0, size.width, size.height, false);
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
            Result result = reader.decode(bitmap);
            if (result != null && result.getText() != null && !result.getText().equals(lastResult)) {
                showResult(result.getText());
            }
        } catch (Exception ignored) {
        } finally {
            reader.reset();
        }
    }

    private void decodeFromImage(Uri uri) {
        AsyncTaskRunner.runBackground(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new Exception("Stream unavailable");
                Bitmap bmp = BitmapFactory.decodeStream(in);
                if (bmp == null) throw new Exception("Invalid image");
                int w = bmp.getWidth();
                int h = bmp.getHeight();
                int[] pixels = new int[w * h];
                bmp.getPixels(pixels, 0, w, 0, 0, w, h);
                bmp.recycle();
                RGBLuminanceSource src = new RGBLuminanceSource(w, h, pixels);
                BinaryBitmap bb = new BinaryBitmap(new HybridBinarizer(src));
                Result res = reader.decode(bb);
                reader.reset();
                String text = res.getText();
                AsyncTaskRunner.runOnMain(() -> showResult(text));
            } catch (Exception e) {
                reader.reset();
                AsyncTaskRunner.runOnMain(() -> toast(R.string.qr_not_found));
            }
        });
    }

    private void showResult(String value) {
        lastResult = value == null ? "" : value.trim();
        resultText.setText(lastResult);
        resultPanel.setVisibility(View.VISIBLE);
        boolean isUrl = lastResult.startsWith("http://") || lastResult.startsWith("https://");
        openUrlBtn.setVisibility(isUrl ? View.VISIBLE : View.GONE);
        FoldaUiKit.hapticTap(resultPanel);
    }

    private void releaseCamera() {
        if (camera != null) {
            try {
                camera.setPreviewCallback(null);
                camera.stopPreview();
                camera.release();
            } catch (Exception ignored) {
            }
            camera = null;
        }
    }

    @Override
    protected void onPause() {
        releaseCamera();
        super.onPause();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_IMAGE && resultCode == Activity.RESULT_OK
                && data != null && data.getData() != null) {
            decodeFromImage(data.getData());
        }
    }
}
