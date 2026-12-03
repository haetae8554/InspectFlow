package kr.ac.kw.inspectflow;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class InspectionActivity extends Screen {
    private static final int PICK_PHOTO = 201;
    private static final int CAMERA = 202;
    private static final int RESULT = 203;
    static final String FOCUS = "focus_field";
    static final String[] MARKS = {"○", "△", "X"};
    private static final String[] VERDICTS = {"○ 양호", "△ 수리요", "X 불량"};

    private long inspectionId;
    private InspectionStore.Inspection inspection;
    private List<InspectionStore.Entry> fields;
    private LocalDate inspectionDate;
    private EditText site;
    private EditText inspector;
    private EditText note;
    private LinearLayout form;
    private LinearLayout photosBox;
    private Button photoButton;
    private boolean initialized;
    private PaperView paper;
    private boolean listMode = true;
    private boolean previewFailed;
    private enum Group {
        ALL("전체 항목"), NUMBER("측정값"), VERDICT("판정"), OTHER("기타 입력"), INFO("점검 정보·사진");
        final String title;
        Group(String title) { this.title = title; }
        static Group of(InspectionStore.Kind kind) {
            return switch (kind) {
                case NUMBER -> NUMBER;
                case VERDICT, CHOICE -> VERDICT;
                case TEXT, DATE -> OTHER;
                default -> INFO;
            };
        }
    }
    private record FormRow(LinearLayout box, Group group, int table, TextView heading) {}
    private Group filter = Group.ALL;
    private final List<FormRow> rows = new ArrayList<>();
    private final List<EditText> readings = new ArrayList<>();
    private final List<String> tableTitles = new ArrayList<>();
    private final Map<String,InspectionStore.Field> byAddress=new LinkedHashMap<>();
    private final Handler draftTimer = new Handler(Looper.getMainLooper());
    private final Runnable autoSave = this::saveInBackground;
    private final Object draftLock = new Object();
    private volatile long editVersion;
    private boolean dirty;
    private boolean batteryRegistered;
    private String cameraName;
    private final Map<String, View> controls = new LinkedHashMap<>();
    private final Map<String, TextView> instructions = new LinkedHashMap<>();
    private final Map<String, String> values = new LinkedHashMap<>();
    private final BroadcastReceiver battery = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) updateBattery(intent);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("점검 결과 입력");
        setContentView(R.layout.activity_inspection);
        inspectionId = getIntent().getLongExtra(InspectionStore.INSPECTION_ID, -1);
        if (state != null) cameraName = state.getString("camera_name");
        try {
            inspection = store.inspection(inspectionId);
        } catch (IllegalArgumentException error) {
            error(error);
            return;
        }
        fields = store.entries(inspectionId);
        for (InspectionStore.Entry entry : fields) values.put(entry.field().cell(), entry.value());
        buildForm();
        loadInstructions();
        initialized = true;
        filter = state == null ? initialFilter() : Group.valueOf(state.getString("entry_filter", Group.ALL.name()));
        findViewById(R.id.entry_filter).setOnClickListener(v -> chooseFilter());
        findViewById(R.id.remaining_readings).setOnClickListener(v -> chooseRemainingReading());
        findViewById(R.id.switch_entry).setOnClickListener(v -> showList(!listMode));
        applyFilter();
        showList(state == null || state.getBoolean("list_mode", true));
        progress();
        refreshPhotos();
        if (state != null) findViewById(R.id.inspection_scroll).post(() ->
                findViewById(R.id.inspection_scroll).scrollTo(0, state.getInt("scroll_y")));
        else {
            String cell = getIntent().getStringExtra("paper_cell");
            if (cell != null) focusCell(cell);
            else focus(getIntent().getStringExtra(FOCUS));
        }
        findViewById(R.id.save_draft).setOnClickListener(view -> {
            if (save()) message("점검 내용을 임시저장했습니다.");
        });
        findViewById(R.id.show_result).setOnClickListener(view -> {
            if (save()) startActivityForResult(new Intent(this, ResultActivity.class)
                    .putExtra(InspectionStore.INSPECTION_ID, inspectionId), RESULT);
        });
    }

    @Override protected void onStart() {
        super.onStart();
        if (!initialized) return;
        IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        Intent latest = Build.VERSION.SDK_INT >= 33
                ? registerReceiver(battery, filter, Context.RECEIVER_NOT_EXPORTED)
                : registerReceiver(battery, filter);
        batteryRegistered = true;
        if (latest != null) updateBattery(latest);
    }

    @Override protected void onResume() {
        super.onResume();
        if (initialized) refreshPhotos();
    }

    @Override protected void onStop() {
        if (batteryRegistered) {
            unregisterReceiver(battery);
            batteryRegistered = false;
        }
        if (initialized) save();
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (initialized) save();
        state.putString("camera_name", cameraName);
        state.putBoolean("list_mode",listMode);
        state.putString("entry_filter", filter.name());
        state.putInt("scroll_y", findViewById(R.id.inspection_scroll).getScrollY());
        super.onSaveInstanceState(state);
    }

    private void openPaper() {
        paper = new PaperView(this, this::focusCell, () -> paper.values(sheetValues()));
        ((android.widget.FrameLayout)findViewById(R.id.paper_frame)).addView(paper);
        File source = AppFiles.file(this, "templates", inspection.templateFile());
        Map<String,HangulPage.Input> initial = sheetValues();
        FILE_IO.execute(() -> {
            try {
                var page = HangulPage.read(source, initial);
                runOnUiThread(() -> { if (!isDestroyed() && !isFinishing()) paper.show(page); });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    previewFailed = true;
                    showList(true);
                    findViewById(R.id.switch_entry).setEnabled(false);
                    message("원본 미리보기를 열 수 없습니다. 점검 내용은 계속 입력할 수 있습니다.");
                });
            }
        });
    }

    private void showList(boolean show) {
        listMode = show || previewFailed;
        if (!listMode) {
            hideKeyboard();
            if (paper == null) openPaper();
            else paper.values(sheetValues());
        }
        findViewById(R.id.paper_frame).setVisibility(listMode ? View.GONE : View.VISIBLE);
        findViewById(R.id.inspection_scroll).setVisibility(listMode ? View.VISIBLE : View.GONE);
        findViewById(R.id.entry_filter).setVisibility(listMode ? View.VISIBLE : View.GONE);
        ((Button)findViewById(R.id.switch_entry)).setText(listMode ? "원본 양식 보기" : "입력으로 돌아가기");
    }

    private void hideKeyboard() {
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(form.getWindowToken(), 0);
        form.requestFocus();
    }

    private Group initialFilter() {
        boolean missingReading = false;
        for (var entry : fields) {
            var field = entry.field();
            if (Group.of(field.kind()) == Group.VERDICT && !field.valid(entry.value())) return Group.ALL;
            if (field.kind() == InspectionStore.Kind.NUMBER && !field.valid(entry.value())) missingReading = true;
        }
        return missingReading ? Group.NUMBER : Group.ALL;
    }

    private void chooseFilter() {
        EnumSet<Group> available = EnumSet.of(Group.ALL);
        for (FormRow row : rows) available.add(row.group());
        Group[] groups = available.toArray(new Group[0]);
        String[] labels = new String[groups.length];
        int selected = 0;
        for (int i=0; i<groups.length; i++) {
            labels[i] = groups[i].title;
            if (groups[i] == filter) selected = i;
        }
        new AlertDialog.Builder(this).setTitle("입력 항목 선택").setSingleChoiceItems(labels, selected, (dialog, i) -> {
            dialog.dismiss();
            if (filter == groups[i]) return;
            hideKeyboard();
            filter = groups[i];
            applyFilter();
            findViewById(R.id.inspection_scroll).scrollTo(0, 0);
        }).setNegativeButton("닫기", null).show();
    }

    private void chooseRemainingReading() {
        List<InspectionStore.Field> missing = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (InspectionStore.Entry entry : fields) {
            InspectionStore.Field field = entry.field();
            if (field.kind() != InspectionStore.Kind.NUMBER || field.valid(values.get(field.cell()))) continue;
            int table = Integer.parseInt(field.cell().substring(0, field.cell().indexOf(':')));
            String location = getString(R.string.reading_table_number, table + 1);
            if (table < tableTitles.size() && !tableTitles.get(table).isEmpty()) location += " · " + tableTitles.get(table);
            missing.add(field);
            labels.add(label(field) + "\n" + location);
        }
        if (missing.isEmpty()) return;
        new AlertDialog.Builder(this).setTitle(R.string.choose_remaining_reading)
                .setItems(labels.toArray(new String[0]), (dialog, index) -> {
                    String key = missing.get(index).cell();
                    focusCell(key);
                    View input = controls.get(key);
                    input.post(() -> getSystemService(InputMethodManager.class).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT));
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void applyFilter() {
        ((Button)findViewById(R.id.entry_filter)).setText(filter.title + " ▾");
        int lastTable = -1;
        for (FormRow row : rows) {
            boolean visible = filter == Group.ALL || row.group() == filter;
            row.box().setVisibility(visible ? View.VISIBLE : View.GONE);
            if (!visible) continue;
            if (row.heading() != null) {
                int table = row.table();
                row.heading().setVisibility(lastTable == table ? View.GONE : View.VISIBLE);
                String name = table < tableTitles.size() ? tableTitles.get(table) : "";
                row.heading().setText(name.isEmpty() ? "표 " + (table + 1) : name);
            }
            lastTable = row.table();
        }
    }

    private Map<String,HangulPage.Input> sheetValues(){
        Map<String,HangulPage.Input> result=new LinkedHashMap<>();
        for(var entry:fields){
            var f=entry.field();
            String v=switch(f.kind()){
                case SITE -> value(site); case INSPECTOR -> value(inspector); case NOTE -> value(note);
                case INSPECTION_DATE -> dateValue(); default -> values.getOrDefault(f.cell(),"");
            };
            if(f.kind()==InspectionStore.Kind.CHOICE){
                for(var o:f.options())result.put(o.cell(),new HangulPage.Input(f.name()+" "+o.label(),o.label().equals(v)?"○":""));
            }else result.put(f.cell(),new HangulPage.Input(label(f),v));
        }
        return result;
    }

    private void focusCell(String key) {
        var field = byAddress.get(key);
        if (field == null) return;
        Group group = Group.of(field.kind());
        if (filter != group) { filter = group; applyFilter(); }
        String control = switch (field.kind()) {
            case SITE -> "site";
            case INSPECTOR -> "inspector";
            case INSPECTION_DATE -> "date";
            case NOTE -> "note";
            default -> field.cell();
        };
        focus(control);
    }

    private LinearLayout fieldRow(Group group, String cell) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        form.addView(box);
        int table = cell == null ? -1 : Integer.parseInt(cell.substring(0, cell.indexOf(':')));
        TextView heading = null;
        if (table >= 0) {
            heading = text("", 15, getColor(R.color.kw_brown_dark));
            heading.setTypeface(null, android.graphics.Typeface.BOLD);
            heading.setPadding(0, dp(12), 0, dp(3));
            box.addView(heading);
        }
        rows.add(new FormRow(box, group, table, heading));
        return box;
    }

    private void buildForm() {
        form = findViewById(R.id.form_fields);
        form.setFocusableInTouchMode(true);
        title(form, inspection.templateName());
        inspectionDate = inspection.date().isEmpty() ? null : LocalDate.parse(inspection.date());
        java.util.Set<InspectionStore.Kind> mapped = java.util.EnumSet.noneOf(InspectionStore.Kind.class);
        for (InspectionStore.Entry entry : fields) mapped.add(entry.field().kind());
        if (!mapped.contains(InspectionStore.Kind.SITE)) addSite(fieldRow(Group.INFO, null), "시설명");
        if (!mapped.contains(InspectionStore.Kind.INSPECTOR)) addInspector(fieldRow(Group.INFO, null), "점검자");
        if (!mapped.contains(InspectionStore.Kind.INSPECTION_DATE)) addInspectionDate(fieldRow(Group.INFO, null));
        for (InspectionStore.Entry entry : fields) {
            InspectionStore.Field field = entry.field();
            byAddress.put(field.cell(), field);
            for (var option : field.options()) byAddress.put(option.cell(), field);
            switch (field.kind()) {
                case SITE -> { if (site == null) addSite(fieldRow(Group.INFO, null), field.name()); }
                case INSPECTOR -> { if (inspector == null) addInspector(fieldRow(Group.INFO, null), field.name()); }
                case INSPECTION_DATE -> { if (!controls.containsKey("date")) addInspectionDate(fieldRow(Group.INFO, null)); }
                case NOTE -> { if (note == null) addNote(fieldRow(Group.INFO, null), field.name()); }
                case VERDICT, CHOICE -> verdict(fieldRow(Group.VERDICT, field.cell()), field, entry.value());
                case DATE -> dateField(fieldRow(Group.OTHER, field.cell()), field, entry.value());
                case NUMBER, TEXT -> {
                    boolean numeric = field.kind() == InspectionStore.Kind.NUMBER;
                    int type = numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                            | InputType.TYPE_NUMBER_FLAG_SIGNED : InputType.TYPE_CLASS_TEXT;
                    EditText input = edit(fieldRow(Group.of(field.kind()), field.cell()), label(field), entry.value(), type, numeric ? 20 : 250, false);
                    if (numeric) {
                        input.setSelectAllOnFocus(true);
                        readings.add(input);
                    }
                    watch(input, value -> put(field.cell(), value));
                    controls.put(field.cell(), input);
                }
            }
        }
        bindReadingKeyboard();
        if (note == null) addNote(fieldRow(Group.INFO, null), "특이사항");
        LinearLayout photos = fieldRow(Group.INFO, null);
        photosBox = new LinearLayout(this);
        photosBox.setOrientation(LinearLayout.VERTICAL);
        photos.addView(photosBox);
        photoButton = new Button(this);
        photoButton.setText("사진 추가");
        photoButton.setOnClickListener(view -> choosePhoto());
        photos.addView(photoButton);
        form.requestFocus();
    }

    // 키패드의 다음 키로 입력 순서에 맞춰 측정란을 옮긴다.
    private void bindReadingKeyboard() {
        for (int i = 0; i < readings.size(); i++) {
            EditText current = readings.get(i);
            EditText next = i + 1 < readings.size() ? readings.get(i + 1) : null;
            current.setImeOptions(next == null ? EditorInfo.IME_ACTION_DONE : EditorInfo.IME_ACTION_NEXT);
            if (next != null) current.setNextFocusForwardId(next.getId());
            current.setOnKeyListener((view, code, event) -> {
                if (code != KeyEvent.KEYCODE_ENTER && code != KeyEvent.KEYCODE_NUMPAD_ENTER) return false;
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) advanceReading(current, next);
                return true;
            });
            current.setOnEditorActionListener((v, action, event) -> {
                boolean enter = event != null && (event.getKeyCode() == KeyEvent.KEYCODE_ENTER || event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER);
                if (!enter && action != EditorInfo.IME_ACTION_NEXT && action != EditorInfo.IME_ACTION_DONE) return false;
                if (!enter || event.getAction() == KeyEvent.ACTION_UP) advanceReading(current, next);
                return true;
            });
        }
    }

    private void advanceReading(EditText current, EditText next) {
        String value = value(current);
        if (!value.isEmpty() && !InspectionStore.Kind.NUMBER.valid(value)) {
            current.setError("숫자를 끝까지 입력하세요.");
            return;
        }
        if (next == null) hideKeyboard();
        else next.requestFocus();
    }

    private void loadInstructions() {
        File original = AppFiles.file(this, "templates", inspection.templateFile());
        FILE_IO.execute(() -> {
            try {
                var preview = TemplateFormat.stored(original.getName()).read(original);
                Map<String, String> hints = preview.instructions();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    for (var t : preview.tables()) tableTitles.add(t.title());
                    applyFilter();
                    for (Map.Entry<String, String> hint : hints.entrySet()) {
                        TextView line = instructions.get(hint.getKey());
                        if (line != null) {
                            line.setText(hint.getValue());
                            line.setVisibility(View.VISIBLE);
                        }
                    }
                });
            } catch (IOException e) { android.util.Log.w("InspectFlow", "Cannot load inspection criteria", e); }
        });
    }

    private void addSite(LinearLayout box, String label) {
        site = edit(box, label + " *", inspection.site(), InputType.TYPE_CLASS_TEXT, 100, false);
        watch(site, value -> inputChanged());
        controls.put("site", site);
    }

    private void addInspector(LinearLayout box, String label) {
        inspector = edit(box, label + " *", inspection.inspector(), InputType.TYPE_CLASS_TEXT, 80, false);
        watch(inspector, value -> inputChanged());
        controls.put("inspector", inspector);
    }

    private String dateValue() { return inspectionDate == null ? "" : inspectionDate.toString(); }

    private void addInspectionDate(LinearLayout box) {
        Button button = new Button(this);
        button.setText(inspectionDate == null ? "점검일 선택 *" : "점검일 " + inspectionDate);
        button.setOnClickListener(view -> date(inspectionDate == null ? LocalDate.now() : inspectionDate, selected -> {
            inspectionDate = selected;
            button.setText("점검일 " + selected);
            inputChanged();
        }));
        box.addView(button);
        controls.put("date", button);
    }

    private void addNote(LinearLayout box, String label) {
        note = edit(box, label, inspection.note(), InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 1500, true);
        controls.put("note", note);
        note.setMinLines(2);
        watch(note, value -> inputChanged());
    }

    private String label(InspectionStore.Field field) {
        return field.name() + (field.unit().isEmpty() ? "" : " (" + field.unit() + ")") + (field.required() ? " *" : "");
    }

    private void verdict(LinearLayout box, InspectionStore.Field field, String value) {
        TextView label = text(label(field), 14, getColor(R.color.text_secondary));
        label.setPadding(0, dp(8), 0, 0);
        box.addView(label);
        TextView hint = text("", 13, getColor(R.color.text_secondary));
        hint.setVisibility(View.GONE);
        box.addView(hint);
        instructions.put(field.cell(), hint);
        RadioGroup group = new RadioGroup(this);
        group.setId(View.generateViewId());
        group.setOrientation(RadioGroup.HORIZONTAL);
        label.setLabelFor(group.getId());
        boolean choice = field.kind() == InspectionStore.Kind.CHOICE;
        String[] marks = choice ? field.options().stream().map(InspectionStore.Option::label).toArray(String[]::new) : MARKS;
        for (int index = 0; index < marks.length; index++) {
            RadioButton radio = new RadioButton(this);
            radio.setId(View.generateViewId());
            radio.setText(choice ? marks[index] : VERDICTS[index]);
            radio.setTag(marks[index]);
            radio.setTextSize(13);
            radio.setMinHeight(dp(48));
            group.addView(radio, new RadioGroup.LayoutParams(0, -2, 1));
            if (marks[index].equals(value)) group.check(radio.getId());
        }
        group.setOnCheckedChangeListener((controls, id) -> {
            View checked = group.findViewById(id);
            put(field.cell(), checked == null ? "" : (String) checked.getTag());
        });
        box.addView(group);
        Button clear = new Button(this, null, android.R.attr.borderlessButtonStyle);
        clear.setText("판정 지우기");
        clear.setTextSize(12);
        clear.setContentDescription(field.name() + " 판정 지우기");
        clear.setOnClickListener(view -> group.clearCheck());
        box.addView(clear, new LinearLayout.LayoutParams(-2, -2));
        controls.put(field.cell(), group);
    }

    private void dateField(LinearLayout box, InspectionStore.Field field, String value) {
        LinearLayout row = new LinearLayout(this);
        Button choose = new Button(this);
        choose.setText(value.isEmpty() ? label(field) : label(field) + "  " + value);
        choose.setOnClickListener(view -> {
            String old = values.get(field.cell());
            date(old.isEmpty() ? LocalDate.now() : LocalDate.parse(old), selected -> {
                put(field.cell(), selected.toString());
                choose.setText(label(field) + "  " + selected);
            });
        });
        row.addView(choose, new LinearLayout.LayoutParams(0, -2, 1));
        Button clear = new Button(this);
        clear.setText("지우기");
        clear.setContentDescription(field.name() + " 날짜 지우기");
        clear.setOnClickListener(view -> {
            put(field.cell(), "");
            choose.setText(label(field));
        });
        row.addView(clear);
        box.addView(row);
        controls.put(field.cell(), choose);
    }

    private void watch(EditText input, java.util.function.Consumer<String> listener) {
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                listener.accept(value.toString().trim());
            }
            @Override public void afterTextChanged(Editable value) {}
        });
    }

    private void put(String field, String value) {
        values.put(field, value);
        inputChanged();
    }

    private void inputChanged() {
        if (!initialized) return;
        dirty = true;
        editVersion++;
        progress();
        if(paper!=null && !listMode)paper.values(sheetValues());
        ((TextView) findViewById(R.id.draft_status)).setText(R.string.saving_draft);
        draftTimer.removeCallbacks(autoSave);
        // 연속 입력이 멈춘 뒤 초안을 저장한다.
        draftTimer.postDelayed(autoSave, 700);
    }

    private void progress() {
        int required = 3, readings=0, entered=0;
        int complete = (value(site).isEmpty() ? 0 : 1) + (value(inspector).isEmpty() ? 0 : 1) + (inspectionDate == null ? 0 : 1);
        for (InspectionStore.Entry entry : fields) {
            InspectionStore.Field field = entry.field();
            if(field.kind()==InspectionStore.Kind.NUMBER){
                readings++;
                if(field.valid(values.get(field.cell())))entered++;
            }
            if (field.required()) {
                required++;
                if (field.valid(values.get(field.cell()))) complete++;
            }
        }
        ((TextView) findViewById(R.id.progress_text)).setText("필수 입력 " + (100 * complete / required) + "% · " + complete + "/" + required + (readings==0?"":" · 측정 "+entered+"/"+readings));
        ((ProgressBar) findViewById(R.id.field_progress)).setProgress(100 * complete / required);
        Button remaining = findViewById(R.id.remaining_readings);
        remaining.setVisibility(readings == 0 ? View.GONE : View.VISIBLE);
        remaining.setEnabled(entered < readings);
        remaining.setText(entered < readings ? getString(R.string.remaining_readings, readings - entered)
                : getString(R.string.all_readings_entered));
    }

    private String value(EditText edit) {
        return edit.getText().toString().trim();
    }

    private void saveInBackground() {
        long version = editVersion;
        String siteName = value(site);
        String inspectorName = value(inspector);
        String date = dateValue();
        String notes = value(note);
        Map<String, String> snapshot = new LinkedHashMap<>(values);
        FILE_IO.execute(() -> {
            try {
                synchronized (draftLock) {
                    if (version != editVersion) return;
                    store.saveInspection(inspectionId, siteName, inspectorName, date, notes, snapshot);
                }
                draftTimer.post(() -> {
                    if (version == editVersion && !isDestroyed()) saved();
                });
            } catch (RuntimeException error) {
                android.util.Log.w("InspectFlow", "Draft save failed", error);
                draftTimer.post(() -> {
                    if (version == editVersion && !isDestroyed())
                        ((TextView) findViewById(R.id.draft_status)).setText(R.string.failed_draft);
                });
            }
        });
    }

    private void saved() {
        dirty = false;
        ((TextView) findViewById(R.id.draft_status)).setText(R.string.saved_draft);
    }

    private boolean save() {
        draftTimer.removeCallbacks(autoSave);
        if (!dirty) return true;
        // A lifecycle or explicit save must finish before another screen reads this record.
        editVersion++;
        try {
            synchronized (draftLock) {
                store.saveInspection(inspectionId, value(site), value(inspector), dateValue(), value(note), values);
            }
            saved();
            return true;
        } catch (RuntimeException error) {
            ((TextView) findViewById(R.id.draft_status)).setText(R.string.failed_draft);
            if (!isFinishing() && !isDestroyed()) error(error);
            return false;
        }
    }

    // 배터리 방송을 받아 잔량과 저전력 안내를 갱신한다.
    private void updateBattery(Intent intent) {
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        boolean charging = plugged != 0;
        int percent = level >= 0 && scale > 0 ? Math.min(100, 100 * level / scale) : -1;
        String status = percent < 0 ? "배터리 상태 확인 불가" : "배터리 " + percent + "%" + (charging ? " · 전원 연결" : "");
        ((TextView) findViewById(R.id.battery_status)).setText(status);
        findViewById(R.id.battery_warning).setVisibility(percent >= 0 && percent <= 15 && !charging ? View.VISIBLE : View.GONE);
    }

    private void focus(String key) {
        if (key == null) return;
        showList(true);
        View target = controls.get(key);
        if (target == null) return;
        if (!target.isShown()) {
            InspectionStore.Field field = byAddress.get(key);
            filter = field == null ? Group.INFO : Group.of(field.kind());
            applyFilter();
        }
        ScrollView scroll = findViewById(R.id.inspection_scroll);
        scroll.post(() -> {
            android.graphics.Rect rect = new android.graphics.Rect();
            target.getDrawingRect(rect);
            scroll.offsetDescendantRectToMyCoords(target, rect);
            target.requestFocus();
            scroll.scrollTo(0, Math.max(0, rect.top - dp(44)));
        });
    }

    private void choosePhoto() {
        new AlertDialog.Builder(this).setTitle("사진 추가").setItems(new String[]{"앨범에서 선택", "카메라 촬영"},
                (dialog, which) -> {
                    if (!save()) return;
                    if (which == 0) {
                        pickPhoto();
                    } else {
                        camera();
                    }
                }).show();
    }

    private void pickPhoto() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                startActivityForResult(new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), PICK_PHOTO);
                return;
            } catch (ActivityNotFoundException ignored) { /* The document picker also grants access to one image. */ }
        }
        Intent files = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try { startActivityForResult(files, PICK_PHOTO); }
        catch (ActivityNotFoundException error) { message("사진 선택 앱을 열 수 없습니다."); }
    }

    private void camera() {
        try {
            File directory = new File(getCacheDir(), "camera");
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("촬영 파일을 준비하지 못했습니다.");
            cameraName = UUID.randomUUID() + ".jpg";
            File target = new File(directory, cameraName);
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", target);
            Intent capture = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            capture.setClipData(ClipData.newRawUri("점검 사진", uri));
            startActivityForResult(capture, CAMERA);
        } catch (ActivityNotFoundException error) {
            cameraName = null;
            message("카메라 앱을 사용할 수 없습니다. 사진 파일을 선택하세요.");
        } catch (IOException error) {
            error(error);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == RESULT && data != null) focus(data.getStringExtra(FOCUS));
        if (request == PICK_PHOTO && result == RESULT_OK && data != null && data.getData() != null) {
            if (AppFiles.externalContent(this, data.getData())) attach(data.getData(), null);
            else message("사진 선택기에서 이미지를 다시 선택하세요.");
        }
        if (request == CAMERA && cameraName != null) {
            File photo = new File(new File(getCacheDir(), "camera"), cameraName);
            cameraName = null;
            if (result == RESULT_OK && photo.isFile()) {
                attach(FileProvider.getUriForFile(this, getPackageName() + ".files", photo), photo);
            } else {
                photo.delete();
                if (result == RESULT_OK) message("촬영한 파일을 찾을 수 없습니다.");
            }
        }
    }

    private void attach(Uri uri, File temporary) {
        work("사진을 저장하는 중…", () -> {
            File output = AppFiles.newFile(this, "photos", ".jpg");
            boolean saved = false;
            try {
                AppFiles.savePhoto(this, uri, output);
                store.addPhoto(inspectionId, output.getName());
                saved = true;
                return output;
            } finally {
                if (!saved) output.delete();
                if (temporary != null) temporary.delete();
            }
        }, output -> refreshPhotos());
    }

    private void refreshPhotos() {
        photosBox.removeAllViews();
        List<InspectionStore.Photo> attached = store.photos(inspectionId);
        for (int index = 0; index < attached.size(); index++) {
            InspectionStore.Photo photo = attached.get(index);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            File file = AppFiles.file(this, "photos", photo.file());
            ImageView thumb = new ImageView(this);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 6;
            thumb.setImageBitmap(BitmapFactory.decodeFile(file.getAbsolutePath(), options));
            thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
            thumb.setContentDescription("첨부 사진 " + (index + 1));
            row.addView(thumb, new LinearLayout.LayoutParams(dp(76), dp(66)));
            TextView name = text("사진 " + (index + 1), 14, Color.BLACK);
            name.setPadding(dp(8), 0, 0, 0);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            Button remove = new Button(this, null, android.R.attr.borderlessButtonStyle);
            remove.setText("삭제");
            remove.setContentDescription(name.getText() + " 삭제");
            remove.setOnClickListener(view -> new AlertDialog.Builder(this).setMessage("첨부 사진을 삭제할까요?")
                    .setNegativeButton("취소", null).setPositiveButton("삭제", (dialog, which) -> {
                        store.removePhoto(inspectionId, photo);
                        refreshPhotos();
                    }).show());
            row.addView(remove);
            photosBox.addView(row);
        }
        photoButton.setEnabled(attached.size() < 3);
        photoButton.setText("사진 추가 (" + attached.size() + "/3)");
    }
}
