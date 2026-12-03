package kr.ac.kw.inspectflow;

import android.Manifest;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.app.TimePickerDialog;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public final class HistoryActivity extends Screen {
    private static final int NOTIFICATIONS = 401;
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.KOREA);
    private ItemList list;
    private Spinner periods;
    private Spinner statuses;
    private Spinner sites;
    private List<String> siteNames = new ArrayList<>();
    private String selectedSite;
    private long areaFilter;
    private List<AreaBook.Area> areas;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("점검 이력과 알림");
        setContentView(R.layout.activity_history);
        list = new ItemList(findViewById(R.id.history_list));
        tabs(findViewById(R.id.history_root));
        areas = store.zones.areas();
        areaFilter = state == null ? store.zones.active().id() : state.getLong("area_filter");
        Spinner zone = findViewById(R.id.filter_area);
        List<String> areaLabels = new ArrayList<>();
        areaLabels.add("전체 관리구역");
        int active = 0;
        for (AreaBook.Area area : areas) {
            areaLabels.add(area.name());
            if (area.id() == areaFilter) active = areaLabels.size() - 1;
        }
        options(zone, areaLabels);
        zone.setSelection(active);
        periods = findViewById(R.id.filter_period);
        statuses = findViewById(R.id.filter_status);
        sites = findViewById(R.id.filter_site);
        options(periods, Arrays.asList("전체 기간", "이번 주", "최근 30일"));
        options(statuses, Arrays.asList("전체 상태", "작성 중", "완료"));
        if (state != null) {
            selectedSite = state.getString("site");
            periods.setSelection(state.getInt("period"));
            statuses.setSelection(state.getInt("status"));
        }
        AdapterView.OnItemSelectedListener filters = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (parent == sites) selectedSite = position > 0 && position <= siteNames.size()
                        ? siteNames.get(position - 1) : null;
                if (parent == zone) areaFilter = position > 0 ? areas.get(position - 1).id() : 0;
                refreshRows();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        };
        zone.setOnItemSelectedListener(filters);
        periods.setOnItemSelectedListener(filters);
        statuses.setOnItemSelectedListener(filters);
        sites.setOnItemSelectedListener(filters);
        findViewById(R.id.edit_reminder).setOnClickListener(view -> editReminder());
    }

    @Override protected void onResume() {
        super.onResume();
        refreshSites();
        refreshRows();
        refreshReminder();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("site", selectedSite);
        state.putLong("area_filter", areaFilter);
        state.putInt("period", periods.getSelectedItemPosition());
        state.putInt("status", statuses.getSelectedItemPosition());
    }

    private void refreshSites() {
        siteNames = store.sites();
        List<String> labels = new ArrayList<>();
        labels.add("전체 시설");
        labels.addAll(siteNames);
        int selectedIndex = selectedSite == null ? 0 : siteNames.indexOf(selectedSite) + 1;
        if (selectedIndex == 0) selectedSite = null;
        options(sites, labels);
        sites.setSelection(selectedIndex);
    }

    private void refreshRows() {
        LocalDate today = LocalDate.now();
        String since = switch (periods.getSelectedItemPosition()) {
            case 1 -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString();
            case 2 -> today.minusDays(29).toString();
            default -> null;
        };
        List<ItemList.Row> rows = new ArrayList<>();
        for (InspectionStore.Inspection inspection : store.history(selectedSite, since, statuses.getSelectedItemPosition(), areaFilter)) {
            String description = inspection.date() + " · " + inspection.templateName() + "\n"
                    + (inspection.complete() ? "완료" : "작성 중") + " · " + inspection.progress()
                    + " · 주의·수리요 " + inspection.repair() + " / 불량·부적합 " + inspection.bad();
            ItemList.Action edit = new ItemList.Action(inspection.complete() ? "입력 수정" : "이어서 작성",
                    () -> go(InspectionActivity.class, InspectionStore.INSPECTION_ID, inspection.id()));
            ItemList.Action result = new ItemList.Action("결과 확인",
                    () -> go(ResultActivity.class, InspectionStore.INSPECTION_ID, inspection.id()));
            rows.add(new ItemList.Row(inspection.title(), description, edit, result, () -> delete(inspection)));
        }
        list.show(rows);
        findViewById(R.id.history_empty).setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void delete(InspectionStore.Inspection inspection) {
        new AlertDialog.Builder(this).setTitle("점검 기록 삭제")
                .setMessage(inspection.title() + "의 " + inspection.date() + " 점검 기록을 삭제할까요?")
                .setPositiveButton("삭제", (dialog, which) -> {
                    store.deleteInspection(inspection.id());
                    refreshSites();
                    refreshRows();
                }).setNegativeButton("취소", null).show();
    }

    private void refreshReminder() {
        TextView status = findViewById(R.id.reminder_status);
        InspectionStore.Reminder reminder = store.reminder();
        if (reminder == null || !reminder.enabled()) {
            status.setText("예약된 점검 알림 없음");
        } else {
            String permission = getSystemService(NotificationManager.class).areNotificationsEnabled() ? "" : "\n알림 표시 권한이 꺼져 있습니다.";
            status.setText("다음 점검 알림  " + DATE_TIME.format(local(reminder.time()))
                    + "\n" + store.template(reminder.templateId()).name() + permission);
        }
    }

    private void editReminder() {
        List<InspectionStore.Template> templates = store.templates();
        if (templates.isEmpty()) {
            message("양식을 등록한 뒤 점검 알림을 설정하세요.");
            return;
        }
        InspectionStore.Reminder old = store.reminder();
        ZonedDateTime initial = old != null && old.time() > System.currentTimeMillis()
                ? local(old.time()) : ZonedDateTime.now().plusMinutes(10);
        LocalDate[] date = {initial.toLocalDate()};
        LocalTime[] time = {initial.toLocalTime().withSecond(0).withNano(0)};
        LinearLayout box = form();
        Switch enabled = new Switch(this);
        enabled.setText("알림 사용");
        enabled.setMinHeight(dp(50));
        enabled.setChecked(old == null || old.enabled());
        box.addView(enabled);

        paragraph(box, "점검 양식");
        Spinner template = new Spinner(this);
        List<String> names = new ArrayList<>();
        int selection = 0;
        for (int index = 0; index < templates.size(); index++) {
            InspectionStore.Template item = templates.get(index);
            names.add(item.name());
            if (old != null && old.templateId() == item.id()) selection = index;
        }
        options(template, names);
        template.setSelection(selection);
        box.addView(template);
        Button day = new Button(this);
        day.setText(date[0].toString());
        day.setOnClickListener(view -> date(date[0], selected -> {
            date[0] = selected;
            day.setText(selected.toString());
        }));
        box.addView(day);
        Button clock = new Button(this);
        clock.setText(time[0].toString());
        clock.setOnClickListener(view -> new TimePickerDialog(this, (picker, hour, minute) -> {
            time[0] = LocalTime.of(hour, minute);
            clock.setText(time[0].toString());
        }, time[0].getHour(), time[0].getMinute(), true).show());
        box.addView(clock);

        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("다음 점검 알림").setView(box)
                .setNegativeButton("취소", null).setPositiveButton("저장", null).create();
        dialog.setOnShowListener(view -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
            long when = ZonedDateTime.of(date[0], time[0], ZoneId.systemDefault()).toInstant().toEpochMilli();
            if (enabled.isChecked() && when <= System.currentTimeMillis()) {
                message("현재보다 늦은 시간을 선택하세요.");
                return;
            }
            InspectionStore.Reminder reminder = new InspectionStore.Reminder(
                    templates.get(template.getSelectedItemPosition()).id(), when, enabled.isChecked());
            store.saveReminder(reminder);
            if (reminder.enabled()) ReminderReceiver.schedule(this, reminder);
            else ReminderReceiver.cancel(this);
            dialog.dismiss();
            refreshReminder();
            if (reminder.enabled() && Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATIONS);
            }
        }));
        dialog.show();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == NOTIFICATIONS) refreshReminder();
    }

    private static ZonedDateTime local(long timestamp) {
        return Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault());
    }
}
