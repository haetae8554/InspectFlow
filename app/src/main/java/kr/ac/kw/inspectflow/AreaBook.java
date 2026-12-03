package kr.ac.kw.inspectflow;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteDatabase;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class AreaBook {
    enum Cycle {
        DAY("매일"), WEEK("매주 월요일"), MONTH("매월 1일");
        final String label;
        Cycle(String label) { this.label = label; }
        LocalDate start(LocalDate day) {
            return switch (this) {
                case DAY -> day;
                case WEEK -> day.minusDays(day.getDayOfWeek().getValue() - 1);
                case MONTH -> day.withDayOfMonth(1);
            };
        }
    }
    record Area(long id, String name, Cycle cycle) {}
    private final InspectionStore store;
    AreaBook(InspectionStore store) { this.store = store; }

    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE areas(id INTEGER PRIMARY KEY, name TEXT NOT NULL UNIQUE, cycle TEXT NOT NULL DEFAULT 'DAY' CHECK(cycle IN ('DAY','WEEK','MONTH')))");
        db.execSQL("INSERT INTO areas(id,name) VALUES(1,'기본 구역')");
        db.execSQL("CREATE TABLE preferences(id INTEGER PRIMARY KEY CHECK(id=1), auto_date INTEGER NOT NULL DEFAULT 1, active_area INTEGER NOT NULL REFERENCES areas(id))");
        db.execSQL("INSERT INTO preferences(id,active_area) VALUES(1,1)");
        db.execSQL("CREATE TABLE area_templates(area_id INTEGER NOT NULL REFERENCES areas(id), template_id INTEGER NOT NULL REFERENCES templates(id) ON DELETE CASCADE, PRIMARY KEY(area_id,template_id))");
        db.execSQL("INSERT INTO area_templates SELECT 1,id FROM templates");
        db.execSQL("ALTER TABLE inspections ADD COLUMN area_id INTEGER REFERENCES areas(id)");
        db.execSQL("UPDATE inspections SET area_id=1");
        db.execSQL("CREATE INDEX inspections_area_period ON inspections(area_id,complete,date,template_id)");
        db.execSQL("ALTER TABLE templates ADD COLUMN asset TEXT");
        db.execSQL("UPDATE templates SET asset='weekly-electrical.docx' WHERE built_in=1");
    }

    List<Area> areas() {
        List<Area> list = new ArrayList<>();
        try (Cursor c = store.getReadableDatabase().rawQuery("SELECT id,name,cycle FROM areas ORDER BY id", null)) {
            while (c.moveToNext()) list.add(readArea(c));
        }
        return list;
    }

    Area active() {
        try (Cursor c = store.getReadableDatabase().rawQuery("SELECT a.id,a.name,a.cycle FROM preferences p JOIN areas a ON a.id=p.active_area", null)) {
            if (!c.moveToFirst()) throw new IllegalStateException("관리구역을 찾을 수 없습니다.");
            return readArea(c);
        }
    }

    private Area readArea(Cursor c) { return new Area(c.getLong(0), c.getString(1), Cycle.valueOf(c.getString(2))); }

    void select(long area) {
        store.getWritableDatabase().execSQL("UPDATE preferences SET active_area=? WHERE id=1", new Object[]{area});
    }

    void add(String name) {
        name = name.trim();
        if (name.isEmpty()) throw new IllegalArgumentException("구역 이름을 입력하세요.");
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues row = new ContentValues();
            row.put("name", name);
            select(db.insertOrThrow("areas", null, row));
            db.setTransactionSuccessful();
        } catch (SQLiteConstraintException e) {
            throw new IllegalArgumentException("이미 등록된 구역 이름입니다.", e);
        } finally { db.endTransaction(); }
    }

    void setCycle(long area, Cycle cycle) {
        store.getWritableDatabase().execSQL("UPDATE areas SET cycle=? WHERE id=?", new Object[]{cycle.name(), area});
    }

    boolean normalVerdict() {
        return DatabaseUtils.longForQuery(store.getReadableDatabase(),"SELECT normal_verdict FROM preferences WHERE id=1",null)==1;
    }
    void setNormalVerdict(boolean enabled) {
        store.getWritableDatabase().execSQL("UPDATE preferences SET normal_verdict=? WHERE id=1", new Object[]{enabled?1:0});
    }

    boolean autoDate() {
        return DatabaseUtils.longForQuery(store.getReadableDatabase(), "SELECT auto_date FROM preferences WHERE id=1", null) == 1;
    }

    void setAutoDate(boolean enabled) {
        store.getWritableDatabase().execSQL("UPDATE preferences SET auto_date=? WHERE id=1", new Object[]{enabled ? 1 : 0});
    }

    Set<Long> assigned(long area) {
        Set<Long> ids = new HashSet<>();
        try (Cursor c = store.getReadableDatabase().rawQuery("SELECT template_id FROM area_templates WHERE area_id=?", new String[]{Long.toString(area)})) {
            while (c.moveToNext()) ids.add(c.getLong(0));
        }
        return ids;
    }

    void assign(long area, long template) {
        store.getWritableDatabase().execSQL("INSERT OR IGNORE INTO area_templates(area_id,template_id) VALUES(?,?)", new Object[]{area, template});
    }

    void replaceAssignments(long area, Set<Long> ids) {
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("area_templates", "area_id=?", new String[]{Long.toString(area)});
            for (long template : ids) assign(area, template);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    // 이번 주기에 완료한 양식은 구역별로 한 번만 센다.
    Set<Long> completed(Area area, LocalDate today) {
        Set<Long> ids = new HashSet<>();
        try (Cursor c = store.getReadableDatabase().rawQuery("""
                SELECT DISTINCT t.template_id FROM area_templates t JOIN inspections i
                  ON i.area_id=t.area_id AND i.template_id=t.template_id
                WHERE t.area_id=? AND i.complete=1 AND i.date BETWEEN ? AND ?
                """, new String[]{Long.toString(area.id()), area.cycle().start(today).toString(), today.toString()})) {
            while (c.moveToNext()) ids.add(c.getLong(0));
        }
        return ids;
    }

    long findAsset(String asset) {
        try (Cursor c = store.getReadableDatabase().rawQuery("SELECT id FROM templates WHERE asset=? ORDER BY id LIMIT 1", new String[]{asset})) {
            return c.moveToFirst() ? c.getLong(0) : -1;
        }
    }
}
