package kr.ac.kw.inspectflow;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.io.File;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class InspectionStore extends SQLiteOpenHelper {
    static final String TEMPLATE_ID = "template_id";
    static final String INSPECTION_ID = "inspection_id";

    enum Kind {
        VERDICT("판정"), NUMBER("숫자"), TEXT("텍스트"), DATE("날짜"),
        SITE("시설명으로 채우기"), INSPECTOR("점검자로 채우기"),
        INSPECTION_DATE("점검일로 채우기"), NOTE("특이사항으로 채우기"), CHOICE("등급 열 선택");

        final String label;
        Kind(String label) { this.label = label; }
        boolean manual() { return ordinal() <= DATE.ordinal() || this == CHOICE; }

        boolean valid(String value) {
            if (value == null || value.trim().isEmpty()) return false;
            try {
                return switch (this) {
                    case NUMBER -> {
                        new BigDecimal(value);
                        yield value.matches("-?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)");
                    }
                    case VERDICT -> "○".equals(value) || "△".equals(value) || "X".equals(value);
                    case DATE -> LocalDate.parse(value) != null;
                    default -> true;
                };
            } catch (NumberFormatException | DateTimeParseException error) {
                return false;
            }
        }
    }

    record Template(long id, String name, String file, boolean builtIn, int mapped) {}
    record Option(String cell, String label) {}
    record Field(String cell, String name, Kind kind, String unit, boolean required, List<Option> options) {
        Field(String cell, String name, Kind kind, String unit, boolean required) {
            this(cell, name, kind, unit, required, java.util.Collections.emptyList());
        }
        boolean valid(String value) {
            return kind == Kind.CHOICE ? options.stream().anyMatch(o -> o.label().equals(value)) : kind.valid(value);
        }
        // Only numeric cell addresses and recognized column labels are stored here.
        String storedOptions() {
            List<String> rows = new ArrayList<>();
            for (Option o : options) rows.add(o.cell() + "=" + o.label());
            return String.join("\n", rows);
        }
        static List<Option> readOptions(String stored) {
            List<Option> result = new ArrayList<>();
            if (!stored.isEmpty()) for (String pair : stored.split("\n")) {
                int split = pair.indexOf('=');
                result.add(new Option(pair.substring(0, split), pair.substring(split + 1)));
            }
            return result;
        }
    }
    record Entry(Field field, String value) {}
    record Photo(long id, String file) {}
    record Report(String format, String file, String name) {}
    record Reminder(long templateId, long time, boolean enabled) {}

    record Inspection(long id, long templateId, String templateName, String templateFile,
                      String site, String inspector, String date, String note,
                      boolean complete, int revision, int filled, int required, int repair, int bad) {
        String title() { return site.isEmpty() ? "시설명 미입력" : site; }
        String progress() { return (100 * filled / required) + "% · 필수 " + filled + "/" + required; }
    }

    private static final String PROGRESS = """
            SELECT i.*, t.name AS template_name, t.file AS template_file,
              (CASE WHEN i.site <> '' THEN 1 ELSE 0 END +
               CASE WHEN i.inspector <> '' THEN 1 ELSE 0 END + CASE WHEN i.date <> '' THEN 1 ELSE 0 END + IFNULL(e.filled, 0)) AS filled,
              3 + IFNULL(e.required, 0) AS needed, IFNULL(e.repair, 0) AS repair, IFNULL(e.bad, 0) AS bad
            FROM inspections i JOIN templates t ON t.id = i.template_id
            LEFT JOIN (SELECT inspection_id,
                SUM(CASE WHEN required = 1 AND valid = 1 THEN 1 ELSE 0 END) AS filled,
                SUM(required) AS required,
                SUM(CASE WHEN (kind = 'VERDICT' AND value = '△') OR (kind='CHOICE' AND value IN ('주의','수리요','보완')) THEN 1 ELSE 0 END) AS repair,
                SUM(CASE WHEN (kind = 'VERDICT' AND value = 'X') OR (kind='CHOICE' AND value IN ('불량','부적합','미흡')) THEN 1 ELSE 0 END) AS bad
                FROM inspection_values GROUP BY inspection_id) e ON e.inspection_id = i.id
            """;

    private static InspectionStore instance;
    private final Context context;
    final AreaBook zones = new AreaBook(this);

    static synchronized InspectionStore get(Context context) {
        if (instance == null) instance = new InspectionStore(context.getApplicationContext());
        return instance;
    }

    private InspectionStore(Context context) {
        super(context, "inspectflow.db", null, 5);
        this.context = context;
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("""
                CREATE TABLE templates (
                    id INTEGER PRIMARY KEY, name TEXT NOT NULL, file TEXT NOT NULL UNIQUE,
                    built_in INTEGER NOT NULL DEFAULT 0)
                """);
        db.execSQL("""
                CREATE TABLE template_fields (
                    template_id INTEGER NOT NULL REFERENCES templates(id) ON DELETE CASCADE,
                    cell TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL,
                    unit TEXT NOT NULL, required INTEGER NOT NULL, ordering INTEGER NOT NULL,
                    PRIMARY KEY (template_id, cell))
                """);
        db.execSQL("""
                CREATE TABLE inspections (
                    id INTEGER PRIMARY KEY, template_id INTEGER NOT NULL REFERENCES templates(id),
                    site TEXT NOT NULL DEFAULT '', inspector TEXT NOT NULL DEFAULT '',
                    date TEXT NOT NULL, note TEXT NOT NULL DEFAULT '', complete INTEGER NOT NULL DEFAULT 0,
                    revision INTEGER NOT NULL DEFAULT 0, updated INTEGER NOT NULL)
                """);
        db.execSQL("""
                CREATE TABLE inspection_values (
                    inspection_id INTEGER NOT NULL REFERENCES inspections(id) ON DELETE CASCADE,
                    cell TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, unit TEXT NOT NULL,
                    required INTEGER NOT NULL, ordering INTEGER NOT NULL, value TEXT NOT NULL DEFAULT '',
                    valid INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (inspection_id, cell))
                """);
        db.execSQL("""
                CREATE TABLE photos (
                    id INTEGER PRIMARY KEY, inspection_id INTEGER NOT NULL REFERENCES inspections(id) ON DELETE CASCADE,
                    file TEXT NOT NULL UNIQUE)
                """);
        db.execSQL("""
                CREATE TABLE reports (
                    inspection_id INTEGER NOT NULL REFERENCES inspections(id) ON DELETE CASCADE,
                    format TEXT NOT NULL, revision INTEGER NOT NULL, file TEXT NOT NULL, name TEXT NOT NULL,
                    PRIMARY KEY (inspection_id, format))
                """);
        db.execSQL("""
                CREATE TABLE reminders (
                    id INTEGER PRIMARY KEY CHECK(id = 1),
                    template_id INTEGER NOT NULL REFERENCES templates(id) ON DELETE CASCADE,
                    time INTEGER NOT NULL, enabled INTEGER NOT NULL)
                """);
        db.execSQL("CREATE INDEX inspections_date ON inspections(date DESC, updated DESC)");
        db.execSQL("CREATE INDEX inspections_template ON inspections(template_id)");
        AreaBook.create(db);
        addChoiceColumns(db);
        addVerdictPreference(db);
        addLinkState(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 1) AreaBook.create(db);
        if (oldVersion < 3) addChoiceColumns(db);
        if (oldVersion < 4) addVerdictPreference(db);
        if (oldVersion < 5) addLinkState(db);
    }

    private static void addLinkState(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE template_fields ADD COLUMN linked INTEGER NOT NULL DEFAULT 1");
    }

    private static void addVerdictPreference(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE preferences ADD COLUMN normal_verdict INTEGER NOT NULL DEFAULT 1");
    }

    private static void addChoiceColumns(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE template_fields ADD COLUMN options TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE inspection_values ADD COLUMN options TEXT NOT NULL DEFAULT ''");
    }

    List<Template> templates() {
        List<Template> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery("""
                SELECT t.*, (SELECT COUNT(*) FROM template_fields f WHERE f.template_id = t.id AND f.linked = 1) AS mapped
                FROM templates t ORDER BY t.built_in DESC, t.id DESC
                """, null)) {
            while (cursor.moveToNext()) result.add(new Template(number(cursor, "id"), string(cursor, "name"),
                    string(cursor, "file"), number(cursor, "built_in") == 1, (int) number(cursor, "mapped")));
        }
        return result;
    }

    Template template(long id) {
        for (Template result : templates()) if (result.id() == id) return result;
        throw new IllegalArgumentException("양식을 찾을 수 없습니다.");
    }

    long addTemplate(String name, String file, String asset, long area, List<Field> initialFields) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues row = new ContentValues();
            row.put("name", name);
            row.put("file", file);
            row.put("built_in", asset != null);
            row.put("asset", asset);
            long id = db.insertOrThrow("templates", null, row);
            zones.assign(area, id);
            for (Field field : initialFields) {
                writeField(db, id, field, true);
            }
            db.setTransactionSuccessful();
            return id;
        } finally {
            db.endTransaction();
        }
    }

    record TemplateUsage(long drafts, long completed) {
        boolean hasInspections() { return drafts + completed > 0; }
    }

    TemplateUsage templateUsage(long templateId) {
        try (Cursor cursor = getReadableDatabase().rawQuery("""
                SELECT COUNT(*) - COUNT(CASE WHEN complete = 1 THEN 1 END),
                       COUNT(CASE WHEN complete = 1 THEN 1 END)
                FROM inspections WHERE template_id = ?
                """, id(templateId))) {
            cursor.moveToFirst();
            return new TemplateUsage(cursor.getLong(0), cursor.getLong(1));
        }
    }

    boolean deleteTemplate(Template template, TemplateUsage confirmed) {
        SQLiteDatabase db = getWritableDatabase();
        List<File> files = new ArrayList<>();
        db.beginTransaction();
        try {
            if (!templateUsage(template.id()).equals(confirmed)) return false;
            String key = Long.toString(template.id());
            try (Cursor cursor = db.rawQuery("""
                    SELECT 'photos', p.file FROM photos p JOIN inspections i ON i.id = p.inspection_id WHERE i.template_id = ?
                    UNION ALL
                    SELECT 'reports', r.file FROM reports r JOIN inspections i ON i.id = r.inspection_id WHERE i.template_id = ?
                    """, new String[]{key, key})) {
                while (cursor.moveToNext()) files.add(AppFiles.file(context, cursor.getString(0), cursor.getString(1)));
            }
            db.delete("inspections", "template_id = ?", id(template.id()));
            if (db.delete("templates", "id = ? AND file = ?", new String[]{key, template.file()}) != 1)
                throw new IllegalStateException("이미 삭제된 양식입니다.");
            files.add(AppFiles.file(context, "templates", template.file()));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        // DB 삭제가 확정된 뒤 앱에 보관된 사본을 지운다.
        for (File file : files) {
            if (!file.delete() && file.exists()) android.util.Log.w("InspectFlow", "Could not remove a deleted template's local file");
        }
        return true;
    }

    List<Field> fields(long templateId) { return fields(templateId, true); }

    List<Field> fields(long templateId, boolean linkedOnly) {
        List<Field> fields = new ArrayList<>();
        String selection = linkedOnly ? "template_id = ? AND linked = 1" : "template_id = ?";
        try (Cursor cursor = getReadableDatabase().query("template_fields", null, selection,
                id(templateId), null, null, "ordering, cell")) {
            while (cursor.moveToNext()) fields.add(field(cursor));
        }
        return fields;
    }

    void saveField(long templateId, Field field, boolean linked) {
        writeField(getWritableDatabase(), templateId, field, linked);
    }

    void addSuggestedFields(long templateId, List<Field> selected) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            java.util.Set<String> mapped = new java.util.HashSet<>();
            for (Field field : fields(templateId)) mapped.add(field.cell());
            for (Field field : selected) {
                if (mapped.add(field.cell())) {
                    ContentValues enabled = new ContentValues();
                    enabled.put("linked", 1);
                    if (db.update("template_fields", enabled, "template_id=? AND cell=?",
                            new String[]{Long.toString(templateId), field.cell()}) == 0)
                        writeField(db, templateId, field, true);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private void writeField(SQLiteDatabase db, long templateId, Field field, boolean linked) {
        ContentValues row = new ContentValues();
        row.put("linked", linked);
        row.put("template_id", templateId);
        row.put("cell", field.cell());
        row.put("name", field.name());
        row.put("kind", field.kind().name());
        row.put("unit", field.unit());
        row.put("options", field.storedOptions());
        row.put("required", field.required());
        String[] key = {Long.toString(templateId), field.cell()};
        if (db.update("template_fields", row, "template_id=? AND cell=?", key) == 1) return;
        long last = android.database.DatabaseUtils.longForQuery(db,
                "SELECT COALESCE(MAX(ordering),-1) FROM template_fields WHERE template_id=?", id(templateId));
        row.put("ordering", last + 1);
        if (db.insertWithOnConflict("template_fields", null, row, SQLiteDatabase.CONFLICT_REPLACE) < 0) {
            throw new IllegalStateException("연결을 저장하지 못했습니다.");
        }
    }

    void orderFields(long templateId, List<Field> fields) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            // 연결된 칸만 재정렬해 해제된 칸의 순서를 보존한다.
            List<Long> positions = new ArrayList<>();
            try (Cursor cursor = db.rawQuery("SELECT ordering FROM template_fields WHERE template_id=? AND linked=1 ORDER BY ordering, cell", id(templateId))) {
                while (cursor.moveToNext()) positions.add(cursor.getLong(0));
            }
            int index = 0;
            for (Field field : fields) db.execSQL("UPDATE template_fields SET ordering=? WHERE template_id=? AND cell=?",
                    new Object[]{positions.get(index++), templateId, field.cell()});
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    long startInspection(long templateId,long area){return startInspection(templateId,area,java.util.Collections.emptyMap());}
    long startInspection(long templateId, long area, Map<String,String> seeds) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (fields(templateId).isEmpty()) throw new IllegalStateException("문서 칸을 먼저 연결하세요.");
            ContentValues row = new ContentValues();
            row.put("template_id", templateId);
            if (!zones.assigned(area).contains(templateId)) throw new IllegalStateException("이 구역에 양식을 먼저 추가하세요.");
            row.put("area_id", area);
            row.put("date", zones.autoDate() ? LocalDate.now().toString() : "");
            row.put("updated", System.currentTimeMillis());
            long inspectionId = db.insertOrThrow("inspections", null, row);
            // 점검을 시작할 때 연결된 셀 주소와 입력 순서를 복사한다.
            db.execSQL("""
                    INSERT INTO inspection_values (inspection_id, cell, name, kind, unit, required, ordering, options)
                    SELECT ?, cell, name, kind, unit, required, ordering, options FROM template_fields WHERE template_id = ? AND linked = 1
                    """, new Object[]{inspectionId, templateId});
            if (zones.normalVerdict()) {
                db.execSQL("UPDATE inspection_values SET value='○',valid=1 WHERE inspection_id=? AND kind='VERDICT'",new Object[]{inspectionId});
                for (Entry e : entries(inspectionId)) {
                    if(e.field().kind()==Kind.CHOICE && e.field().valid("양호"))
                        db.execSQL("UPDATE inspection_values SET value='양호',valid=1 WHERE inspection_id=? AND cell=?",new Object[]{inspectionId,e.field().cell()});
                }
            }
            ContentValues metadata=new ContentValues();
            for(Entry e:entries(inspectionId)){
                String value=seeds.get(e.field().cell());
                if(value==null)continue;
                switch(e.field().kind()){
                    case SITE -> metadata.put("site",value);
                    case INSPECTOR -> metadata.put("inspector",value);
                    case NOTE -> metadata.put("note",value);
                    case INSPECTION_DATE -> {if(Kind.DATE.valid(value))metadata.put("date",value);}
                    default -> {}
                }
                if(e.field().kind().manual() && e.field().valid(value))
                    db.execSQL("UPDATE inspection_values SET value=?,valid=1 WHERE inspection_id=? AND cell=?",new Object[]{value,inspectionId,e.field().cell()});
            }
            if(metadata.size()>0)db.update("inspections",metadata,"id=?",id(inspectionId));
            db.setTransactionSuccessful();
            return inspectionId;
        } finally {
            db.endTransaction();
        }
    }

    Inspection inspection(long inspectionId) {
        try (Cursor cursor = getReadableDatabase().rawQuery(PROGRESS + " WHERE i.id = ?", id(inspectionId))) {
            if (cursor.moveToFirst()) return inspection(cursor);
        }
        throw new IllegalArgumentException("점검 기록을 찾을 수 없습니다.");
    }

    List<Inspection> history(String site, String since, int status, long area) {
        List<Inspection> result = new ArrayList<>();
        StringBuilder query = new StringBuilder(PROGRESS).append(" WHERE 1 = 1");
        List<String> args = new ArrayList<>();
        if (area > 0) {
            query.append(" AND i.area_id = ?");
            args.add(Long.toString(area));
        }
        if (site != null) {
            query.append(" AND i.site = ?");
            args.add(site);
        }
        if (since != null) {
            query.append(" AND i.date >= ?");
            args.add(since);
        }
        if (status > 0) {
            query.append(" AND i.complete = ?");
            args.add(Integer.toString(status - 1));
        }
        query.append(" ORDER BY i.date DESC, i.updated DESC, i.id DESC");
        try (Cursor cursor = getReadableDatabase().rawQuery(query.toString(), args.toArray(new String[0]))) {
            while (cursor.moveToNext()) result.add(inspection(cursor));
        }
        return result;
    }

    Inspection latestDraft(long area) {
        try (Cursor cursor = getReadableDatabase().rawQuery(PROGRESS
                + " WHERE i.complete = 0 AND i.area_id=? ORDER BY i.updated DESC, i.id DESC LIMIT 1", id(area))) {
            return cursor.moveToFirst() ? inspection(cursor) : null;
        }
    }

    List<String> sites() {
        List<String> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT DISTINCT site FROM inspections WHERE site <> '' ORDER BY site", null)) {
            while (cursor.moveToNext()) result.add(cursor.getString(0));
        }
        return result;
    }

    List<Entry> entries(long inspectionId) {
        List<Entry> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query("inspection_values", null, "inspection_id = ?",
                id(inspectionId), null, null, "ordering, cell")) {
            while (cursor.moveToNext()) result.add(new Entry(field(cursor), string(cursor, "value")));
        }
        return result;
    }

    void saveInspection(long id, String site, String inspector, String date, String note, Map<String, String> values) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Inspection old = inspection(id);
            boolean changed = !old.site().equals(site) || !old.inspector().equals(inspector)
                    || !old.date().equals(date) || !old.note().equals(note);
            for (Entry item : entries(id)) {
                Field field = item.field();
                String value = values.get(field.cell());
                if (value == null || item.value().equals(value)) continue;
                changed = true;
                ContentValues row = new ContentValues();
                row.put("value", value);
                row.put("valid", field.valid(value));
                db.update("inspection_values", row, "inspection_id = ? AND cell = ?",
                        new String[]{Long.toString(id), field.cell()});
            }
            if (changed) {
                ContentValues row = new ContentValues();
                row.put("site", site);
                row.put("inspector", inspector);
                row.put("date", date);
                row.put("note", note);
                row.put("complete", 0);
                row.put("revision", old.revision() + 1);
                row.put("updated", System.currentTimeMillis());
                db.update("inspections", row, "id = ?", id(id));
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void complete(long inspectionId) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Inspection info = inspection(inspectionId);
            if (info.filled() != info.required() || entries(inspectionId).stream().anyMatch(
                    entry -> !entry.value().isEmpty() && !entry.field().valid(entry.value()))) {
                throw new IllegalStateException("필수 입력과 측정값을 확인하세요.");
            }
            ContentValues row = new ContentValues();
            row.put("complete", 1);
            row.put("updated", System.currentTimeMillis());
            db.update("inspections", row, "id = ?", id(inspectionId));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    List<Photo> photos(long inspectionId) {
        List<Photo> photos = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query("photos", null, "inspection_id = ?",
                id(inspectionId), null, null, "id")) {
            while (cursor.moveToNext()) photos.add(new Photo(number(cursor, "id"), string(cursor, "file")));
        }
        return photos;
    }

    void addPhoto(long inspectionId, String file) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (photos(inspectionId).size() >= 3) throw new IllegalStateException("사진은 3장까지 첨부할 수 있습니다.");
            ContentValues row = new ContentValues();
            row.put("inspection_id", inspectionId);
            row.put("file", file);
            db.insertOrThrow("photos", null, row);
            updateRevision(db, inspectionId);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void removePhoto(long inspectionId, Photo photo) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("photos", "id = ? AND inspection_id = ?",
                    new String[]{Long.toString(photo.id()), Long.toString(inspectionId)});
            updateRevision(db, inspectionId);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        AppFiles.file(context, "photos", photo.file()).delete();
    }

    private void updateRevision(SQLiteDatabase db, long id) {
        db.execSQL("UPDATE inspections SET revision = revision + 1, updated = ? WHERE id = ?",
                new Object[]{System.currentTimeMillis(), id});
    }

    List<Report> reports(long id, boolean currentOnly) {
        List<Report> reports = new ArrayList<>();
        String query = """
                SELECT r.* FROM reports r JOIN inspections i ON i.id = r.inspection_id
                WHERE r.inspection_id = ?
                """;
        if (currentOnly) query += " AND r.revision = i.revision";
        try (Cursor cursor = getReadableDatabase().rawQuery(query + " ORDER BY r.format", id(id))) {
            while (cursor.moveToNext()) reports.add(new Report(string(cursor, "format"),
                    string(cursor, "file"), string(cursor, "name")));
        }
        return reports;
    }

    void saveReport(Inspection inspection, Report report) {
        SQLiteDatabase db = getWritableDatabase();
        Report previous = null;
        db.beginTransaction();
        try {
            if (inspection(inspection.id()).revision() != inspection.revision()) {
                throw new IllegalStateException("점검이 수정되었습니다. 파일을 다시 저장하세요.");
            }
            for (Report item : reports(inspection.id(), false)) {
                if (item.format().equals(report.format())) previous = item;
            }
            ContentValues row = new ContentValues();
            row.put("inspection_id", inspection.id());
            row.put("revision", inspection.revision());
            row.put("format", report.format());
            row.put("file", report.file());
            row.put("name", report.name());
            if (db.insertWithOnConflict("reports", null, row, SQLiteDatabase.CONFLICT_REPLACE) < 0) {
                throw new IllegalStateException("보고서 정보를 저장하지 못했습니다.");
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        if (previous != null) AppFiles.file(context, "reports", previous.file()).delete();
    }

    void deleteInspection(long id) {
        SQLiteDatabase db = getWritableDatabase();
        List<Photo> photos;
        List<Report> reports;
        db.beginTransaction();
        try {
            photos = photos(id);
            reports = reports(id, false);
            db.delete("inspections", "id = ?", id(id));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        for (Photo photo : photos) AppFiles.file(context, "photos", photo.file()).delete();
        for (Report report : reports) AppFiles.file(context, "reports", report.file()).delete();
    }

    Reminder reminder() {
        try (Cursor cursor = getReadableDatabase().query("reminders", null, "id = 1",
                null, null, null, null)) {
            if (cursor.moveToFirst()) return new Reminder(number(cursor, "template_id"),
                    number(cursor, "time"), number(cursor, "enabled") == 1);
        }
        return null;
    }

    void saveReminder(Reminder reminder) {
        ContentValues row = new ContentValues();
        row.put("id", 1);
        row.put("template_id", reminder.templateId());
        row.put("time", reminder.time());
        row.put("enabled", reminder.enabled());
        if (getWritableDatabase().insertWithOnConflict("reminders", null, row, SQLiteDatabase.CONFLICT_REPLACE) < 0) {
            throw new IllegalStateException("점검 알림을 저장하지 못했습니다.");
        }
    }

    void markReminderDelivered(Reminder reminder) {
        ContentValues row = new ContentValues();
        row.put("enabled", 0);
        getWritableDatabase().update("reminders", row, "id = 1 AND template_id = ? AND time = ?",
                new String[]{Long.toString(reminder.templateId()), Long.toString(reminder.time())});
    }

    private static String[] id(long id) { return new String[]{Long.toString(id)}; }
    private static long number(Cursor cursor, String name) { return cursor.getLong(cursor.getColumnIndexOrThrow(name)); }
    private static String string(Cursor cursor, String name) { return cursor.getString(cursor.getColumnIndexOrThrow(name)); }

    private static Field field(Cursor cursor) {
        return new Field(string(cursor, "cell"), string(cursor, "name"), Kind.valueOf(string(cursor, "kind")),
                string(cursor, "unit"), number(cursor, "required") == 1, Field.readOptions(string(cursor, "options")));
    }

    private static Inspection inspection(Cursor cursor) {
        return new Inspection(number(cursor, "id"), number(cursor, "template_id"),
                string(cursor, "template_name"), string(cursor, "template_file"), string(cursor, "site"),
                string(cursor, "inspector"), string(cursor, "date"), string(cursor, "note"),
                number(cursor, "complete") == 1, (int) number(cursor, "revision"),
                (int) number(cursor, "filled"), (int) number(cursor, "needed"),
                (int) number(cursor, "repair"), (int) number(cursor, "bad"));
    }
}
