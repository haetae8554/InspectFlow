package kr.ac.kw.inspectflow;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class MappingActivity extends Screen {
    private InspectionStore.Template template;
    private DocxTemplate.Preview preview;
    private int tableIndex;
    private final Map<String, InspectionStore.Field> grouped = new LinkedHashMap<>();
    private final Map<String, InspectionStore.Field> fields = new LinkedHashMap<>();
    private final Map<String, InspectionStore.Field> settings = new LinkedHashMap<>();
    private final Map<String, TextView> cellViews = new LinkedHashMap<>();
    private final Map<String, DocxTemplate.Cell> candidates = new LinkedHashMap<>();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("문서 칸 연결");
        setContentView(R.layout.activity_mapping);
        LinearLayout tables = findViewById(R.id.docx_tables);
        tables.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (preview != null && r - l != oldR - oldL) tables.post(this::render);
        });
        findViewById(R.id.suggest_fields).setOnClickListener(view -> reviewSuggestions());
        findViewById(R.id.order_fields).setOnClickListener(view -> editOrder());
        findViewById(R.id.finish_mapping).setOnClickListener(view -> finish());
        try {
            template = store.template(getIntent().getLongExtra(InspectionStore.TEMPLATE_ID, -1));
            readFields();
            ((TextView) findViewById(R.id.mapping_name)).setText(template.name());
            work("문서 표를 읽는 중…", () -> TemplateFormat.stored(template.file()).read(AppFiles.file(this, "templates", template.file())),
                    doc -> {
                        preview = doc;
                        tableIndex = state == null ? 0 : Math.min(state.getInt("table"), doc.tables().size() - 1);
                        for (InspectionStore.Field field : DocxTemplate.defaultFields(doc)) {
                            // Preserve an existing form whose owner already linked the columns separately.
                            if (field.kind() == InspectionStore.Kind.CHOICE && field.options().stream().noneMatch(o ->
                                    settings.containsKey(o.cell()) && settings.get(o.cell()).kind() != InspectionStore.Kind.CHOICE)) {
                                for (InspectionStore.Option option : field.options()) grouped.put(option.cell(), field);
                            }
                        }
                        for (DocxTemplate.Table t : doc.tables()) for (List<DocxTemplate.Cell> row : t.rows())
                            for (DocxTemplate.Cell cell : row) if (cell.editable()) candidates.put(cell.key(), cell);
                        render();
                    });
        } catch (IllegalArgumentException error) {
            error(error);
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("table", tableIndex);
    }

    private void editOrder() {
        if (preview == null) return;
        List<InspectionStore.Field> ordered = store.fields(template.id());
        if (ordered.isEmpty()) { message("순서를 바꿀 항목을 먼저 연결하세요."); return; }
        String[] names = new String[ordered.size()];
        for (int i = 0; i < names.length; i++) {
            InspectionStore.Field field = ordered.get(i);
            names[i] = (i + 1) + ". " + field.name() + " · " + location(candidates.get(field.cell()));
        }
        new AlertDialog.Builder(this).setTitle("입력 순서 · 옮길 항목 선택")
                .setItems(names, (d, from) -> new AlertDialog.Builder(this)
                        .setTitle("몇 번째에 입력할까요?").setItems(names, (target, to) -> {
                            InspectionStore.Field field = ordered.remove(from);
                            ordered.add(to, field);
                            store.orderFields(template.id(), ordered);
                            editOrder();
                        }).setNegativeButton("취소", null).show())
                .setNeutralButton("원본 표 순서", (d, w) -> {
                    List<InspectionStore.Field> original = new ArrayList<>();
                    for (DocxTemplate.Table table : preview.tables()) for (List<DocxTemplate.Cell> row : table.rows())
                        for (DocxTemplate.Cell cell : row) if (fields.containsKey(cell.key())) original.add(fields.get(cell.key()));
                    store.orderFields(template.id(), original);
                    editOrder();
                }).setPositiveButton("완료", null).show();
    }

    private void render() {
        LinearLayout container = findViewById(R.id.docx_tables);
        if (container.getWidth() == 0 || isDestroyed() || isFinishing()) return;
        container.removeAllViews();
        cellViews.clear();
        boolean paged = preview.large();
        if (paged) {
            Button choose = new Button(this);
            choose.setText("표 선택 · " + (tableIndex + 1) + " / " + preview.tables().size());
            List<String> names = new ArrayList<>();
            for (DocxTemplate.Table table : preview.tables()) {
                String heading = table.title();
                if (heading.isEmpty()) heading = table.rows().get(0).stream()
                        .map(DocxTemplate.Cell::text).filter(s -> !s.isEmpty()).findFirst().orElse("제목 없음");
                names.add((names.size() + 1) + ". " + heading);
            }
            choose.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("연결할 원본 표")
                    .setItems(names.toArray(new String[0]), (d, i) -> { tableIndex = i; render(); }).show());
            container.addView(choose);
        }
        if (!preview.title().isEmpty() && !preview.title().equals(template.name())
                && preview.tables().stream().noneMatch(table -> table.title().equals(preview.title()))) {
            paragraph(container, preview.title());
        }
        int index = 0;
        for (DocxTemplate.Table table : preview.tables()) {
            index++;
            if (paged && index != tableIndex + 1) continue;
            String heading = table.title();
            if (heading.equals(template.name())) heading = template.builtIn() && index == 1 ? "기본 정보" : "";
            title(container, heading.isEmpty() ? "표 " + index : heading);
            int[] edges = columnEdges(table, container.getWidth());
            HorizontalScrollView scroll = new HorizontalScrollView(this);
            scroll.setFillViewport(false);
            LinearLayout grid = new LinearLayout(this);
            grid.setOrientation(LinearLayout.VERTICAL);
            for (List<DocxTemplate.Cell> row : table.rows()) {
                boolean header = row == table.rows().get(0) && row.stream().noneMatch(DocxTemplate.Cell::editable);
                LinearLayout line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                int column = 0;
                for (DocxTemplate.Cell cell : row) {
                    if (cell.column() > column) line.addView(new View(this),
                            new LinearLayout.LayoutParams(edges[cell.column()] - edges[column], 1));
                    TextView view = text("", 12, getColor(R.color.text_primary));
                    view.setGravity(Gravity.CENTER_VERTICAL);
                    view.setMinHeight(dp(cell.editable() ? 48 : 32));
                    view.setPadding(dp(6), dp(3), dp(6), dp(3));
                    if (header) view.setTypeface(null, Typeface.BOLD);
                    int end = cell.column() + cell.span();
                    line.addView(view, new LinearLayout.LayoutParams(edges[end] - edges[cell.column()], ViewGroup.LayoutParams.MATCH_PARENT));
                    if (cell.editable()) {
                        cellViews.put(cell.key(), view);
                        // 짧게 누르면 연결·해제하고, 길게 누르면 칸 설정을 연다.
                        view.setOnClickListener(clicked -> saveField(setting(cell), unlinked(cell.key())));
                        view.setOnLongClickListener(held -> { editCell(cell); return true; });
                    }
                    if (cell.editable()) updateCell(cell, view);
                    else {
                        view.setText(cellLabel(cell));
                        view.setBackground(cellBackground(header ? getColor(R.color.table_header) : Color.WHITE, getColor(R.color.rule)));
                    }
                    column = cell.column() + cell.span();
                }
                grid.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            scroll.addView(grid);
            container.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        updateStatus();
    }

    // All rows share the same boundaries, including rows with merged cells.
    private int[] columnEdges(DocxTemplate.Table table, int viewport) {
        int columns = 0;
        for (List<DocxTemplate.Cell> row : table.rows()) {
            DocxTemplate.Cell last = row.get(row.size() - 1);
            columns = Math.max(columns, last.column() + last.span());
        }
        Paint paint = text("", 12, Color.BLACK).getPaint();
        int[] preferred = new int[columns];
        int minimum = dp(48);
        Arrays.fill(preferred, minimum);
        for (List<DocxTemplate.Cell> row : table.rows()) for (DocxTemplate.Cell cell : row) {
            int desired = Math.min(dp(180), (int) Math.ceil(paint.measureText(cellLabel(cell))) + dp(cell.editable() ? 26 : 12));
            int perColumn = desired / cell.span();
            for (int c = cell.column(); c < cell.column() + cell.span(); c++)
                preferred[c] = Math.max(preferred[c], perColumn);
        }
        int[] edges = new int[columns + 1];
        int[] bases = new int[columns];
        int[] weights = new int[columns];
        int baseTotal = 0, totalWeight = 0;
        for (int c = 0; c < columns; c++) {
            bases[c] = Math.min(preferred[c], dp(68));
            baseTotal += bases[c];
            // Give short labels some breathing room while prioritizing longer values.
            weights[c] = preferred[c] - bases[c] + Math.max(1, preferred[c] / 3);
            totalWeight += weights[c];
        }
        int spare = Math.max(0, viewport - baseTotal);
        int weight = 0, base = 0;
        for (int c = 0; c < columns; c++) {
            base += bases[c];
            weight += weights[c];
            edges[c + 1] = base + (int) ((long) spare * weight / totalWeight);
        }
        return edges;
    }

    private boolean unlinked(String key) {
        InspectionStore.Field group = grouped.get(key);
        return !fields.containsKey(group == null ? key : group.cell());
    }

    private void updateStatus() {
        ((TextView) findViewById(R.id.mapping_status)).setText(getString(R.string.mapping_status, preview.available(), (int) candidates.keySet().stream().filter(key -> !unlinked(key)).count())
                + "\n" + getString(R.string.mapping_hint));
        boolean hasSuggestions = cellViews.keySet().stream().anyMatch(this::unlinked);
        findViewById(R.id.suggest_fields).setVisibility(hasSuggestions ? View.VISIBLE : View.GONE);
        findViewById(R.id.suggest_fields).setEnabled(hasSuggestions);
        findViewById(R.id.finish_mapping).setEnabled(!fields.isEmpty());
    }

    private void reviewSuggestions() {
        List<InspectionStore.Field> options = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (DocxTemplate.Cell cell : candidates.values()) {
            if (!cellViews.containsKey(cell.key()) || !unlinked(cell.key())) continue;
            InspectionStore.Field group = grouped.get(cell.key());
            if (group != null && !group.cell().equals(cell.key())) continue;
            InspectionStore.Field field = setting(cell);
            String type = field.kind().label + (field.unit().isEmpty() ? "" : " (" + field.unit() + ")");
            labels.add(field.name() + "  ·  " + type + "\n" + location(cell));
            options.add(field);
        }
        boolean[] selected = new boolean[options.size()];
        Arrays.fill(selected, true);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.choose_suggestions)
                .setMultiChoiceItems(labels.toArray(new String[0]), selected, (choice, index, checked) -> {
                    selected[index] = checked;
                    updateSelection((AlertDialog) choice, selected);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.suggest_fields, (choice, button) -> {
                    List<InspectionStore.Field> accepted = new ArrayList<>();
                    for (int index = 0; index < selected.length; index++) {
                        if (selected[index]) accepted.add(options.get(index));
                    }
                    work("항목을 연결하는 중…", () -> {
                        store.addSuggestedFields(template.id(), accepted);
                        return true;
                    }, saved -> {
                        readFields();
                        render();
                    });
                }).create();
        dialog.setOnShowListener(ignored -> updateSelection(dialog, selected));
        dialog.show();
    }

    private void updateSelection(AlertDialog dialog, boolean[] selected) {
        int count = 0;
        for (boolean checked : selected) if (checked) count++;
        Button apply = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        apply.setText(getString(R.string.apply_suggestions, count));
        apply.setEnabled(count > 0);
    }

    private String location(DocxTemplate.Cell cell) {
        String[] address = cell.key().split(":");
        return getString(R.string.cell_location, Integer.parseInt(address[0]) + 1,
                Integer.parseInt(address[1]) + 1, cell.column() + 1);
    }

    private String cellLabel(DocxTemplate.Cell cell) {
        InspectionStore.Field group = grouped.get(cell.key());
        if (group != null) for (InspectionStore.Option option : group.options())
            if (option.cell().equals(cell.key())) return option.label();
        InspectionStore.Field field = settings.get(cell.key());
        return field != null ? field.name() + (field.unit().isEmpty() ? "" : " (" + field.unit() + ")")
                : cell.editable() ? cell.suggestion()
                : cell.continued() && !cell.text().isEmpty() ? "↳ " + cell.text() : cell.text();
    }

    private GradientDrawable cellBackground(int fill, int stroke) {
        GradientDrawable block = new GradientDrawable();
        block.setColor(fill);
        block.setStroke(1, stroke);
        return block;
    }

    private void updateCell(DocxTemplate.Cell cell, TextView view) {
        boolean linked = !unlinked(cell.key());
        String label = cellLabel(cell);
        view.setText(linked ? "✓ " + label : label);
        view.setTextColor(getColor(R.color.kw_brown_dark));
        GradientDrawable block = cellBackground(getColor(linked ? R.color.cell_linked : R.color.cell_available),
                getColor(R.color.cell_outline));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.cell_ripple)), block, null));
        view.setContentDescription((linked ? "연결됨, 눌러 해제 " : "눌러 연결 ") + label + ", " + location(cell));
        view.setFocusable(true);
    }

    private void readFields() {
        fields.clear();
        settings.clear();
        for (InspectionStore.Field f : store.fields(template.id())) fields.put(f.cell(), f);
        for (InspectionStore.Field f : store.fields(template.id(), false)) settings.put(f.cell(), f);
    }

    private InspectionStore.Field setting(DocxTemplate.Cell cell) {
        InspectionStore.Field group = grouped.get(cell.key());
        String key = group == null ? cell.key() : group.cell();
        InspectionStore.Field saved = settings.get(key);
        return saved != null ? saved : group != null ? group : DocxTemplate.suggest(cell);
    }

    private void editCell(DocxTemplate.Cell cell) {
        InspectionStore.Field group = grouped.get(cell.key());
        InspectionStore.Field initial = setting(cell);
        LinearLayout box = form();
        paragraph(box, location(cell));
        EditText name = edit(box, "항목 이름", initial.name(), InputType.TYPE_CLASS_TEXT, 100, false);
        paragraph(box, "입력 유형");
        Spinner types = new Spinner(this);
        List<String> labels = new ArrayList<>();
        for (InspectionStore.Kind kind : InspectionStore.Kind.values())
            if (kind != InspectionStore.Kind.CHOICE || group != null) labels.add(kind.label);
        options(types, labels);
        types.setSelection(initial.kind().ordinal());
        types.setEnabled(group == null);
        box.addView(types);
        EditText unit = edit(box, "문서에 이미 있는 단위", initial.unit(), InputType.TYPE_CLASS_TEXT, 12, false);
        Switch required = new Switch(this);
        required.setText("필수 입력");
        required.setChecked(initial.required());
        required.setMinHeight(dp(50));
        box.addView(required);
        types.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int index, long id) {
                InspectionStore.Kind kind = InspectionStore.Kind.values()[index];
                required.setEnabled(kind.manual());
                unit.setEnabled(kind == InspectionStore.Kind.NUMBER);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        ScrollView scroller = new ScrollView(this);
        scroller.addView(box);
        AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle("입력 항목 설정").setView(scroller)
                .setNegativeButton("취소", null).setPositiveButton("저장", null);
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(view -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) {
                name.setError("이름을 입력하세요.");
                return;
            }
            InspectionStore.Kind kind = InspectionStore.Kind.values()[types.getSelectedItemPosition()];
            String measurementUnit = kind == InspectionStore.Kind.NUMBER ? unit.getText().toString().trim() : "";
            saveField(new InspectionStore.Field(initial.cell(), value, kind, measurementUnit,
                    kind.manual() && required.isChecked(), initial.options()), !unlinked(cell.key()));
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void saveField(InspectionStore.Field field, boolean linked) {
        try {
            store.saveField(template.id(), field, linked);
        } catch (RuntimeException failure) {
            error(failure);
            return;
        }
        settings.put(field.cell(), field);
        if (linked) fields.put(field.cell(), field);
        else fields.remove(field.cell());
        // Update in place so successive taps keep both scroll positions.
        List<String> keys = field.kind() == InspectionStore.Kind.CHOICE
                ? field.options().stream().map(InspectionStore.Option::cell).collect(java.util.stream.Collectors.toList()) : java.util.Collections.singletonList(field.cell());
        for (String key : keys) {
            TextView view = cellViews.get(key);
            if (view != null) updateCell(candidates.get(key), view);
        }
        updateStatus();
    }
}
