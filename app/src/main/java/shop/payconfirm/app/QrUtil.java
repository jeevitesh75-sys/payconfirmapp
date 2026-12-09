package shop.payconfirm.app;

import android.graphics.Bitmap;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** Reads the text (a upi:// link) out of a QR image. */
public final class QrUtil {
    private QrUtil() {}

    public static String decode(Bitmap bmp) {
        String t = tryDecode(bmp);
        if (t != null) return t;
        // big photos sometimes fail, so try smaller copies
        int[] sizes = {1000, 700, 500};
        for (int max : sizes) {
            int w = bmp.getWidth(), h = bmp.getHeight();
            if (Math.max(w, h) <= max) continue;
            float f = (float) max / Math.max(w, h);
            Bitmap s = Bitmap.createScaledBitmap(bmp, Math.round(w * f), Math.round(h * f), true);
            t = tryDecode(s);
            if (t != null) return t;
        }
        return null;
    }

    private static String tryDecode(Bitmap bmp) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        LuminanceSource src = new RGBLuminanceSource(w, h, px);
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
        try {
            return new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(src)), hints).getText();
        } catch (Exception e) {
            try {
                return new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(src.invert())), hints).getText();
            } catch (Exception e2) {
                return null;
            }
        }
    }

    /** Returns the value of a parameter in a upi:// link, URL-decoded, or null. */
    public static String param(String upi, String key) {
        int i = upi.indexOf('?');
        if (i < 0) return null;
        for (String kv : upi.substring(i + 1).split("&")) {
            int e = kv.indexOf('=');
            if (e > 0 && kv.substring(0, e).equalsIgnoreCase(key)) {
                try { return java.net.URLDecoder.decode(kv.substring(e + 1), "UTF-8"); } catch (Exception x) { return kv.substring(e + 1); }
            }
        }
        return null;
    }
}
