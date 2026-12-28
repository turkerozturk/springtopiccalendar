package com.turkerozturk.dtt.mobile;

import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import java.util.EnumMap;

/** Local still-image decoding. Scanned content never becomes an Intent. */
final class Codes {
    private Codes() {}

    static Result decode(int[] pixels, int width, int height) throws NotFoundException {
        var hints = new EnumMap<DecodeHintType,Object>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, true);
        var source = new RGBLuminanceSource(width, height, pixels);
        return new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(source)), hints);
    }

    static String append(String original, String value, boolean qr, boolean reserveFirstLine) {
        String line = value.replace("\r\n", "\n").replaceAll("\\R", "\\\\n")
                .replaceAll("\\p{Cc}", " ");
        String separator = original.isEmpty() && !reserveFirstLine ? "" :
                original.contains("\r\n") ? "\r\n\r\n" : "\n\n";
        return original + separator + (qr ? "qrcode: " : "barcode: ") + line;
    }
}
