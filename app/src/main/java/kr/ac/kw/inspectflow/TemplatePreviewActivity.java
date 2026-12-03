package kr.ac.kw.inspectflow;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;

/** The import preview displays the source document before a new inspection is created. */
public final class TemplatePreviewActivity extends Screen {
    private InspectionStore.Template template;
    private long area;
    private Button start;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_template_preview);
        try {
            template = store.template(getIntent().getLongExtra(InspectionStore.TEMPLATE_ID, -1));
        } catch (IllegalArgumentException e) {
            error(e).setOnDismissListener(d -> finish());
            return;
        }
        area = store.zones.active().id();
        setTitle(template.name());
        FrameLayout frame = findViewById(R.id.import_preview);
        PaperView page = new PaperView(this, null, null);
        frame.addView(page);
        findViewById(R.id.import_mapping).setOnClickListener(v ->
                go(MappingActivity.class, InspectionStore.TEMPLATE_ID, template.id()));
        start = findViewById(R.id.begin_inspection);
        start.setOnClickListener(v -> {
            try {
                long id = store.startInspection(template.id(), area);
                go(InspectionActivity.class, InspectionStore.INSPECTION_ID, id);
                finish();
            } catch (RuntimeException e) { error(e); }
        });
        File source = AppFiles.file(this, "templates", template.file());
        FILE_IO.execute(() -> {
            try {
                var doc = HangulPage.read(source);
                runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) page.show(doc); });
            } catch (IOException e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    page.setVisibility(View.GONE);
                    ((TextView)findViewById(R.id.preview_unavailable)).setVisibility(View.VISIBLE);
                });
            }
        });
    }

    @Override protected void onResume() {
        super.onResume();
        if (start != null) start.setEnabled(store.template(template.id()).mapped() > 0);
    }
}
