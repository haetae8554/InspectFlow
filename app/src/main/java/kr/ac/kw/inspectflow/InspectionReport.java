package kr.ac.kw.inspectflow;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class InspectionReport {
    private InspectionReport() {}

    static void filledTemplate(File template, File output, InspectionStore.Inspection inspection,
                     List<InspectionStore.Entry> entries, List<File> photos) throws IOException {
        // 입력값을 원본 셀 주소에 맞춰 기록한다.
        Map<String, String> values = new LinkedHashMap<>();
        boolean noteMapped = false;
        for (InspectionStore.Entry entry : entries) {
            InspectionStore.Field field = entry.field();
            String value = switch (field.kind()) {
                case SITE -> inspection.site();
                case INSPECTOR -> inspection.inspector();
                case INSPECTION_DATE -> inspection.date();
                case NOTE -> inspection.note();
                default -> entry.value();
            };
            if (field.kind() == InspectionStore.Kind.CHOICE) {
                for (InspectionStore.Option option : field.options())
                    values.put(option.cell(), option.label().equals(value) ? "○" : "");
            } else values.put(field.cell(), value);
            noteMapped |= field.kind() == InspectionStore.Kind.NOTE;
        }
        String note = noteMapped ? "" : inspection.note();
        switch (TemplateFormat.stored(template.getName())) {
            case DOCX -> DocxTemplate.write(template, output, values, note, photos);
            case HWP -> HwpTemplate.write(template, output, values, note, photos);
            case HWPX -> HwpxTemplate.write(template, output, values, note);
        }
    }

    static void exportForm(String target, File template, File output, File cache, InspectionStore.Inspection inspection,
                           List<InspectionStore.Entry> entries, List<File> photos) throws IOException {
        TemplateFormat original = TemplateFormat.stored(template.getName());
        if (original.extension.equals(target)) {
            filledTemplate(template, output, inspection, entries, photos);
            return;
        }
        // 형식을 바꿀 때는 값을 채운 원본 사본을 변환한다.
        File filled = File.createTempFile("filled-form-", "." + original.extension, cache);
        try {
            filledTemplate(template, filled, inspection, entries, java.util.Collections.emptyList());
            FormDocument document = HangulPage.forExport(filled);
            document.appendPhotos(photos);
            switch (target) {
                case "hwp" -> HwpFormWriter.write(document, output);
                case "docx" -> WordFormWriter.write(document, output);
                case "form_pdf" -> FormPdfWriter.write(document, output);
                default -> throw new IOException("지원하지 않는 내보내기 형식입니다.");
            }
        } finally { filled.delete(); }
    }

    static void pdf(File output, InspectionStore.Inspection inspection, List<InspectionStore.Entry> entries,
                    List<File> photos) throws IOException {
        PdfDocument document = new PdfDocument();
        try {
            Pages pages = new Pages(document);
            try {
                pages.text("점검 결과 보고서", 24, true);
                pages.text(inspection.templateName(), 12, false);
                pages.text("시설명  " + inspection.site() + "\n점검자  " + inspection.inspector()
                        + "\n점검일  " + inspection.date(), 12, false);
                pages.text(inspection.progress() + "    주의·수리요 " + inspection.repair() + "    불량·부적합 " + inspection.bad(),
                        12, true);
                boolean heading = false;
                for (InspectionStore.Entry entry : entries) {
                    if (!entry.field().kind().manual()) continue;
                    if (!heading) {
                        pages.text("점검 항목", 16, true);
                        heading = true;
                    }
                    pages.text(entry.field().name() + "  ·  " + display(entry), 12, false);
                }
                pages.text("특이사항", 16, true);
                pages.text(inspection.note().isEmpty() ? "없음" : inspection.note(), 12, false);
                for (int index = 0; index < photos.size(); index++) pages.photo(photos.get(index), index + 1);
            } finally {
                pages.finish();
            }
            try (FileOutputStream out = new FileOutputStream(output)) {
                document.writeTo(out);
            }
        } finally {
            document.close();
        }
    }

    static String display(InspectionStore.Entry entry) {
        if (entry.value().isEmpty()) return entry.field().kind() == InspectionStore.Kind.VERDICT ? "미점검" : "미입력";
        if (entry.field().kind() == InspectionStore.Kind.VERDICT) {
            return switch (entry.value()) {
                case "○" -> "○ 양호";
                case "△" -> "△ 수리요";
                case "X" -> "X 불량";
                default -> entry.value();
            };
        }
        return entry.value() + (entry.field().unit().isEmpty() ? "" : " " + entry.field().unit());
    }

    private static final class Pages {
        private static final int WIDTH = 595;
        private static final int HEIGHT = 842;
        private static final int MARGIN = 44;
        private static final int LIMIT = HEIGHT - 52;
        private final PdfDocument document;
        private PdfDocument.Page page;
        private int pageNumber;
        private int y;

        Pages(PdfDocument document) {
            this.document = document;
            newPage();
        }

        void text(String text, int size, boolean bold) {
            TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            paint.setTextSize(size);
            paint.setColor(Color.BLACK);
            paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            StaticLayout layout = StaticLayout.Builder.obtain(text, 0, text.length(), paint, WIDTH - 2 * MARGIN)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(3, 1).build();
            int first = 0;
            while (first < layout.getLineCount()) {
                int sourceTop = layout.getLineTop(first);
                int end = first;
                while (end < layout.getLineCount() && y + layout.getLineBottom(end) - sourceTop <= LIMIT) end++;
                if (end == first) {
                    newPage();
                    continue;
                }
                int height = layout.getLineBottom(end - 1) - sourceTop;
                Canvas canvas = page.getCanvas();
                canvas.save();
                canvas.clipRect(MARGIN, y, WIDTH - MARGIN, y + height);
                canvas.translate(MARGIN, y - sourceTop);
                layout.draw(canvas);
                canvas.restore();
                y += height;
                first = end;
                if (first < layout.getLineCount()) newPage();
            }
            y += bold ? 10 : 6;
        }

        void photo(File file, int index) throws IOException {
            Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (bitmap == null) throw new IOException("첨부 사진을 읽을 수 없습니다.");
            double scale = Math.min((double) (WIDTH - 2 * MARGIN) / bitmap.getWidth(), 345.0 / bitmap.getHeight());
            int width = (int) (bitmap.getWidth() * scale);
            int height = (int) (bitmap.getHeight() * scale);
            if (y + height + 40 + (index == 1 ? 36 : 0) > LIMIT) newPage();
            if (index == 1) text("첨부 사진", 16, true);
            text("사진 " + index, 11, false);
            page.getCanvas().drawBitmap(bitmap, null, new RectF(MARGIN, y, MARGIN + width, y + height),
                    new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
            y += height + 14;
        }

        private void newPage() {
            finish();
            page = document.startPage(new PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, ++pageNumber).create());
            y = MARGIN;
        }

        void finish() {
            if (page == null) return;
            Paint footer = new Paint(Paint.ANTI_ALIAS_FLAG);
            footer.setColor(0xff4f606c);
            footer.setTextSize(10);
            footer.setTextAlign(Paint.Align.CENTER);
            page.getCanvas().drawText(Integer.toString(pageNumber), WIDTH / 2f, HEIGHT - 27, footer);
            document.finishPage(page);
            page = null;
        }
    }
}
