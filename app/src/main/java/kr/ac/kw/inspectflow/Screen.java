package kr.ac.kw.inspectflow;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.MenuItem;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

abstract class Screen extends Activity {
    static final ExecutorService FILE_IO = Executors.newSingleThreadExecutor();
    InspectionStore store;
    private AlertDialog working;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = InspectionStore.get(this);
        if (getActionBar() != null && !(this instanceof MainActivity)) {
            getActionBar().setDisplayHomeAsUpEnabled(true);
        }
    }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override protected void onDestroy() {
        if (working != null) working.dismiss();
        super.onDestroy();
    }

    int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    void title(LinearLayout parent, String value) {
        TextView section = text(value, 16, getColor(R.color.text_primary));
        section.setTypeface(null, Typeface.BOLD);
        section.setPadding(0, dp(10), 0, dp(4));
        parent.addView(section);
    }

    void paragraph(LinearLayout parent, String value) {
        TextView line = text(value, 14, getColor(R.color.text_primary));
        line.setPadding(0, dp(4), 0, dp(4));
        parent.addView(line);
    }

    LinearLayout form() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(6), dp(18), dp(6));
        return box;
    }

    EditText edit(LinearLayout parent, String label, String value, int inputType, int limit, boolean multiline) {
        TextView fieldLabel = text(label, 14, getColor(R.color.text_secondary));
        fieldLabel.setPadding(0, dp(8), 0, 0);
        parent.addView(fieldLabel);
        EditText field = new EditText(this);
        field.setId(android.view.View.generateViewId());
        fieldLabel.setLabelFor(field.getId());
        field.setInputType(inputType);
        field.setSingleLine(!multiline);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        field.setText(value);
        field.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(field);
        return field;
    }

    void options(Spinner spinner, List<String> labels) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
    }

    void date(LocalDate current, Consumer<LocalDate> selected) {
        new DatePickerDialog(this, (view, year, month, day) -> selected.accept(LocalDate.of(year, month + 1, day)),
                current.getYear(), current.getMonthValue() - 1, current.getDayOfMonth()).show();
    }

    void go(Class<? extends Activity> target, String key, long id) {
        startActivity(new Intent(this, target).putExtra(key, id));
    }

    void chooseArea(Runnable changed) {
        java.util.List<AreaBook.Area> areas = store.zones.areas();
        String[] labels = areas.stream().map(AreaBook.Area::name).toArray(String[]::new);
        int selected = areas.indexOf(store.zones.active());
        new AlertDialog.Builder(this).setTitle("관리구역 선택").setSingleChoiceItems(labels, selected, (dialog, index) -> {
            store.zones.select(areas.get(index).id());
            dialog.dismiss();
            changed.run();
        }).setNegativeButton("닫기", null).show();
    }

    void tabs(LinearLayout root) {
        LinearLayout bar = new LinearLayout(this);
        nav(bar, "점검표", MainActivity.class);
        nav(bar, "점검 이력", HistoryActivity.class);
        nav(bar, "설정", SettingsActivity.class);
        root.addView(bar);
    }

    private void nav(LinearLayout bar, String label, Class<? extends Activity> target) {
        android.widget.Button tab = new android.widget.Button(this, null, android.R.attr.borderlessButtonStyle);
        tab.setText(label);
        boolean selected = getClass() == target;
        tab.setSelected(selected);
        if (selected) {
            tab.setTypeface(null, Typeface.BOLD);
            tab.setBackgroundColor(getColor(R.color.cell_linked));
        } else {
            tab.setOnClickListener(v -> {
                Intent intent = new Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(intent);
                if (!(this instanceof MainActivity)) finish();
            });
        }
        bar.addView(tab, new LinearLayout.LayoutParams(0, dp(48), 1));
    }

    void message(String value) {
        Toast.makeText(this, value, Toast.LENGTH_SHORT).show();
    }

    AlertDialog error(Exception error) {
        android.util.Log.w("InspectFlow", "Operation failed", error);
        String detail = error.getMessage();
        String userMessage = (error instanceof IOException || error instanceof IllegalArgumentException
                || error instanceof IllegalStateException) && detail != null && detail.matches("(?s).*[가-힣].*")
                ? detail : "작업을 완료하지 못했습니다. 파일이나 입력 내용을 확인하세요.";
        return new AlertDialog.Builder(this).setMessage(userMessage).setPositiveButton("확인", null).show();
    }

    <T> void work(String label, Callable<T> task, Consumer<T> success) {
        if (working != null) return;
        working = new AlertDialog.Builder(this).setMessage(label).setCancelable(false).show();
        FILE_IO.execute(() -> {
            try {
                T value = task.call();
                runOnUiThread(() -> {
                    finishWork();
                    if (!isFinishing() && !isDestroyed()) success.accept(value);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    finishWork();
                    if (!isFinishing() && !isDestroyed()) error(error);
                });
            }
        });
    }

    private void finishWork() {
        if (working != null) working.dismiss();
        working = null;
    }
}
