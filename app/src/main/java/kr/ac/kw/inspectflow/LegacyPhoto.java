package kr.ac.kw.inspectflow;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.IOException;
import java.io.InputStream;

final class LegacyPhoto {
    private LegacyPhoto() {}

    static Bitmap decode(Context context, Uri uri, int maxSide) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(input, null, options);
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("읽을 수 없는 사진입니다.");
        int sample = 1;
        while (Math.max(options.outWidth, options.outHeight) / sample > maxSide) sample *= 2;
        options.inSampleSize = sample;
        options.inJustDecodeBounds = false;
        Bitmap bitmap;
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            bitmap = BitmapFactory.decodeStream(input, null, options);
        }
        if (bitmap == null) throw new IOException("사진을 열 수 없습니다.");
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input != null) orientation = new ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException ignored) {
            // Formats without EXIF retain their decoded orientation.
        }
        Matrix transform = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> transform.setScale(-1, 1);
            case ExifInterface.ORIENTATION_ROTATE_180 -> transform.setRotate(180);
            case ExifInterface.ORIENTATION_FLIP_VERTICAL -> transform.setScale(1, -1);
            case ExifInterface.ORIENTATION_TRANSPOSE -> { transform.setRotate(90); transform.postScale(-1, 1); }
            case ExifInterface.ORIENTATION_ROTATE_90 -> transform.setRotate(90);
            case ExifInterface.ORIENTATION_TRANSVERSE -> { transform.setRotate(270); transform.postScale(-1, 1); }
            case ExifInterface.ORIENTATION_ROTATE_270 -> transform.setRotate(270);
            default -> { return bitmap; }
        }
        Bitmap corrected = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), transform, true);
        if (corrected != bitmap) bitmap.recycle();
        return corrected;
    }
}
