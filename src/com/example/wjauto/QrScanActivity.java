package com.example.wjauto;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** 内置扫码页：Camera2 预览 + ZXing 实时解码，识别后回传内容 */
public class QrScanActivity extends Activity {

    private TextureView preview;
    private Size previewSize;
    private TextView tip;
    private CameraDevice cam;
    private CameraCaptureSession session;
    private ImageReader reader;
    private HandlerThread bg;
    private Handler bgH;
    private volatile boolean done;
    private int sensorOrientation = 90;
    private Size analyzeSize;
    private long lastTry;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        preview = new TextureView(this);
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        tip = new TextView(this);
        tip.setText("将二维码放入画面中");
        tip.setTextSize(16);
        tip.setTextColor(0xFFFFFFFF);
        tip.setShadowLayer(4, 0, 0, 0xFF000000);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = 120;
        root.addView(tip, lp);
        setContentView(root);

        bg = new HandlerThread("qr");
        bg.start();
        bgH = new Handler(bg.getLooper());

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 7);
        } else {
            start();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (code == 7 && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) start();
        else finish();
    }

    private void start() {
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { open(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });
    }

    private void open() {
        try {
            CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            String id = cm.getCameraIdList()[0];
            CameraCharacteristics ch = cm.getCameraCharacteristics(id);
            sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) == null
                    ? 90 : ch.get(CameraCharacteristics.SENSOR_ORIENTATION);

            android.hardware.camera2.params.StreamConfigurationMap map =
                    ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);

            // 预览尺寸：按屏幕长宽比选择（传感器输出横向，使用 长边/短边 比例）
            int vw = preview.getWidth() > 0 ? preview.getWidth() : 1080;
            int vh = preview.getHeight() > 0 ? preview.getHeight() : 1920;
            double target = (double) Math.max(vw, vh) / Math.min(vw, vh);
            Size bestPreview = null;
            double bestErr = 1e9;
            for (Size sz : map.getOutputSizes(SurfaceTexture.class)) {
                double r = (double) Math.max(sz.getWidth(), sz.getHeight()) / Math.min(sz.getWidth(), sz.getHeight());
                double err = Math.abs(r - target);
                if (err < bestErr) { bestErr = err; bestPreview = sz; }
            }
            previewSize = bestPreview == null ? new Size(1280, 720) : bestPreview;

            // 解码尺寸：1280 以内取最大，兼顾识别率与 CPU 占用
            Size bestYuv = null;
            for (Size sz : map.getOutputSizes(ImageFormat.YUV_420_888)) {
                if (sz.getWidth() <= 1280 && (bestYuv == null
                        || sz.getWidth() * sz.getHeight() > bestYuv.getWidth() * bestYuv.getHeight())) {
                    bestYuv = sz;
                }
            }
            if (bestYuv == null) bestYuv = new Size(640, 480);
            analyzeSize = bestYuv;

            android.util.Log.i("qr", "preview=" + previewSize + " analyze=" + analyzeSize + " sensor=" + sensorOrientation);

            reader = ImageReader.newInstance(analyzeSize.getWidth(), analyzeSize.getHeight(),
                    ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(this::onFrame, bgH);
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) { cam = d; loop(); }
                @Override public void onDisconnected(CameraDevice d) { d.close(); }
                @Override public void onError(CameraDevice d, int e) { d.close(); finish(); }
            }, bgH);
        } catch (Exception e) {
            tip.setText("相机打开失败: " + e.getMessage());
            android.util.Log.e("qr", "open fail", e);
        }
    }

    private void loop() {
        try {
            SurfaceTexture st = preview.getSurfaceTexture();
            if (st == null) return;
            st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            Surface ps = new Surface(st);
            List<Surface> surfaces = new ArrayList<>();
            surfaces.add(ps);
            surfaces.add(reader.getSurface());
            CaptureRequest.Builder br = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            for (Surface s : surfaces) br.addTarget(s);
            br.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            cam.createCaptureSession(surfaces, new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    session = s;
                    try { s.setRepeatingRequest(br.build(), null, bgH); } catch (Exception ignored) {}
                    runOnUiThread(() -> configureTransform());
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) {}
            }, bgH);
        } catch (CameraAccessException ignored) {
        }
    }

    /** 竖屏下旋转并铺满预览缓冲区，避免拉伸变形 */
    private void configureTransform() {
        if (preview == null || previewSize == null) return;
        int vw = preview.getWidth(), vh = preview.getHeight();
        if (vw == 0 || vh == 0) return;
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        Matrix m = new Matrix();
        RectF viewRect = new RectF(0, 0, vw, vh);
        RectF bufRect = new RectF(0, 0, previewSize.getHeight(), previewSize.getWidth());
        float cx = viewRect.centerX(), cy = viewRect.centerY();
        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
            bufRect.offset(cx - bufRect.centerX(), cy - bufRect.centerY());
            m.setRectToRect(viewRect, bufRect, Matrix.ScaleToFit.FILL);
            float scale = Math.max((float) vh / previewSize.getHeight(),
                    (float) vw / previewSize.getWidth());
            m.postScale(scale, scale, cx, cy);
            m.postRotate(90 * (rotation - 2), cx, cy);
        } else if (rotation == Surface.ROTATION_180) {
            m.postRotate(180, cx, cy);
        }
        preview.setTransform(m);
    }

    private void onFrame(ImageReader r) {
        Image img = r.acquireLatestImage();
        if (img == null) return;
        try {
            long now = System.currentTimeMillis();
            if (done || now - lastTry < 180) return;
            lastTry = now;
            String text = decode(img);
            if (text != null) {
                done = true;
                Intent data = new Intent();
                data.putExtra("qr", text);
                runOnUiThread(() -> {
                    setResult(RESULT_OK, data);
                    finish();
                });
            }
        } finally {
            img.close();
        }
    }

    private String decode(Image img) {
        try {
            int w = img.getWidth(), h = img.getHeight();
            ByteBuffer buf = img.getPlanes()[0].getBuffer();
            int rowStride = img.getPlanes()[0].getRowStride();
            byte[] data = new byte[w * h];
            if (rowStride == w) {
                buf.get(data, 0, w * h);
            } else {
                int off = 0;
                for (int y = 0; y < h; y++) {
                    buf.position(y * rowStride);
                    buf.get(data, off, w);
                    off += w;
                }
            }
            Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
            hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
            MultiFormatReader mr = new MultiFormatReader();
            for (int pass = 0; pass < 2; pass++) {
                byte[] src = pass == 0 ? data : rotate90(data, w, h);
                int sw = pass == 0 ? w : h, sh = pass == 0 ? h : w;
                PlanarYUVLuminanceSource lum = new PlanarYUVLuminanceSource(src, sw, sh, 0, 0, sw, sh, false);
                try {
                    Result res = mr.decode(new BinaryBitmap(new HybridBinarizer(lum)), hints);
                    if (res != null && res.getText() != null) return res.getText();
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private byte[] rotate90(byte[] src, int w, int h) {
        byte[] out = new byte[w * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                out[x * h + (h - y - 1)] = src[y * w + x];
        return out;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try { if (session != null) session.close(); } catch (Exception ignored) {}
        try { if (cam != null) cam.close(); } catch (Exception ignored) {}
        try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        if (bg != null) bg.quitSafely();
    }
}
