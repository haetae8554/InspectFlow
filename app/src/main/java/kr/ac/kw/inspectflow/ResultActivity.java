package kr.ac.kw.inspectflow;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public final class ResultActivity extends Screen {
    private record Issue(String key, String label) {}
    private static final int SAVE_TEMPLATE = 301;
    private static final int SAVE_PDF = 302; // Existing summary PDF
    private static final int SAVE_HWP = 303, SAVE_DOCX = 304, SAVE_FORM_PDF = 305;
    private long inspectionId;
    private InspectionStore.Inspection inspection;
    private List<InspectionStore.Entry> entries;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("점검 결과");
        setContentView(R.layout.activity_result);
        inspectionId = getIntent().getLongExtra(InspectionStore.INSPECTION_ID, -1);
        findViewById(R.id.mark_complete).setOnClickListener(view -> complete());
        findViewById(R.id.export_form).setOnClickListener(view -> chooseFormat());
        findViewById(R.id.save_pdf).setOnClickListener(view -> pickSave(SAVE_PDF));
        findViewById(R.id.share_report).setOnClickListener(view -> chooseReport());
    }

    @Override protected void onResume() {
        super.onResume();
        try {
            refresh();
        } catch (IllegalArgumentException error) {
            error(error);
        }
    }

    private void refresh() {
        inspection = store.inspection(inspectionId);
        entries = store.entries(inspectionId);
        LinearLayout details = findViewById(R.id.result_details);
        details.removeAllViews();
        title(details, inspection.title());
        paragraph(details, inspection.templateName() + " · " + inspection.date()
                + "\n점검자 " + (inspection.inspector().isEmpty() ? "미입력" : inspection.inspector()));
        paragraph(details, (inspection.complete() ? "완료" : "작성 중") + " · " + inspection.progress()
                + "\n주의·수리요 " + inspection.repair() + " · 불량·부적합 " + inspection.bad());

        List<Issue> issues = new ArrayList<>();
        if (inspection.site().isEmpty()) issues.add(new Issue("site", "시설명"));
        if (inspection.date().isEmpty()) issues.add(new Issue("date", "점검일"));
        if (inspection.inspector().isEmpty()) issues.add(new Issue("inspector", "점검자"));
        for (InspectionStore.Entry entry : entries) {
            InspectionStore.Field field = entry.field();
            if (field.kind().manual() && (field.required() || !entry.value().isEmpty()) && !field.valid(entry.value())) {
                issues.add(new Issue(field.cell(), field.name() + (entry.value().isEmpty() ? "" : " · 형식 확인")));
            }
        }
        String[] labels = issues.stream().map(Issue::label).toArray(String[]::new);
        if (!issues.isEmpty()) {
            title(details, "확인이 필요한 항목");
            paragraph(details, String.join(", ", labels));
        }
        List<InspectionStore.Report> reports = availableReports();
        if (!reports.isEmpty()) {
            title(details, "저장한 문서");
            for (InspectionStore.Report report : reports) {
                String label = formatLabel(report.format());
                if ("pdf".equals(report.format()) || "form_pdf".equals(report.format())) {
                    Button preview = new Button(this);
                    preview.setText(label + " 보기");
                    preview.setOnClickListener(view -> startActivity(new Intent(this, PdfPreviewActivity.class)
                            .putExtra(InspectionStore.INSPECTION_ID, inspectionId).putExtra("report_format", report.format())));
                    details.addView(preview);
                } else if ("hwp".equals(report.format()) || "hwpx".equals(report.format()) || "docx".equals(report.format())) {
                    Button open = new Button(this);
                    open.setText("저장한 " + label + " 열기");
                    open.setOnClickListener(view -> openHangul(report));
                    details.addView(open);
                }
            }
        }
        title(details, "점검 항목");
        for (InspectionStore.Entry entry : entries) {
            if (entry.field().kind().manual()) paragraph(details, entry.field().name() + "  ·  " + InspectionReport.display(entry));
        }
        title(details, "특이사항");
        paragraph(details, inspection.note().isEmpty() ? "없음" : inspection.note());
        int photoCount = store.photos(inspectionId).size();
        boolean hwpx = TemplateFormat.stored(inspection.templateFile()) == TemplateFormat.HWPX;
        paragraph(details, "첨부 사진 " + photoCount + "장" +
                (hwpx && photoCount > 0 ? " · 원본 HWPX의 첨부 사진은 양식 PDF 또는 요약 PDF에서 확인할 수 있습니다." : ""));
        Button edit = findViewById(R.id.edit_result);
        edit.setText(issues.isEmpty() ? "입력 수정" : "필요한 항목으로 이동");
        edit.setOnClickListener(view -> {
            if (issues.size() < 2) edit(issues.isEmpty() ? null : issues.get(0).key());
            else new AlertDialog.Builder(this).setTitle("입력할 항목 선택")
                    .setItems(labels, (dialog, index) -> edit(issues.get(index).key()))
                    .setNegativeButton(android.R.string.cancel, null).show();
        });
        findViewById(R.id.mark_complete).setEnabled(issues.isEmpty() && !inspection.complete());
        findViewById(R.id.export_form).setEnabled(issues.isEmpty());
        findViewById(R.id.save_pdf).setEnabled(issues.isEmpty());
        findViewById(R.id.share_report).setEnabled(!reports.isEmpty());
    }

    private void edit(String issueKey) {
        if (getCallingActivity() != null) {
            setResult(RESULT_OK, new Intent().putExtra(InspectionActivity.FOCUS, issueKey));
        } else {
            startActivity(new Intent(this, InspectionActivity.class).putExtra(InspectionStore.INSPECTION_ID, inspectionId)
                    .putExtra(InspectionActivity.FOCUS, issueKey));
        }
        finish();
    }

    private void complete() {
        try {
            store.complete(inspectionId);
            refresh();
            message("점검을 완료했습니다.");
        } catch (RuntimeException error) {
            error(error);
        }
    }

    private void chooseFormat() {
        String original = TemplateFormat.stored(inspection.templateFile()).name();
        List<String> labels = new ArrayList<>();
        List<Integer> requests = new ArrayList<>();
        labels.add(original + " · 원본 양식"); requests.add(SAVE_TEMPLATE);
        if (!original.equals("HWP")) { labels.add("HWP · 한글 문서"); requests.add(SAVE_HWP); }
        if (!original.equals("DOCX")) { labels.add("DOCX · Word 문서"); requests.add(SAVE_DOCX); }
        labels.add("PDF · 원본 표"); requests.add(SAVE_FORM_PDF);
        new AlertDialog.Builder(this).setTitle("내보낼 파일 형식").setItems(labels.toArray(new String[0]),
                (dialog, index) -> pickSave(requests.get(index))).setNegativeButton("취소", null).show();
    }

    private String formatFor(int request) {
        return switch (request) {
            case SAVE_TEMPLATE -> TemplateFormat.stored(store.inspection(inspectionId).templateFile()).extension;
            case SAVE_HWP -> "hwp";
            case SAVE_DOCX -> "docx";
            case SAVE_FORM_PDF -> "form_pdf";
            case SAVE_PDF -> "pdf";
            default -> "";
        };
    }

    private static String formatLabel(String format) {
        if ("form_pdf".equals(format)) return "양식 PDF";
        if ("pdf".equals(format)) return "요약 PDF";
        return format.toUpperCase(java.util.Locale.ROOT);
    }

    private void pickSave(int request) {
        String extension = formatFor(request);
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime(extension)).putExtra(Intent.EXTRA_TITLE, reportName(extension, inspection));
        try {
            startActivityForResult(intent, request);
        } catch (ActivityNotFoundException error) {
            message("파일 저장 위치를 선택할 수 없습니다.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result == RESULT_OK && data != null && data.getData() != null) {
            String format = formatFor(request);
            if (format.isEmpty()) return;
            if (AppFiles.externalContent(this, data.getData())) export(format, data.getData());
            else message("파일 선택기에서 저장할 위치를 다시 선택하세요.");
        }
    }

    private void export(String extension, Uri destination) {
        InspectionStore.Inspection snapshot = store.inspection(inspectionId);
        List<InspectionStore.Entry> values = store.entries(inspectionId);
        List<File> photos = new ArrayList<>();
        for (InspectionStore.Photo photo : store.photos(inspectionId)) photos.add(AppFiles.file(this, "photos", photo.file()));
        String name = reportName(extension, snapshot);
        work("문서를 만드는 중…", () -> {
            File output = AppFiles.newFile(this, "reports", "-" + name);
            boolean saved = false;
            try {
                if (!extension.equals("pdf")) {
                    InspectionReport.exportForm(extension, AppFiles.file(this, "templates", snapshot.templateFile()), output,
                            getCacheDir(), snapshot, values, photos);
                } else {
                    InspectionReport.pdf(output, snapshot, values, photos);
                }
                try (FileInputStream input = new FileInputStream(output);
                     OutputStream out = getContentResolver().openOutputStream(destination, "wt")) {
                    AppFiles.copy(input, out, 100L * 1024 * 1024);
                }
                store.saveReport(snapshot, new InspectionStore.Report(extension, output.getName(), name));
                saved = true;
                return name;
            } finally {
                if (!saved) output.delete();
            }
        }, value -> {
            refresh();
            message("문서를 저장했습니다.");
        });
    }

    private List<InspectionStore.Report> availableReports() {
        List<InspectionStore.Report> result = new ArrayList<>();
        for (InspectionStore.Report report : store.reports(inspectionId, true)) {
            if (AppFiles.file(this, "reports", report.file()).isFile()) result.add(report);
        }
        return result;
    }

    private void chooseReport() {
        List<InspectionStore.Report> reports = availableReports();
        if (reports.size() == 1) {
            share(reports.get(0));
            return;
        }
        if (reports.isEmpty()) {
            refresh();
            return;
        }
        String[] names = new String[reports.size()];
        for (int index = 0; index < reports.size(); index++) names[index] = reports.get(index).name();
        new AlertDialog.Builder(this).setTitle("공유할 문서 선택")
                .setItems(names, (dialog, which) -> share(reports.get(which))).show();
    }

    private void share(InspectionStore.Report report) {
        File file = AppFiles.file(this, "reports", report.file());
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", file, report.name());
        Intent send = new Intent(Intent.ACTION_SEND).setType(mime(report.format()))
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(report.name(), uri));
        startActivity(Intent.createChooser(send, "점검 문서 공유"));
    }

    private static String mime(String format) {
        return switch (format) {
            case "hwp" -> TemplateFormat.HWP.mime;
            case "hwpx" -> TemplateFormat.HWPX.mime;
            case "docx" -> AppFiles.DOCX;
            default -> AppFiles.PDF;
        };
    }

    private void openHangul(InspectionStore.Report report) {
        File file = AppFiles.file(this, "reports", report.file());
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", file, report.name());
        startActivity(new Intent().setClassName(this, HangulPreviewActivity.SAVED_REPORT_SCREEN).setData(uri));
    }

    private static String reportName(String extension, InspectionStore.Inspection inspection) {
        String site = inspection.site().replaceAll("[^\\p{L}\\p{N} _-]", "_");
        if (site.length() > 28) site = site.substring(0, 28);
        String suffix = "form_pdf".equals(extension) ? "점검결과_양식.pdf"
                : "pdf".equals(extension) ? "점검결과_요약.pdf" : "점검결과." + extension;
        return inspection.date() + "_" + site + "_" + suffix;
    }
}
