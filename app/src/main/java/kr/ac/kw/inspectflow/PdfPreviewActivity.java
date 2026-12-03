package kr.ac.kw.inspectflow;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;

public final class PdfPreviewActivity extends Screen {
    private record PageImage(Bitmap bitmap, int index, int count) {}
    private ImageView image;
    private int pageIndex;
    private long inspectionId;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_pdf_preview);
        inspectionId = getIntent().getLongExtra(InspectionStore.INSPECTION_ID, -1);
        pageIndex = state == null ? 0 : state.getInt("page");
        image = findViewById(R.id.pdf_page);
        findViewById(R.id.previous_page).setOnClickListener(view -> showPage(pageIndex - 1));
        findViewById(R.id.next_page).setOnClickListener(view -> showPage(pageIndex + 1));
        image.post(() -> showPage(pageIndex));
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("page", pageIndex);
        super.onSaveInstanceState(state);
    }

    private void showPage(int requested) {
        int width = Math.min(1920, Math.max(image.getWidth(), 600));
        work("PDF를 여는 중…", () -> render(requested, width), page -> {
            pageIndex = page.index();
            image.setImageBitmap(page.bitmap());
            String position = getString(R.string.page_position, pageIndex + 1, page.count());
            image.setContentDescription(getString(R.string.preview_pdf) + " · " + position);
            ((TextView) findViewById(R.id.page_position)).setText(position);
            ((ScrollView) findViewById(R.id.page_scroll)).scrollTo(0, 0);
            findViewById(R.id.previous_page).setEnabled(pageIndex > 0);
            findViewById(R.id.next_page).setEnabled(pageIndex + 1 < page.count());
        });
    }

    private PageImage render(int requested, int width) throws IOException {
        for (InspectionStore.Report report : store.reports(inspectionId, true)) {
            String format = getIntent().getStringExtra("report_format");
            if (!(format == null ? "pdf" : format).equals(report.format())) continue;
            File file = AppFiles.file(this, "reports", report.file());
            if (!file.isFile()) break;
            try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
                 PdfRenderer renderer = new PdfRenderer(descriptor)) {
                int count = renderer.getPageCount();
                if (count < 1) break;
                int index = Math.max(0, Math.min(requested, count - 1));
                try (PdfRenderer.Page page = renderer.openPage(index)) {
                    int height = Math.round(width * (float) page.getHeight() / page.getWidth());
                    Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    bitmap.eraseColor(Color.WHITE);
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    return new PageImage(bitmap, index, count);
                }
            }
        }
        throw new IOException("이 점검의 PDF를 다시 저장한 뒤 열어 주세요.");
    }
}
