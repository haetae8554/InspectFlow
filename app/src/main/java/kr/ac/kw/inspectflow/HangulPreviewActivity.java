package kr.ac.kw.inspectflow;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.webkit.WebView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

public final class HangulPreviewActivity extends Screen {
    static final String SAVED_REPORT_SCREEN = HangulPreviewActivity.class.getPackage().getName() + ".SavedReportPreview";
    private record Preview(String filename, HangulPage.Document document, boolean editable) {}
    private boolean editable;
    private void editCopy(String cell){
        Intent edit=new Intent().setClassName(this, MainActivity.COPY_SCREEN).setData(source)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if(cell!=null)edit.putExtra("paper_cell",cell);
        startActivity(edit);
    }
    private Uri source;
    private TemplateFormat format;
    private PaperView viewer;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("원본 문서 보기");
        source = getIntent().getData();
        boolean savedReport = SAVED_REPORT_SCREEN.equals(getComponentName().getClassName())
                && source != null && "content".equals(source.getScheme())
                && (getPackageName() + ".files").equals(source.getAuthority());
        if (!savedReport && !AppFiles.externalContent(this, source)) {
            message("파일 선택기에서 한글 또는 Word 문서를 선택하세요.");
            finish();
            return;
        }
        viewer = new PaperView(this,this::editCopy,null);
        setContentView(viewer);
        work("문서를 여는 중…", this::read, preview -> {
            editable=preview.editable();
            format = preview.document().format();
            setTitle(preview.filename() + "." + format.extension);
            viewer.show(preview.document());
            invalidateOptionsMenu();
        });
    }

    private Preview read() throws IOException {
        File copy = File.createTempFile("hangul-view-", ".tmp", getCacheDir());
        try {
            try (InputStream in = getContentResolver().openInputStream(source);
                 FileOutputStream out = new FileOutputStream(copy)) {
                long limit = (getPackageName() + ".files").equals(source.getAuthority())
                        ? 100L * 1024 * 1024 : AppFiles.MAX_DOCX;
                AppFiles.copy(in, out, limit);
            }
            TemplateFormat kind=TemplateFormat.detect(copy);
            java.util.Map<String,HangulPage.Input> links=new java.util.LinkedHashMap<>();
            boolean writable=false;
            try{
                var parsed=kind.read(copy);
                writable=parsed.available()>0;
                if(writable){
                    java.util.Map<String,String> labels=new java.util.HashMap<>();
                    for(var f:DocxTemplate.defaultFields(parsed)){
                        labels.put(f.cell(),f.name());
                        for(var option:f.options())labels.put(option.cell(),f.name()+" "+option.label());
                    }
                    for(var table:parsed.tables())for(var row:table.rows())for(var c:row)
                        if(labels.containsKey(c.key()))links.put(c.key(),new HangulPage.Input(labels.get(c.key()),c.text()));
                }
            }catch(IOException ignored){ /* A protected document may still be readable. */ }
            return new Preview(AppFiles.name(this, source), HangulPage.read(copy,links),writable);
        } finally {
            copy.delete();
        }
    }

    @Override AlertDialog error(Exception error) {
        AlertDialog dialog = super.error(error);
        dialog.setOnDismissListener(ignored -> finish());
        return dialog;
    }

    @Override public boolean onCreateOptionsMenu(Menu menu) {
        if (format == null) return super.onCreateOptionsMenu(menu);
        if(editable)menu.add("사본 작성").setOnMenuItemClickListener(item->{editCopy(null);return true;}).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        menu.add("다른 앱으로 열기").setOnMenuItemClickListener(item -> {
            openExternal();
            return true;
        }).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        return true;
    }

    private void openExternal() {
        String[] types = format == TemplateFormat.DOCX ? new String[]{format.mime} : format == TemplateFormat.HWP
                ? new String[]{format.mime, "application/haansofthwp", "application/vnd.hancom.hwp", "application/hwp"}
                : new String[]{format.mime, "application/vnd.hancom.hwpx", "application/haansofthwpx", "application/x-hwpx"};
        for (String type : types) {
            Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(source, type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            boolean hasOtherApp = getPackageManager().queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY)
                    .stream().anyMatch(info -> !getPackageName().equals(info.activityInfo.packageName));
            if (hasOtherApp) {
                Intent chooser = Intent.createChooser(view, "문서를 열 앱 선택")
                        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, new ComponentName[]{new ComponentName(this, HangulPreviewActivity.class)});
                try { startActivity(chooser); return; }
                catch (ActivityNotFoundException ignored) { /* Try the next supported file type. */ }
            }
        }
        message("이 형식을 여는 다른 앱이 설치되어 있지 않습니다.");
    }
}
