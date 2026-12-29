package io.n2nlite;

import android.graphics.Bitmap;
import android.net.Uri;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.HashMap;
import java.util.Map;

/** QR helpers and n2nlite://join?code= parsing. */
public final class QrUtil {
    private QrUtil() {
    }

    public static String joinUri(String code) {
        return "n2nlite://join?code=" + code;
    }

    public static String parseJoinCode(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return "";
        }
        if (text.startsWith("n2nlite://")) {
            try {
                Uri uri = Uri.parse(text);
                String c = uri.getQueryParameter("code");
                if (c != null && !c.trim().isEmpty()) {
                    return c.trim();
                }
                String path = uri.getPath();
                if (path != null && path.length() > 1) {
                    return path.replace("/", "").trim();
                }
            } catch (Exception ignored) {
            }
        }
        // Allow QR payloads that are a full URL ending in /j/<code> as well.
        if (text.startsWith("http://") || text.startsWith("https://")) {
            try {
                Uri uri = Uri.parse(text);
                String c = uri.getQueryParameter("code");
                if (c != null && !c.trim().isEmpty()) {
                    return c.trim();
                }
                String path = uri.getPath();
                if (path != null && path.contains("/j/")) {
                    return path.substring(path.indexOf("/j/") + 3).trim();
                }
            } catch (Exception ignored) {
            }
        }
        return text;
    }

    public static Bitmap makeQr(String content, int size) {
        try {
            Map<EncodeHintType, Object> hints = new HashMap<>();
            hints.put(EncodeHintType.MARGIN, 1);
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            QRCodeWriter writer = new QRCodeWriter();
            com.google.zxing.common.BitMatrix matrix = writer.encode(
                    content, BarcodeFormat.QR_CODE, size, size, hints);
            int w = matrix.getWidth();
            int h = matrix.getHeight();
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                int offset = y * w;
                for (int x = 0; x < w; x++) {
                    pixels[offset + x] = matrix.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.setPixels(pixels, 0, w, 0, 0, w, h);
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }
}
