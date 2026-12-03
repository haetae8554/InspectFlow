package kr.ac.kw.inspectflow;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** HWP와 HWPX에 기록된 셀 주소로 병합된 표를 읽는다. */
final class HancomTables<T> {
    record Slot<T>(int column, int width, int height, String text, boolean writable, T target) {}
    final List<DocxTemplate.Table> tables = new ArrayList<>();
    final Map<String, T> targets = new LinkedHashMap<>();
    private int cellCount;

    void add(String title, List<List<Slot<T>>> source) throws IOException {
        List<List<DocxTemplate.Cell>> rows = new ArrayList<>();
        int[] occupiedUntil = new int[64];
        DocxTemplate.Cell[] origin = new DocxTemplate.Cell[64];
        int table = tables.size();
        for (int y = 0; y < source.size(); y++) {
            List<Slot<T>> slots = source.get(y);
            slots.sort(Comparator.comparingInt(Slot::column));
            List<DocxTemplate.Cell> row = new ArrayList<>();
            int index = 0;
            for (int x = 0; x < 64;) {
                if (occupiedUntil[x] > y) {
                    DocxTemplate.Cell top = origin[x];
                    row.add(new DocxTemplate.Cell("", x, top.span(), top.text(), "", "", false, true));
                    x += top.span();
                } else if (index < slots.size() && slots.get(index).column() == x) {
                    Slot<T> slot = slots.get(index++);
                    if (slot.width() <= 0 || slot.width() > 64 - x || slot.height() < 1 || slot.height() > source.size() - y)
                        throw invalidGrid();
                    for (int i = x; i < x + slot.width(); i++) if (occupiedUntil[i] > y) throw invalidGrid();
                    String next = index < slots.size() && slots.get(index).column() == x + slot.width()
                            ? slots.get(index).text() : "";
                    String key = table + ":" + y + ":" + x;
                    DocxTemplate.Cell cell = DocxTemplate.hancomCell(key, x, slot.width(), slot.text(), next,
                            slot.writable(), rows, row, table);
                    row.add(cell);
                    if (cell.editable()) targets.put(key, slot.target());
                    for (int i = x; i < x + slot.width(); i++) {
                        occupiedUntil[i] = y + slot.height();
                        origin[i] = cell;
                    }
                    x += slot.width();
                } else {
                    x++;
                }
            }
            if (index != slots.size() || row.isEmpty()) throw invalidGrid();
            cellCount += row.size();
            if (cellCount > 8192) throw new IOException("표가 너무 큽니다. 작은 양식으로 나눠 주세요.");
            rows.add(row);
        }
        if (!rows.isEmpty()) tables.add(new DocxTemplate.Table(title, rows));
    }

    static IOException invalidGrid() {
        return new IOException("표의 행·열 또는 병합 위치를 읽을 수 없습니다.");
    }
}

