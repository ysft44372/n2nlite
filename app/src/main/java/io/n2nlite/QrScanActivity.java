package io.n2nlite;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/** Camera2 + ZXing QR scanner (no AndroidX dependency). */
public class QrScanActivity extends Activity {
    private static final int REQ_CAMERA = 2001;

    private TextureView textureView;
    private TextView hintView;
    private HandlerThread bgThread;
    private Handler bgHandler;
    private CameraManager cameraManager;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader imageReader;
    private String cameraId;
    private final AtomicBoolean decoding = new AtomicBoolean(false);
    private boolean finishedResult = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        textureView = new TextureView(this);
        root.addView(textureView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        hintView = new TextView(this);
        hintView.setText("QR kodu kameraya tutun");
        hintView.setTextColor(Color.WHITE);
        hintView.setTextSize(18);
        hintView.setGravity(Gravity.CENTER);
        hintView.setBackgroundColor(0x88000000);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM;
        root.addView(hintView, lp);
        setContentView(root);

        cameraManager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        bgThread = new HandlerThread("qr-camera");
        bgThread.start();
        bgHandler = new Handler(bgThread.getLooper());

        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                if (width > 0 && height > 0) {
                    surface.setDefaultBufferSize(width, height);
                }
                ensurePermissionAndOpen();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surface) {
            }
        });

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            ensurePermissionAndOpen();
        } else {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                ensurePermissionAndOpen();
            } else {
                Toast.makeText(this, "QR taramak için kamera izni gerekli", Toast.LENGTH_LONG).show();
                finish();
            }
        }
    }

    private void ensurePermissionAndOpen() {
        if (textureView == null || !textureView.isAvailable() || cameraDevice != null) {
            return;
        }
        try {
            if (cameraId == null) {
                cameraId = pickCamera();
            }
            if (cameraId == null) {
                Toast.makeText(this, "Kamera bulunamadı", Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            cameraManager.openCamera(cameraId, cameraStateCallback, bgHandler);
        } catch (Exception e) {
            Toast.makeText(this, "Kamera açılamadı: " + e.getMessage(), Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private String pickCamera() throws CameraAccessException {
        String fallback = null;
        for (String id : cameraManager.getCameraIdList()) {
            CameraCharacteristics ch = cameraManager.getCameraCharacteristics(id);
            Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
            if (fallback == null) {
                fallback = id;
            }
            if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                return id;
            }
        }
        return fallback;
    }

    private final CameraDevice.StateCallback cameraStateCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(CameraDevice camera) {
            cameraDevice = camera;
            try {
                startPreviewAndAnalysis(camera);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    Toast.makeText(QrScanActivity.this, "Kamera başlatılamadı: " + e.getMessage(),
                            Toast.LENGTH_LONG).show();
                    finish();
                });
            }
        }

        @Override
        public void onDisconnected(CameraDevice camera) {
            camera.close();
            cameraDevice = null;
        }

        @Override
        public void onError(CameraDevice camera, int error) {
            camera.close();
            cameraDevice = null;
            runOnUiThread(() -> {
                Toast.makeText(QrScanActivity.this, "Kamera hatası: " + error, Toast.LENGTH_LONG).show();
                finish();
            });
        }
    };

    private void startPreviewAndAnalysis(CameraDevice camera) throws Exception {
        SurfaceTexture st = textureView.getSurfaceTexture();
        if (st == null) {
            return;
        }
        Surface previewSurface = new Surface(st);
        Size analysisSize = chooseAnalysisSize(camera);
        imageReader = ImageReader.newInstance(analysisSize.getWidth(), analysisSize.getHeight(),
                android.graphics.ImageFormat.YUV_420_888, 2);
        imageReader.setOnImageAvailableListener(reader -> {
            Image image = null;
            try {
                image = reader.acquireLatestImage();
                if (image == null || finishedResult || !decoding.compareAndSet(false, true)) {
                    return;
                }
                byte[] luminance = yuvToLuminance(image);
                int w = image.getWidth();
                int h = image.getHeight();
                bgHandler.post(() -> decodeLuminance(luminance, w, h));
            } catch (Exception ignored) {
                decoding.set(false);
            } finally {
                if (image != null) {
                    image.close();
                }
            }
        }, bgHandler);

        camera.createCaptureSession(
                Arrays.asList(previewSurface, imageReader.getSurface()),
                new CameraCaptureSession.StateCallback() {
                    @Override
                    public void onConfigured(CameraCaptureSession session) {
                        captureSession = session;
                        try {
                            CaptureRequest.Builder b = camera.createCaptureRequest(
                                    CameraDevice.TEMPLATE_PREVIEW);
                            b.addTarget(previewSurface);
                            b.addTarget(imageReader.getSurface());
                            b.set(CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                            captureSession.setRepeatingRequest(b.build(), null, bgHandler);
                        } catch (Exception e) {
                            runOnUiThread(() -> Toast.makeText(QrScanActivity.this,
                                    "Önizleme hatası: " + e.getMessage(), Toast.LENGTH_LONG).show());
                        }
                    }

                    @Override
                    public void onConfigureFailed(CameraCaptureSession session) {
                        runOnUiThread(() -> Toast.makeText(QrScanActivity.this,
                                "Kamera oturumu kurulamadı", Toast.LENGTH_LONG).show());
                    }
                }, bgHandler);
    }

    private Size chooseAnalysisSize(CameraDevice camera) {
        try {
            CameraCharacteristics ch = cameraManager.getCameraCharacteristics(camera.getId());
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map != null) {
                Size[] sizes = map.getOutputSizes(android.graphics.ImageFormat.YUV_420_888);
                if (sizes != null && sizes.length > 0) {
                    Size best = sizes[0];
                    long bestScore = Long.MAX_VALUE;
                    for (Size s : sizes) {
                        long area = (long) s.getWidth() * s.getHeight();
                        // Prefer around 1280x720 for reliable QR decoding.
                        if (area >= 640 * 480 && area <= 1920 * 1080) {
                            long score = Math.abs(area - 1280L * 720L);
                            if (score < bestScore) {
                                bestScore = score;
                                best = s;
                            }
                        }
                    }
                    return best;
                }
            }
        } catch (Exception ignored) {
        }
        return new Size(1280, 720);
    }

    private static byte[] yuvToLuminance(Image image) {
        int w = image.getWidth();
        int h = image.getHeight();
        byte[] out = new byte[w * h];
        Image.Plane plane = image.getPlanes()[0];
        ByteBuffer buffer = plane.getBuffer();
        int rowStride = plane.getRowStride();
        int pixelStride = plane.getPixelStride();
        int pos = 0;
        for (int y = 0; y < h; y++) {
            int rowStart = y * rowStride;
            if (pixelStride == 1) {
                int len = Math.min(w, buffer.limit() - rowStart);
                if (len > 0) {
                    buffer.position(rowStart);
                    buffer.get(out, pos, len);
                }
            } else {
                for (int x = 0; x < w; x++) {
                    int idx = rowStart + x * pixelStride;
                    out[pos + x] = idx < buffer.limit() ? buffer.get(idx) : 0;
                }
            }
            pos += w;
        }
        return out;
    }

    private void decodeLuminance(byte[] data, int width, int height) {
        try {
            PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(
                    data, width, height, 0, 0, width, height, false);
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
            Result result = new QRCodeReader().decode(bitmap);
            if (result != null && result.getText() != null && !finishedResult) {
                finishedResult = true;
                runOnUiThread(() -> {
                    Intent out = new Intent();
                    out.putExtra("code", QrUtil.parseJoinCode(result.getText()));
                    out.putExtra("raw", result.getText());
                    setResult(RESULT_OK, out);
                    finish();
                });
            }
        } catch (Exception ignored) {
        } finally {
            decoding.set(false);
        }
    }

    private void closeCamera() {
        try {
            if (captureSession != null) {
                captureSession.close();
                captureSession = null;
            }
        } catch (Exception ignored) {
        }
        try {
            if (cameraDevice != null) {
                cameraDevice.close();
                cameraDevice = null;
            }
        } catch (Exception ignored) {
        }
        try {
            if (imageReader != null) {
                imageReader.close();
                imageReader = null;
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onPause() {
        closeCamera();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        closeCamera();
        if (bgThread != null) {
            bgThread.quitSafely();
        }
        super.onDestroy();
    }
}
