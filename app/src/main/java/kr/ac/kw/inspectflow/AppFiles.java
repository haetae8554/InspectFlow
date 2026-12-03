package kr.ac.kw.inspectflow;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

final class AppFiles {
    static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    static final String PDF = "application/pdf";
    static final long MAX_DOCX = 24L * 1024 * 1024;
    private static final int PHOTO_SIDE = 1200;

    private AppFiles() {}

    static boolean externalContent(Context context, Uri uri) {
        return uri != null && isExternalProvider(uri.getScheme(), uri.getAuthority(), context.getPackageName() + ".files");
    }

    static boolean isExternalProvider(String scheme, String authority, String ownProvider) {
        if (!"content".equals(scheme) || authority == null) return false;
        // 업무 프로필 URI의 사용자 번호를 제외하고 공급자를 비교한다.
        String provider = authority.substring(authority.lastIndexOf('@') + 1);
        return !provider.isEmpty() && !ownProvider.equalsIgnoreCase(provider);
    }

    static File file(Context context, String folder, String name) {
        return new File(new File(context.getFilesDir(), folder), name);
    }

    static File newFile(Context context, String folder, String suffix) throws IOException {
        File file = file(context, folder, UUID.randomUUID() + suffix);
        File parent = file.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("앱 저장 폴더를 만들지 못했습니다.");
        }
        return file;
    }

    static String name(Context context, Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null) {
                String displayName = cursor.getString(0).replaceFirst("(?i)\\.(?:docx|hwpx?)$", "").trim();
                if (!displayName.isEmpty()) return displayName.substring(0, Math.min(100, displayName.length()));
            }
        } catch (RuntimeException ignored) {
            // Some document providers expose the stream but omit optional metadata.
        }
        return "가져온 점검표";
    }

    static void copy(InputStream input, OutputStream output, long maxBytes) throws IOException {
        if (input == null || output == null) throw new IOException("파일을 열 수 없습니다.");
        byte[] buffer = new byte[8192];
        long bytes = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            bytes += count;
            if (bytes > maxBytes) throw new IOException("지원하는 파일 크기를 초과했습니다.");
            output.write(buffer, 0, count);
        }
    }

    static void savePhoto(Context context, Uri uri, File destination) throws IOException {
        Bitmap bitmap;
        if (Build.VERSION.SDK_INT >= 28) {
            bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.getContentResolver(), uri),
                    (decoder, info, source) -> {
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        int largest = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                        decoder.setTargetSampleSize(Math.max(1, (largest + PHOTO_SIDE - 1) / PHOTO_SIDE));
                    });
        } else {
            bitmap = LegacyPhoto.decode(context, uri, PHOTO_SIDE);
        }
        try (FileOutputStream out = new FileOutputStream(destination)) {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)) {
                throw new IOException("사진을 저장하지 못했습니다.");
            }
        } finally {
            bitmap.recycle();
        }
    }
}
