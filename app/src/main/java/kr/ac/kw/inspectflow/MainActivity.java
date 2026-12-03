package kr.ac.kw.inspectflow;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class MainActivity extends Screen {
    private static final int PICK_TEMPLATE = 101;
    private static final int PICK_HANGUL = 102;
    static final String COPY_SCREEN = MainActivity.class.getPackage().getName() + ".CopyForm";
    private static final String[] ASSETS = {"public-fire.docx", "building-electrical.docx", "building-rounds.docx", "weekly-electrical.docx", "oo-substation.docx"};
    private static final String[] NAMES = {"공공청사 소방기구 점검표", "전기시설물 안전점검표", "관리건물 공용부 순회점검표", "전기설비 주간 점검표", "OO관 변전실 점검표"};
    private ItemList list;
    private final Runnable nextDay = this::refresh;
    private long reminderTemplate = -1;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        list = new ItemList(findViewById(R.id.template_list));
        findViewById(R.id.import_docx).setOnClickListener(view -> pickDocument(PICK_TEMPLATE));
        findViewById(R.id.view_hangul).setOnClickListener(view -> pickDocument(PICK_HANGUL));
        findViewById(R.id.add_default).setOnClickListener(view -> new AlertDialog.Builder(this)
                .setTitle("기본 양식 선택 · 수업용 예시").setItems(NAMES, (dialog, which) -> importTemplate(null, which)).show());
        findViewById(R.id.area_select).setOnClickListener(view -> chooseArea(this::refresh));
        tabs(findViewById(R.id.home_root));
        if (state == null) {
            acceptReminder(getIntent());
            Uri source = getIntent().getData();
            if (COPY_SCREEN.equals(getComponentName().getClassName()) && source != null && "content".equals(source.getScheme())) {
                importTemplate(source, -1, true, getIntent().getStringExtra("paper_cell"));
            }
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acceptReminder(intent);
    }

    private void acceptReminder(Intent intent) {
        reminderTemplate = intent.getLongExtra("reminder_template", -1);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
        if (reminderTemplate > 0) {
            long templateId = reminderTemplate;
            reminderTemplate = -1;
            for (InspectionStore.Template template : store.templates()) {
                if (template.id() == templateId) {
                    new AlertDialog.Builder(this).setTitle("다음 점검")
                            .setMessage(template.name()).setNegativeButton("닫기", null)
                            .setPositiveButton("새 점검 시작", (dialog, which) -> startInspection(template)).show();
                    break;
                }
            }
        }
    }

    @Override protected void onPause() {
        findViewById(R.id.area_select).removeCallbacks(nextDay);
        super.onPause();
    }

    private void refresh() {
        AreaBook.Area area = store.zones.active();
        LocalDate today = LocalDate.now();
        Set<Long> assigned = store.zones.assigned(area.id());
        Set<Long> done = store.zones.completed(area, today);
        ((Button) findViewById(R.id.area_select)).setText("관리구역 · " + area.name() + " ▾");
        String progress = assigned.isEmpty() ? "등록된 점검표 없음" :
                (100 * done.size() / assigned.size()) + "% 완료 · 점검표 " + done.size() + "/" + assigned.size() + "개";
        ((TextView) findViewById(R.id.area_progress)).setText(progress + "  |  " + area.cycle().label);
        View selector = findViewById(R.id.area_select);
        selector.removeCallbacks(nextDay);
        long tomorrow = today.plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        selector.postDelayed(nextDay, Math.max(1000, tomorrow - System.currentTimeMillis()));
        List<ItemList.Row> rows = new ArrayList<>();
        for (InspectionStore.Template template : store.templates()) {
            if (!assigned.contains(template.id())) continue;
            String state = (done.contains(template.id()) ? "이번 기간 완료 · " : "") + (template.mapped() == 0 ? "연결 설정 필요" : "입력 " + template.mapped() + "칸");
            state = (template.builtIn() ? "기본 양식" : TemplateFormat.stored(template.file()).name()) + " · " + state;
            rows.add(new ItemList.Row(template.name(), state,
                    new ItemList.Action("연결 설정", () -> go(MappingActivity.class, InspectionStore.TEMPLATE_ID, template.id())),
                    template.mapped() == 0 ? null : new ItemList.Action("새 점검 시작", () -> startInspection(template)),
                    () -> deleteTemplate(template)));
        }
        list.show(rows);
        findViewById(R.id.template_empty).setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        Button resume = findViewById(R.id.resume_draft);
        InspectionStore.Inspection draft = store.latestDraft(area.id());
        resume.setVisibility(draft == null ? View.GONE : View.VISIBLE);
        if (draft != null) {
            resume.setText("이어서 작성 · " + draft.title());
            resume.setOnClickListener(view -> go(InspectionActivity.class, InspectionStore.INSPECTION_ID, draft.id()));
        }
    }

    private void startInspection(InspectionStore.Template template) {
        startInspection(template,java.util.Collections.emptyMap(),null);
    }
    private void startInspection(InspectionStore.Template template,java.util.Map<String,String> seeds,String firstCell) {
        try {
            long area = store.zones.active().id();
            if (!store.zones.assigned(area).contains(template.id())) {
                List<AreaBook.Area> available = new ArrayList<>();
                for (AreaBook.Area item : store.zones.areas()) {
                    if (store.zones.assigned(item.id()).contains(template.id())) available.add(item);
                }
                if (available.isEmpty()) { message("설정에서 양식을 관리구역에 배정하세요."); return; }
                new AlertDialog.Builder(this).setTitle("점검할 관리구역").setItems(available.stream()
                        .map(AreaBook.Area::name).toArray(String[]::new), (d, index) -> {
                    store.zones.select(available.get(index).id());
                    startInspection(template,seeds,firstCell);
                }).show();
                return;
            }
            long id=store.startInspection(template.id(),area,seeds);
            startActivity(new Intent(this,InspectionActivity.class).putExtra(InspectionStore.INSPECTION_ID,id).putExtra("paper_cell",firstCell));
        } catch (RuntimeException error) {
            error(error);
        }
    }

    private void deleteTemplate(InspectionStore.Template template) {
        InspectionStore.TemplateUsage usage = store.templateUsage(template.id());
        String prompt = "‘" + template.name() + "’ 양식을 삭제할까요?";
        if (usage.hasInspections()) {
            prompt = "‘" + template.name() + "’ 양식으로 작성 중인 점검 " + usage.drafts()
                    + "건, 완료된 점검 " + usage.completed() + "건이 있습니다.\n\n"
                    + "삭제하면 모든 관리구역에서 이 양식과 해당 점검 기록, 앱에 보관된 사진·보고서가 함께 삭제됩니다.";
        }
        new AlertDialog.Builder(this).setTitle("양식 삭제").setMessage(prompt)
                .setNegativeButton("취소", null)
                .setPositiveButton(usage.hasInspections() ? "양식과 기록 삭제" : "양식 삭제", (dialog, which) ->
                        work("삭제하는 중…", () -> store.deleteTemplate(template, usage), deleted -> {
                            refresh();
                            if (!deleted) {
                                deleteTemplate(template);
                                return;
                            }
                            if (store.reminder() == null) ReminderReceiver.cancel(this);
                            message(usage.hasInspections() ? "양식과 점검 기록을 삭제했습니다." : "양식을 삭제했습니다.");
                        })).show();
    }

    private void selectWorkbookTables(InspectionStore.Template template,java.util.Map<String,String> tables,
                                      List<InspectionStore.Field> fields,java.util.Map<String,String> seeds, boolean copy){
        String[] keys=tables.keySet().toArray(new String[0]);
        boolean[] selected=new boolean[keys.length];
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("이번에 작성할 표 선택")
                .setMultiChoiceItems(tables.values().toArray(new String[0]),selected,(d,i,on)->selected[i]=on)
                .setPositiveButton("선택한 표 사용",null).setNegativeButton("닫기",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            java.util.Set<String> picked=new java.util.HashSet<>();
            for(int i=0;i<keys.length;i++)if(selected[i])picked.add(keys[i]);
            if(picked.isEmpty()){message("작성할 표를 선택하세요.");return;}
            List<InspectionStore.Field> inputs=new java.util.ArrayList<>();
            for(var field:fields)if(picked.contains(field.cell().split(":")[0]))inputs.add(field);
            dialog.dismiss();
            work("표를 연결하는 중…",()->{store.addSuggestedFields(template.id(),inputs);return store.template(template.id());},
                    ready -> openImported(ready, seeds, null, copy));
        }));
        dialog.show();
    }

    private void pickDocument(int request) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try {
            startActivityForResult(intent, request);
        } catch (ActivityNotFoundException error) {
            message("파일 선택 앱을 열 수 없습니다.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        if (!AppFiles.externalContent(this, data.getData())) {
            message("파일 선택기에서 문서를 다시 선택하세요.");
            return;
        }
        if (request == PICK_TEMPLATE) importTemplate(data.getData(), -1);
        if (request == PICK_HANGUL) startActivity(new Intent(this, HangulPreviewActivity.class).setData(data.getData()));
    }

    private void importTemplate(Uri source, int index) {
        importTemplate(source, index, false, null);
    }

    private void importTemplate(Uri source, int index, boolean copy, String firstCell) {
        boolean builtIn = index >= 0;
        java.util.Map<String,String> seeds=new java.util.HashMap<>();
        java.util.List<InspectionStore.Field> workbookFields=new java.util.ArrayList<>();
        java.util.Map<String,String> workbookTables=new java.util.LinkedHashMap<>();
        long area = store.zones.active().id();
        String asset = builtIn ? ASSETS[index] : null;
        work("점검표를 읽는 중…", () -> {
            if (builtIn) {
                long existing = store.zones.findAsset(asset);
                if (existing > 0) { store.zones.assign(area, existing); return existing; }
            }
            File file = AppFiles.newFile(this, "templates", ".part");
            boolean saved = false;
            try {
                try (InputStream input = builtIn ? getAssets().open(asset)
                            : getContentResolver().openInputStream(source);
                     FileOutputStream output = new FileOutputStream(file)) {
                    AppFiles.copy(input, output, AppFiles.MAX_DOCX);
                }
                TemplateFormat format = TemplateFormat.detect(file);
                DocxTemplate.Preview preview = format.read(file);
                if(copy)seeds.putAll(DocxTemplate.sourceReadings(preview));
                if (preview.available() == 0) {
                    throw new IOException("연결할 빈칸이 없습니다. 본문 표에 입력할 빈칸이 있는 점검표를 선택하세요.");
                }
                File typed = AppFiles.newFile(this, "templates", "." + format.extension);
                if (!file.renameTo(typed)) throw new IOException("양식 사본을 보관하지 못했습니다.");
                file = typed;
                String name = builtIn ? NAMES[index] : AppFiles.name(this, source);
                var suggested=DocxTemplate.defaultFields(preview);
                List<InspectionStore.Field> initial=suggested;
                if(preview.chooseTables()){
                    workbookFields.addAll(suggested);
                    for(var f:suggested){
                        String table=f.cell().split(":")[0];
                        int idx=Integer.parseInt(table);
                        String title=preview.tables().get(idx).title();
                        if(title.isEmpty())title=f.name();
                        workbookTables.putIfAbsent(table,(idx+1)+". "+title);
                    }
                    initial=new java.util.ArrayList<>();
                    if(firstCell!=null && firstCell.matches("[0-9]+:[0-9]+:[0-9]+")){
                        String prefix=firstCell.substring(0,firstCell.indexOf(':')+1);
                        for(var f:suggested)if(f.cell().startsWith(prefix))initial.add(f);
                    }
                }
                long id = store.addTemplate(name, file.getName(), asset, area, initial);
                saved = true;
                return id;
            } finally {
                if (!saved) file.delete();
            }
        }, id -> {
            refresh();
            InspectionStore.Template template = store.template(id);
            if (template.mapped() == 0) {
                if(!workbookTables.isEmpty()){
                    selectWorkbookTables(template,workbookTables,workbookFields,seeds,copy);
                    return;
                }
                message("작성할 표를 선택한 뒤 필요한 항목을 연결하세요.");
                go(MappingActivity.class, InspectionStore.TEMPLATE_ID, id);
                return;
            }
            openImported(template, seeds, firstCell, copy);
        });
    }

    private void openImported(InspectionStore.Template template, java.util.Map<String,String> seeds, String firstCell, boolean copy) {
        if (copy) startInspection(template, seeds, firstCell);
        else go(TemplatePreviewActivity.class, InspectionStore.TEMPLATE_ID, template.id());
    }
}
