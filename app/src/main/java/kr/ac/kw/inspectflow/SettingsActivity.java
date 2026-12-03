package kr.ac.kw.inspectflow;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

public final class SettingsActivity extends Screen {
    private LinearLayout content;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("설정");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        content = form();
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        tabs(root);
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        content.removeAllViews();
        title(content, "새 점검의 기본값");
        Switch auto = new Switch(this);
        auto.setText("점검일 자동 입력");
        auto.setMinHeight(dp(48));
        auto.setChecked(store.zones.autoDate());
        auto.setOnCheckedChangeListener((v, enabled) -> store.zones.setAutoDate(enabled));
        content.addView(auto);
        paragraph(content, "작성할 때 달력에서 점검일을 바꿀 수 있습니다.");
        Switch normal = new Switch(this);
        normal.setText("새 점검의 판정을 ○ 양호로 시작");
        normal.setMinHeight(dp(48));
        normal.setChecked(store.zones.normalVerdict());
        normal.setOnCheckedChangeListener((v, enabled) -> store.zones.setNormalVerdict(enabled));
        content.addView(normal);
        AreaBook.Area area = store.zones.active();
        title(content, "관리구역");
        button("현재 구역 · " + area.name() + " ▾", () -> chooseArea(this::render));
        button("새 구역 추가", this::createArea);
        button("구역에 사용할 점검표 선택", () -> assignments(area));
        button("완료도 갱신 · " + area.cycle().label, () -> {
            AreaBook.Cycle[] cycles = AreaBook.Cycle.values();
            new AlertDialog.Builder(this).setTitle(area.name() + " · 갱신 주기")
                    .setSingleChoiceItems(new String[]{"매일", "매주 월요일", "매월 1일"}, area.cycle().ordinal(), (dialog, i) -> {
                        store.zones.setCycle(area.id(), cycles[i]);
                        dialog.dismiss();
                        render();
                    }).show();
        });
        title(content, "구역별 완료도");
        LocalDate today = LocalDate.now();
        int assignedCount = 0;
        int finishedCount = 0;
        for (AreaBook.Area item : store.zones.areas()) {
            int total = store.zones.assigned(item.id()).size();
            int done = store.zones.completed(item, today).size();
            assignedCount += total;
            finishedCount += done;
            paragraph(content, item.name() + "  ·  " + (total == 0 ? "배정된 점검표 없음" :
                    (100 * done / total) + "% (" + done + "/" + total + ")")
                    + "\n" + item.cycle().start(today) + " ~ " + today);
        }
        if (assignedCount > 0) title(content, "전체 " + (100 * finishedCount / assignedCount) + "% · " + finishedCount + "/" + assignedCount + "개");
    }

    private void button(String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(v -> action.run());
        content.addView(button);
    }

    private void createArea() {
        LinearLayout box = form();
        EditText name = edit(box, "구역 이름", "", InputType.TYPE_CLASS_TEXT, 60, false);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("새 관리구역").setView(box)
                .setNegativeButton("취소", null).setPositiveButton("추가", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                store.zones.add(name.getText().toString());
                dialog.dismiss();
                render();
            } catch (IllegalArgumentException e) { name.setError(e.getMessage()); }
        }));
        dialog.show();
    }

    private void assignments(AreaBook.Area area) {
        List<InspectionStore.Template> templates = store.templates();
        if (templates.isEmpty()) { message("점검표 탭에서 파일이나 기본 양식을 먼저 추가하세요."); return; }
        Set<Long> chosen = store.zones.assigned(area.id());
        boolean[] checks = new boolean[templates.size()];
        for (int i = 0; i < checks.length; i++) checks[i] = chosen.contains(templates.get(i).id());
        String[] names = templates.stream().map(InspectionStore.Template::name).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle(area.name() + " · 사용할 점검표")
                .setMultiChoiceItems(names, checks, (d, i, on) -> {
                    if (on) chosen.add(templates.get(i).id());
                    else chosen.remove(templates.get(i).id());
                }).setNegativeButton("취소", null).setPositiveButton("저장", (d,w) -> {
                    store.zones.replaceAssignments(area.id(), chosen);
                    render();
                }).show();
    }
}
