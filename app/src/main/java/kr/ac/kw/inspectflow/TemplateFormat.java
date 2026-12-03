package kr.ac.kw.inspectflow;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.zip.ZipFile;

enum TemplateFormat {
    DOCX("docx", AppFiles.DOCX), HWP("hwp", "application/x-hwp"), HWPX("hwpx", "application/hwp+zip");

    final String extension;
    final String mime;
    TemplateFormat(String extension, String mime) { this.extension = extension; this.mime = mime; }

    // 파일 헤더와 내부 경로로 양식 형식을 판별한다.
    static TemplateFormat detect(File file) throws IOException {
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
            if (file.length() >= 8 && in.readLong() == 0xd0cf11e0a1b11ae1L) return HWP;
        }
        try (ZipFile zip = new ZipFile(file)) {
            if (zip.getEntry("Contents/content.hpf") != null) return HWPX;
            if (zip.getEntry("word/document.xml") != null) return DOCX;
        } catch (java.util.zip.ZipException e) {
            throw new IOException("DOCX, HWPX 또는 한글 5.x HWP 점검표를 선택하세요.", e);
        }
        throw new IOException("지원하는 점검표 형식은 DOCX, HWPX, HWP입니다.");
    }

    static TemplateFormat stored(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".hwpx")) return HWPX;
        if (lower.endsWith(".hwp")) return HWP;
        return DOCX;
    }

    DocxTemplate.Preview read(File file) throws IOException {
        return switch (this) {
            case HWP -> HwpTemplate.read(file);
            case HWPX -> HwpxTemplate.read(file);
            case DOCX -> DocxTemplate.read(file);
        };
    }
}
