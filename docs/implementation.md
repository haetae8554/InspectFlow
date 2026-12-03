# InspectFlow 시설점검 앱 기능별 구현 설명

한태윤 · Java 기반 Android 앱 1.5.1

InspectFlow는 현장에서 적은 점검값을 사무실에서 다시 입력하는 일을 줄이기 위해 만든 앱이다. 관리자는 기존 점검표를 등록하면서 사용할 칸과 입력 순서를 지정한다. 점검자는 휴대전화에서 항목별로 값을 입력한다. 앱은 각 값을 원본 표의 칸 주소에 대응시켜 결과 파일을 만든다.

## 목차

1. [양식 가져오기와 문서 읽기](#forms)
2. [문서 칸 연결과 입력 순서 설정](#mapping)
3. [현장 점검과 임시저장](#entry)
4. [결과 확인과 문서 내보내기](#output)
5. [관리구역·이력·알림·삭제](#manage)
6. [SQLite 구조와 Android 화면 구성](#structure)
7. [OO관 양식으로 따라가는 코드와 테스트](#tests)

아래 코드 블록은 최종 제출본의 Java 소스에서 발췌했다. 각 기능 설명에는 함수명과 발췌 위치를 함께 적었다. 앱은 Java 17을 사용하며 Android 8.0(API 26)부터 실행할 수 있다. [앱 모듈 설정](../app/build.gradle)

**한 칸의 데이터가 이동하는 경로**　원본 문서의 셀 → 양식에 저장된 입력 항목(`template_fields`) → 이번 점검의 값(`inspection_values`) → 결과 파일의 원래 셀. 같은 양식을 여러 날 사용해도 각 점검은 별도의 ID를 가진다.

<a id="forms"></a>

## 1. 양식 가져오기와 문서 읽기

### 1-1. 휴대전화의 파일과 기본 양식 등록

`MainActivity.importTemplate()`은 파일 선택기에서 받은 URI를 `ContentResolver`로 열고, 기본 양식을 선택하면 앱의 `assets`에서 연다. 두 경로 모두 앱 저장소에 사본을 만든 뒤 같은 문서 판독기를 호출한다. 기본 양식은 공공청사 소방기구, 전기시설물 안전, 관리건물 순회, 전기설비 주간, OO관 변전실의 다섯 종류다. 이미 등록한 기본 양식은 현재 구역에 배정한다.

```java
try (InputStream input = builtIn ? getAssets().open(asset)
            : getContentResolver().openInputStream(source);
     FileOutputStream output = new FileOutputStream(file)) {
    AppFiles.copy(input, output, AppFiles.MAX_DOCX);
}
TemplateFormat format = TemplateFormat.detect(file);
DocxTemplate.Preview preview = format.read(file);
```

[MainActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/MainActivity.java) · 217–223행

### 1-2. 파일의 실제 형식 판별

`TemplateFormat.detect()`는 처음 8바이트로 HWP의 복합 바이너리 파일 후보를 식별한다. ZIP 구조라면 한글 문서의 `Contents/content.hpf` 또는 Word 문서의 `word/document.xml`이 있는지 검사한다. 이후 각 형식의 판독기가 본문을 해석하므로 확장자만 바꾼 파일도 내부 구조에 맞게 처리된다.

```java
try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
    if (file.length() >= 8 && in.readLong() == 0xd0cf11e0a1b11ae1L) return HWP;
}
try (ZipFile zip = new ZipFile(file)) {
    if (zip.getEntry("Contents/content.hpf") != null) return HWPX;
    if (zip.getEntry("word/document.xml") != null) return DOCX;
```

[TemplateFormat.java](../app/src/main/java/kr/ac/kw/inspectflow/TemplateFormat.java) · 19–24행

### 1-3. DOCX 표에서 작성할 칸 찾기

`DocxTemplate.inspect()`는 Word XML의 표·행·셀을 순회한다. 빈칸, 이름이 붙은 자리표시자, 측정값을 입력할 수 있는 위치 등을 후보로 삼고 세로 병합의 이어지는 칸과 복잡한 내용이 든 칸을 제외한다. 아래 `physicalCell`은 행 안의 실제 셀 순번이다. 화면상의 열 위치와 병합 너비는 별도로 관리하므로 앞 칸이 합쳐진 행도 같은 원본 셀을 다시 찾을 수 있다.

```java
boolean placeholder = raw.isEmpty() || raw.matches("[_＿.·…\\s]+") || named || contactPlaceholder(raw, row);
SheetColumns.Column context = SheetColumns.find(rows,row,column);
String meta=metadata(row,raw);
boolean editable = (placeholder || context.accepts(raw) || !meta.isEmpty()) && !continuation && plainCell(cellNode);
String key = tables.size() + ":" + rows.size() + ":" + physicalCell;
String suggestion = named ? marker.group(1).trim() : label(rows, row, column, tables.size());
```

[DocxTemplate.java](../app/src/main/java/kr/ac/kw/inspectflow/DocxTemplate.java) · 314–319행

### 1-4. HWP와 HWPX의 표 읽기

바이너리 HWP 5.x는 `HwpTemplate.inspect()`가 `hwplib`의 표 객체를 읽는다. 셀 헤더에서 행 번호와 보호 여부를 확인하고 문단 목록에서 값을 꺼낸다. HWPX는 `HwpxTemplate`가 `content.hpf`의 본문 순서대로 섹션 XML을 연 다음 `inspectTable()`로 표를 읽는다. 두 형식 모두 `HancomTables.add()`에서 병합 시작 열을 기준으로 주소를 만들고, 쓸 수 있는 셀에 원본 문단을 연결한다. [HwpxTemplate.java](../app/src/main/java/kr/ac/kw/inspectflow/HwpxTemplate.java) · [HancomTables.java](../app/src/main/java/kr/ac/kw/inspectflow/HancomTables.java)

```java
for (Cell cell : source.getCellList()) {
    var info = cell.getListHeader();
    if (info.getRowIndex() != rows.size()) throw HancomTables.invalidGrid();
    ParagraphList list = cell.getParagraphList();
    boolean plain = list.getParagraphCount() == 1 && !info.getProperty().isProtectCell();
```

[HwpTemplate.java](../app/src/main/java/kr/ac/kw/inspectflow/HwpTemplate.java) · 91–95행

HWPX에서 실제 섹션을 넘기는 세 줄이다. `section`은 방금 읽은 XML이고, `path`를 보관해 출력할 때 같은 본문 조각을 찾는다.

```java
Document section = DocxTemplate.readXml(zip, path);
sections.put(path, section);
inspect(section, page);
```

[HwpxTemplate.java](../app/src/main/java/kr/ac/kw/inspectflow/HwpxTemplate.java) · 94–96행

### 1-5. 원본 표 모양으로 미리보기

`HangulPage.read()`는 용지 폭·문단·표 구조를 HTML로 구성한다. DOCX는 `WordPage`가 Word의 표와 서식을 읽는다. `PaperView`는 Android `WebView`의 전체 폭 보기와 확대 기능을 켜므로 좁은 화면에서도 페이지 전체를 먼저 본 뒤 원하는 부분을 확대할 수 있다. `TemplatePreviewActivity`에서 ‘새 점검 시작’을 누르면 점검 기록이 생성된다. [HangulPage.java](../app/src/main/java/kr/ac/kw/inspectflow/HangulPage.java) · [WordPage.java](../app/src/main/java/kr/ac/kw/inspectflow/WordPage.java) · [TemplatePreviewActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/TemplatePreviewActivity.java)

```java
var s=getSettings();
s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setBlockNetworkLoads(true);
s.setUseWideViewPort(true);s.setLoadWithOverviewMode(true);s.setBuiltInZoomControls(true);
s.setDisplayZoomControls(false);s.setTextZoom(100);
s.setJavaScriptEnabled(edit!=null);
```

[PaperView.java](../app/src/main/java/kr/ac/kw/inspectflow/PaperView.java) · 17–21행

### 1-6. 외부 문서 열기와 작성된 문서의 사본으로 시작

파일 앱의 ‘연결 프로그램’으로 문서를 열면 `HangulPreviewActivity`가 URI를 받는다. ‘사본으로 작성’ 또는 입력 가능한 칸을 누르면 `editCopy()`가 URI와 선택한 칸 주소를 홈 화면으로 넘긴다. 이 경로에서는 `DocxTemplate.sourceReadings()`가 기존 숫자와 판정 표시 등을 읽어 새 점검의 초기값으로 사용한다. 뷰어 메뉴에서는 읽기 권한을 부여해 외부 문서 앱으로도 열 수 있다. [DocxTemplate.java](../app/src/main/java/kr/ac/kw/inspectflow/DocxTemplate.java) · [AndroidManifest.xml](../app/src/main/AndroidManifest.xml)

```java
private void editCopy(String cell){
    Intent edit=new Intent(this,MainActivity.class).setAction(MainActivity.EDIT_FORM).setData(source)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    if(cell!=null)edit.putExtra("paper_cell",cell);
    startActivity(edit);
```

[HangulPreviewActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/HangulPreviewActivity.java) · 22–26행

<a id="mapping"></a>

## 2. 문서 칸 연결과 입력 순서 설정

### 2-1. 칸 이름·단위·입력 유형과 점검 기준 추천

`SheetColumns.find()`는 현재 칸 위쪽에 있는 표 머리글을 따라간다. 예를 들어 ‘A-B’와 그 위의 ‘전압 [kV]’를 만나면 설비명에 ‘전압 A-B’를 붙이고 단위를 `kV`로 반환한다. `DocxTemplate.suggest()`가 이를 숫자 입력 항목으로 분류한다. 시설명·점검일·판정처럼 용도가 드러나는 칸은 해당 입력 방식에 연결한다. 양식에 확인 내용이나 점검 기준이 있으면 `Preview.instructions()`가 판정할 때 볼 설명을 추출한다. [DocxTemplate.java](../app/src/main/java/kr/ac/kw/inspectflow/DocxTemplate.java)

```java
Matcher m=UNIT.matcher(text);
if(m.find() && compact.matches(".*(전압|전류|역률|전력|온도|압\\[|압\\().*")){
    String group=text.substring(0,m.start()).trim();
    if(group.equals("압"))group="전압";
    return new Column(equipment+" / "+group+(sub.isEmpty()?"":" "+sub),m.group(1),false);
}
```

[SheetColumns.java](../app/src/main/java/kr/ac/kw/inspectflow/SheetColumns.java) · 39–44행

### 2-2. 나란한 등급 열을 한 번에 선택

소방 점검표처럼 한 문항에 ‘양호·주의·불량’ 셀이 나란히 있으면 `DocxTemplate.defaultFields()`는 각 등급의 이름과 실제 주소를 `Option`으로 보관한다. 같은 행에 문항명과 등급별 빈칸이 갖춰지면 이를 하나의 `CHOICE` 항목으로 묶는다. 점검자는 등급을 한 번 선택하고, 내보낼 때 앱이 해당 열에만 ○를 표시한다.

```java
for (Cell cell : row) {
    if (headers.containsKey(cell.column()) && cell.editable() && cell.span() == 1)
        options.add(new InspectionStore.Option(cell.key(), headers.get(cell.column())));
    else if (options.isEmpty() && !cell.continued() && isLabel(cell)) question = cell.text();
}
// 같은 문항의 판정 열은 선택 항목 하나로 묶는다.
boolean grouped = !question.isEmpty() && options.size() >= 2 && options.size() == headers.size();
```

[DocxTemplate.java](../app/src/main/java/kr/ac/kw/inspectflow/DocxTemplate.java) · 200–206행

### 2-3. 한 번 눌러 연결·해제하고 길게 눌러 설정

`MappingActivity`는 작성 가능한 셀마다 두 종류의 터치 리스너를 등록한다. `unlinked()`가 현재 상태를 판별하고 `saveField()`가 반대 상태로 저장한다. 길게 누르면 `editCell()`에서 항목명·입력 유형·단위·필수 여부를 설정한다. 연결을 해제한 칸의 설정도 DB에 보관해 다시 연결할 수 있다. [InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java)

```java
if (cell.editable()) {
    cellViews.put(cell.key(), view);
    // 짧게 누르면 연결·해제하고, 길게 누르면 칸 설정을 연다.
    view.setOnClickListener(clicked -> saveField(setting(cell), unlinked(cell.key())));
    view.setOnLongClickListener(held -> { editCell(cell); return true; });
}
```

[MappingActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/MappingActivity.java) · 157–162행

### 2-4. 추천 항목 일괄 연결과 큰 문서의 표 선택

`MappingActivity.reviewSuggestions()`에서 현재 표시된 미연결 후보를 골라 한꺼번에 연결할 수 있다. `MainActivity.selectWorkbookTables()`는 여러 표가 있는 큰 문서에서 선택한 표 번호와 셀 주소 맨 앞 번호가 일치하는 필드만 입력 목록에 넣는다. 일반 판별 기준은 표 16개 초과 또는 후보 300개 초과다. 반복 측정표는 한 점검으로 열 수 있고, 후보가 900개를 넘으면 표 선택을 거친다. 원본의 다른 표도 결과 문서에 남는다. [MappingActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/MappingActivity.java) · [DocxTemplate.java](../app/src/main/java/kr/ac/kw/inspectflow/DocxTemplate.java)

```java
for(int i=0;i<keys.length;i++)if(selected[i])picked.add(keys[i]);
if(picked.isEmpty()){message("작성할 표를 선택하세요.");return;}
List<InspectionStore.Field> inputs=new java.util.ArrayList<>();
for(var field:fields)if(picked.contains(field.cell().split(":")[0]))inputs.add(field);
```

[MainActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/MainActivity.java) · 171–174행

### 2-5. 현장 동선에 맞춘 입력 순서

`MappingActivity.editOrder()`에서 항목과 이동할 위치를 고르거나 원본 표 순서를 복원한다. `InspectionStore.orderFields()`는 연결된 항목이 사용하던 순번에 새 순서대로 항목을 배정한다. 바뀌는 값은 `ordering`이고 셀 주소는 그대로이므로 먼저 입력한 값도 제자리에 출력된다. [MappingActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/MappingActivity.java)

```java
int index = 0;
for (Field field : fields) db.execSQL("UPDATE template_fields SET ordering=? WHERE template_id=? AND cell=?",
        new Object[]{positions.get(index++), templateId, field.cell()});
db.setTransactionSuccessful();
```

[InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java) · 336–339행

### 2-6. 작은 화면에서 연결한 칸 구별하기

`MappingActivity.columnEdges()`는 12sp 글자의 실제 폭을 재고 병합한 열 수로 나눠 각 열의 적정 폭을 계산한다. 같은 열의 모든 행에 공통 경계를 적용한다. `updateCell()`은 연결한 셀에 체크와 배경색을 표시하고, `updateStatus()`는 전체 후보 중 몇 칸이 연결됐는지 갱신한다. 광운대 색상에 맞춘 앱 강조색은 `colors.xml`의 `kw_brown`(`#78222D`)으로 관리한다. [colors.xml](../app/src/main/res/values/colors.xml)

```java
for (List<DocxTemplate.Cell> row : table.rows()) for (DocxTemplate.Cell cell : row) {
    int desired = Math.min(dp(180), (int) Math.ceil(paint.measureText(cellLabel(cell))) + dp(cell.editable() ? 26 : 12));
    int perColumn = desired / cell.span();
    for (int c = cell.column(); c < cell.column() + cell.span(); c++)
        preferred[c] = Math.max(preferred[c], perColumn);
```

[MappingActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/MappingActivity.java) · 189–193행

<a id="entry"></a>

## 3. 현장 점검과 임시저장

### 3-1. 새 점검 만들기

`InspectionStore.startInspection()`는 구역·양식·날짜로 점검 한 건을 만든 뒤, 연결된 항목만 `INSERT … SELECT`로 복사한다. 새 점검은 시작 시점의 항목명·주소·순서·필수 여부를 갖기 때문에 나중에 양식 설정을 바꿔도 작성 중인 점검의 입력 순서가 유지된다.

```java
long inspectionId = db.insertOrThrow("inspections", null, row);
// 점검을 시작할 때 연결된 셀 주소와 입력 순서를 복사한다.
db.execSQL("""
        INSERT INTO inspection_values (inspection_id, cell, name, kind, unit, required, ordering, options)
        SELECT ?, cell, name, kind, unit, required, ordering, options FROM template_fields WHERE template_id = ? AND linked = 1
        """, new Object[]{inspectionId, templateId});
```

[InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java) · 355–360행

### 3-2. 원본 보기와 현장용 항목별 입력

`InspectionActivity`는 점검을 항목별 입력 화면으로 시작한다. `initialFilter()`는 아직 판정해야 할 항목이 있으면 전체를, 판정이 채워져 있고 측정값이 남으면 측정값부터 보여 준다. ‘전체 항목·측정값·판정·기타 입력·점검 정보·사진’으로 범위를 바꿀 수 있다. 원본 보기에서 연결된 칸을 누르면 `focusCell()`이 대응하는 입력란으로 이동하고, `sheetValues()`는 입력값을 원본 미리보기에 반영한다.

```java
boolean missingReading = false;
for (var entry : fields) {
    var field = entry.field();
    if (Group.of(field.kind()) == Group.VERDICT && !field.valid(entry.value())) return Group.ALL;
    if (field.kind() == InspectionStore.Kind.NUMBER && !field.valid(entry.value())) missingReading = true;
}
return missingReading ? Group.NUMBER : Group.ALL;
```

[InspectionActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionActivity.java) · 219–225행

### 3-3. 시설명·점검자·점검일·특이사항 입력

`InspectionActivity.buildForm()`은 문서의 시설명·점검자 칸을 점검 기본 정보에 연결하고, 문서에 연결된 칸이 없어도 기본 정보를 입력할 수 있게 한다. 점검일 자동 입력을 켜면 새 점검 생성 시 오늘 날짜를 넣고, 끄면 사용자가 선택할 때까지 비워 둔다. `addInspectionDate()`는 달력에서 고른 날짜를 화면에 표시한 뒤 저장 대상으로 표시한다. [InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java) · [SettingsActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/SettingsActivity.java)

```java
button.setText(inspectionDate == null ? "점검일 선택 *" : "점검일 " + inspectionDate);
button.setOnClickListener(view -> date(inspectionDate == null ? LocalDate.now() : inspectionDate, selected -> {
    inspectionDate = selected;
    button.setText("점검일 " + selected);
    inputChanged();
}));
```

[InspectionActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionActivity.java) · 428–433행

### 3-4. 판정 기본값과 예외 항목 변경

`InspectionStore.startInspection()`은 ‘새 점검의 판정을 ○ 양호로 시작’ 설정이 켜져 있을 때 단일 판정 칸을 ○로 초기화한다. 등급형 문항은 실제 선택지에 ‘양호’가 있을 때만 그 값을 넣는다. 현장에서는 `InspectionActivity.verdict()`가 만든 라디오 버튼으로 △·X 또는 양식의 다른 등급을 선택하거나 선택을 해제한다. 측정값은 이 기본 판정 처리의 대상에 포함되지 않는다. [InspectionActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionActivity.java)

```java
if (zones.normalVerdict()) {
    db.execSQL("UPDATE inspection_values SET value='○',valid=1 WHERE inspection_id=? AND kind='VERDICT'",new Object[]{inspectionId});
    for (Entry e : entries(inspectionId)) {
        if(e.field().kind()==Kind.CHOICE && e.field().valid("양호"))
            db.execSQL("UPDATE inspection_values SET value='양호',valid=1 WHERE inspection_id=? AND cell=?",new Object[]{inspectionId,e.field().cell()});
    }
```

[InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java) · 361–366행

### 3-5. 음수·소수 입력과 다음 측정칸 이동

`InspectionActivity.buildForm()`은 숫자 칸에 소수점과 부호를 허용하는 키보드를 지정한다. 따라서 특고압 전압 `22.9`와 역률 `-98`을 입력할 수 있다. 기존 값은 칸에 포커스가 오면 전체 선택된다. `bindReadingKeyboard()`는 실제 측정란 순서에 맞춰 키보드 ‘다음’과 기기 Enter 키의 이동 대상을 정한다. `InspectionStore.Kind.valid()`는 저장값을 십진수로 해석하고 숫자 형식을 검사한다. [InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java)

```java
boolean numeric = field.kind() == InspectionStore.Kind.NUMBER;
int type = numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
        | InputType.TYPE_NUMBER_FLAG_SIGNED : InputType.TYPE_CLASS_TEXT;
EditText input = edit(fieldRow(Group.of(field.kind()), field.cell()), label(field), entry.value(), type, numeric ? 20 : 250, false);
if (numeric) {
    input.setSelectAllOnFocus(true);
    readings.add(input);
```

[InspectionActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionActivity.java) · 333–339행

### 3-6. 필수 입력 진행률과 측정 개수

`InspectionActivity.progress()`는 시설명·점검자·점검일 세 항목부터 세고, 필수로 지정한 입력란을 분모에 더한다. 분자에는 값 검사를 통과한 항목만 더한다. 숫자 칸은 별도 집계하므로 ‘필수 입력 100%’여도 선택 사항인 측정값이 몇 개 남았는지 볼 수 있다. `△`와 `X`도 입력이 끝난 판정이므로 진행률에 들어간다.

```java
if(field.kind()==InspectionStore.Kind.NUMBER){
    readings++;
    if(field.valid(values.get(field.cell())))entered++;
}
if (field.required()) {
    required++;
    if (field.valid(values.get(field.cell()))) complete++;
}
```

[InspectionActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionActivity.java) · 544–551행

### 3-7. 임시저장·이어서 작성·화면 복원

`inputChanged()`는 입력이 바뀔 때마다 이전 저장 예약을 취소하고 700ms 뒤에 다시 예약한다. `saveInBackground()`는 당시의 값과 수정 번호를 잡아 두고, 아래처럼 더 최근 편집이 발생했으면 오래된 저장을 건너뛴다. ‘임시저장’ 버튼과 `onStop()`에서도 저장한다. 화면을 회전하면 목록 모드·필터·스크롤 위치를 복원하고, 나중에는 홈의 ‘이어서 작성’이나 이력에서 같은 점검 ID를 연다. [MainActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/MainActivity.java)

```java
Map<String, String> snapshot = new LinkedHashMap<>(values);
FILE_IO.execute(() -> {
    try {
        synchronized (draftLock) {
            if (version != editVersion) return;
            store.saveInspection(inspectionId, siteName, inspectorName, date, notes, snapshot);
        }
```

[InspectionActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionActivity.java) · 567–573행

### 3-8. 갤러리·카메라 사진 첨부 및 삭제

`InspectionActivity.pickPhoto()`는 Android 13 이상에서 시스템 사진 선택기를 사용하고 이전 버전에서는 문서 선택기를 연다. `camera()`는 카메라 앱에 `FileProvider` URI를 넘겨 촬영 결과를 받는다. 두 경로는 `attach()`에 모인다. 아래 두 줄이 이미지 파일 저장과 점검 ID 연결을 담당한다. `AppFiles.savePhoto()`는 큰 이미지를 축소해 JPEG로 저장하고, 점검 한 건당 최대 세 장을 관리한다. 썸네일에서 삭제를 확인하면 점검과의 연결 및 내부 사진 파일을 정리한다. [AppFiles.java](../app/src/main/java/kr/ac/kw/inspectflow/AppFiles.java) · [InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java)

```java
try {
    AppFiles.savePhoto(this, uri, output);
    store.addPhoto(inspectionId, output.getName());
    saved = true;
    return output;
} finally {
    if (!saved) output.delete();
    if (temporary != null) temporary.delete();
```

[InspectionActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionActivity.java) · 707–714행

### 3-9. 배터리 잔량과 저전력 경고

`InspectionActivity.onStart()`는 `ACTION_BATTERY_CHANGED` 수신기를 등록해 현재 상태와 이후 변화를 받는다. `updateBattery()`는 기기가 보낸 충전량과 최댓값으로 백분율을 계산한다. 전원이 연결되지 않은 상태에서 잔량이 15% 이하이면 경고를 표시한다. `onStop()`에서 수신기를 해제한다.

```java
int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
boolean charging = plugged != 0;
int percent = level >= 0 && scale > 0 ? Math.min(100, 100 * level / scale) : -1;
String status = percent < 0 ? "배터리 상태 확인 불가" : "배터리 " + percent + "%" + (charging ? " · 전원 연결" : "");
((TextView) findViewById(R.id.battery_status)).setText(status);
findViewById(R.id.battery_warning).setVisibility(percent >= 0 && percent <= 15 && !charging ? View.VISIBLE : View.GONE);
```

[InspectionActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionActivity.java) · 614–619행

<a id="output"></a>

## 4. 결과 확인과 문서 내보내기

### 4-1. 미입력 항목 찾기와 완료 처리

`ResultActivity.refresh()`는 먼저 시설명·점검일·점검자를 검사한다. 다음으로 아래 조건을 적용해 필수 입력란과 사용자가 값을 적은 선택 입력란의 형식을 확인한다. 문제 목록에 셀 주소를 함께 저장하므로 항목을 선택하면 `edit()`가 해당 입력란으로 돌아간다. 문제가 모두 해소되면 파일 저장과 ‘완료’가 가능해진다. 완료 기록을 수정하면 `InspectionStore.saveInspection()`이 상태를 ‘작성 중’으로 돌린다. [InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java)

```java
for (InspectionStore.Entry entry : entries) {
    InspectionStore.Field field = entry.field();
    if (field.kind().manual() && (field.required() || !entry.value().isEmpty()) && !field.valid(entry.value())) {
        issues.add(new Issue(field.cell(), field.name() + (entry.value().isEmpty() ? "" : " · 형식 확인")));
    }
```

[ResultActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/ResultActivity.java) · 64–68행

### 4-2. 원본 파일의 정확한 칸에 값 쓰기

`InspectionReport.filledTemplate()`는 각 항목에서 실제 출력할 값과 셀 주소를 짝짓는다. 등급형 문항이면 선택지 주소들을 순회해 선택한 셀에만 ○를 넣는다. 시설명·점검일 등은 점검 기본 정보에서 가져온다. DOCX·HWP·HWPX 각각의 `write()` 함수가 이 주소표를 받아 원본과 같은 형식의 새 파일을 만든다. DOCX의 `DocxTemplate.write()`는 주소에 해당하는 XML 셀을 다시 찾아 텍스트를 갱신한다. [DocxTemplate.java](../app/src/main/java/kr/ac/kw/inspectflow/DocxTemplate.java) · [HwpTemplate.java](../app/src/main/java/kr/ac/kw/inspectflow/HwpTemplate.java) · [HwpxTemplate.java](../app/src/main/java/kr/ac/kw/inspectflow/HwpxTemplate.java)

```java
if (field.kind() == InspectionStore.Kind.CHOICE) {
    for (InspectionStore.Option option : field.options())
        values.put(option.cell(), option.label().equals(value) ? "○" : "");
} else values.put(field.cell(), value);
noteMapped |= field.kind() == InspectionStore.Kind.NOTE;
```

[InspectionReport.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionReport.java) · 39–43행

### 4-3. HWP·DOCX·원본 표 PDF로 변환

`InspectionReport.exportForm()`는 출력 형식이 원본과 같으면 위의 원본 쓰기 경로를 사용한다. 형식이 달라지면 값을 채운 임시 사본에서 `FormDocument`의 문단·표·그림을 구성한 뒤 사진을 추가한다. `HwpFormWriter.write()`는 한글 표 객체를 만들고, `WordFormWriter.write()`는 Word XML에 가로·세로 병합 정보를 쓴다. `FormPdfWriter.write()`는 열 너비와 줄 높이를 계산해 Android `PdfDocument`의 페이지에 그린다. 형식 간 변환 시 줄바꿈과 페이지 경계는 달라질 수 있다. HWPX 출력은 원본이 HWPX일 때 제공되며, 이 원본 형식 저장 경로에는 새 첨부 사진이 들어가지 않는다. [HwpFormWriter.java](../app/src/main/java/kr/ac/kw/inspectflow/HwpFormWriter.java) · [WordFormWriter.java](../app/src/main/java/kr/ac/kw/inspectflow/WordFormWriter.java) · [FormPdfWriter.java](../app/src/main/java/kr/ac/kw/inspectflow/FormPdfWriter.java)

```java
filledTemplate(template, filled, inspection, entries, java.util.Collections.emptyList());
FormDocument document = HangulPage.forExport(filled);
document.appendPhotos(photos);
switch (target) {
    case "hwp" -> HwpFormWriter.write(document, output);
    case "docx" -> WordFormWriter.write(document, output);
    case "form_pdf" -> FormPdfWriter.write(document, output);
    default -> throw new IOException("지원하지 않는 내보내기 형식입니다.");
```

[InspectionReport.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionReport.java) · 63–70행

세 변환기에서 표를 처리하는 부분은 다음과 같다.

- **HWP**　`HwpFormWriter.table()`는 입력 표의 셀 위치·병합 범위·크기를 한글 셀 헤더에 지정한다.

```java
var cell=row.addNewCell();var head=cell.getListHeader();
int w=units(edges[c.column()+c.across()])-units(edges[c.column()]);
head.setColIndex(c.column());head.setRowIndex(r);head.setColSpan(c.across());head.setRowSpan(c.down());
head.setWidth(w);head.setHeight(offsets[r+c.down()]-offsets[r]);
```

[HwpFormWriter.java](../app/src/main/java/kr/ac/kw/inspectflow/HwpFormWriter.java) · 147–150행

- **DOCX**　`WordFormWriter.table()`는 가로 병합에 `gridSpan`, 세로 병합의 시작과 이어지는 행에 `vMerge`를 기록한다.

```java
if(span>1)xml.append("<w:gridSpan w:val=\"").append(span).append("\"/>");
if(cell!=null && cell.down()>1)xml.append(continuation?"<w:vMerge/>":"<w:vMerge w:val=\"restart\"/>");
```

[WordFormWriter.java](../app/src/main/java/kr/ac/kw/inspectflow/WordFormWriter.java) · 84–85행

- **원본 표 PDF**　`FormPdfWriter.table()`는 한 쪽에 들어가는 마지막 행 경계를 골라 다음 쪽으로 넘긴다. 여러 쪽짜리 표도 순서대로 그릴 수 있다.

```java
float end=start;
for(float edge:rowY)if(edge>start && edge<=start+available)end=edge;
if(end==start && y>0){newPage();continue;}
if(end==start)end=Math.min(total,start+available);
```

[FormPdfWriter.java](../app/src/main/java/kr/ac/kw/inspectflow/FormPdfWriter.java) · 105–108행

### 4-4. 점검 결과 요약 PDF

결과 화면의 ‘요약 PDF’는 `InspectionReport.pdf()`로 연결된다. 함수가 보고서 제목, 시설·점검자·날짜, 입력 진행도와 주의·불량 건수를 먼저 출력한다. 이어서 점검 항목, 특이사항과 첨부 사진을 배치한다. 원래 양식의 표 배치가 필요한 경우에는 ‘PDF · 원본 표’를 선택한다.

```java
pages.text("점검 결과 보고서", 24, true);
pages.text(inspection.templateName(), 12, false);
pages.text("시설명  " + inspection.site() + "\n점검자  " + inspection.inspector()
        + "\n점검일  " + inspection.date(), 12, false);
pages.text(inspection.progress() + "    주의·수리요 " + inspection.repair() + "    불량·부적합 " + inspection.bad(),
        12, true);
```

[InspectionReport.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionReport.java) · 81–86행

### 4-5. 사용자가 고른 위치에 저장하고 최신본 구분

`ResultActivity.pickSave()`는 `ACTION_CREATE_DOCUMENT`로 파일명과 저장 위치를 받는다. `export()`는 앱 내부에서 문서를 완성한 뒤 아래처럼 사용자가 고른 URI에 복사하고, 점검 수정 번호(`revision`)와 파일 정보를 DB에 기록한다. `InspectionStore.saveReport()`는 생성 도중 점검이 다시 수정됐는지 확인한다. 결과 화면은 현재 수정 번호에 대응하는 파일을 열기·공유 대상으로 삼는다. [InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java)

```java
try (FileInputStream input = new FileInputStream(output);
     OutputStream out = getContentResolver().openOutputStream(destination, "wt")) {
    AppFiles.copy(input, out, 100L * 1024 * 1024);
}
store.saveReport(snapshot, new InspectionStore.Report(extension, output.getName(), name));
```

[ResultActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/ResultActivity.java) · 203–207행

### 4-6. 저장한 문서 열기와 다른 앱으로 공유

PDF를 열면 `PdfPreviewActivity.render()`가 `PdfRenderer`로 선택한 쪽을 읽고 화면 너비에 맞춘 비트맵을 그린다. 이전·다음 쪽을 넘겨 내용을 확인할 수 있다. 한글·Word 파일은 앱의 원본 뷰어로 연다. 공유할 때 `ResultActivity.share()`는 `FileProvider`가 만든 URI와 읽기 권한을 `ACTION_SEND` 인텐트에 담아 사용자가 수신 앱을 선택하게 한다. [PdfPreviewActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/PdfPreviewActivity.java) · [ReportFileProvider.java](../app/src/main/java/kr/ac/kw/inspectflow/ReportFileProvider.java)

```java
Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", file, report.name());
Intent send = new Intent(Intent.ACTION_SEND).setType(mime(report.format()))
        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
send.setClipData(ClipData.newRawUri(report.name(), uri));
startActivity(Intent.createChooser(send, "점검 문서 공유"));
```

[ResultActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/ResultActivity.java) · 245–249행

<a id="manage"></a>

## 5. 관리구역·이력·알림·삭제

### 5-1. 구역 만들기와 점검표 배정

`SettingsActivity.createArea()`에서 구역명을 입력하면 `AreaBook.add()`가 DB에 새 구역을 만들고 선택한다. `assignments()`는 현재 배정 상태를 체크 목록에 표시하고, ‘저장’을 누르면 `replaceAssignments()`에 선택된 양식 ID를 넘긴다. 하나의 양식을 여러 구역에 배정할 수 있다. 홈의 `MainActivity.refresh()`는 현재 구역에 속한 양식만 표시한다. [AreaBook.java](../app/src/main/java/kr/ac/kw/inspectflow/AreaBook.java) · [MainActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/MainActivity.java)

```java
new AlertDialog.Builder(this).setTitle(area.name() + " · 사용할 점검표")
        .setMultiChoiceItems(names, checks, (d, i, on) -> {
            if (on) chosen.add(templates.get(i).id());
            else chosen.remove(templates.get(i).id());
        }).setNegativeButton("취소", null).setPositiveButton("저장", (d,w) -> {
            store.zones.replaceAssignments(area.id(), chosen);
            render();
```

[SettingsActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/SettingsActivity.java) · 111–117행

### 5-2. 일·주·월 단위 구역 완료율

`AreaBook.Cycle.start()`는 구역 설정에 따라 오늘, 이번 주 월요일, 이번 달 1일 중 하나를 시작일로 정한다. `completed()`는 그날부터 오늘까지 완료한 점검의 **서로 다른 양식 ID**를 조회한다. 한 구역에 양식 4개를 배정하고 같은 양식으로 두 번 완료했으면 완료율은 1/4인 25%다. 기간이 바뀌면 조회 범위가 이동해 진행률이 갱신되고 이전 점검은 이력에 남는다. 설정에서는 구역별·전체 완료율을 함께 볼 수 있다.

```java
try (Cursor c = store.getReadableDatabase().rawQuery("""
        SELECT DISTINCT t.template_id FROM area_templates t JOIN inspections i
          ON i.area_id=t.area_id AND i.template_id=t.template_id
        WHERE t.area_id=? AND i.complete=1 AND i.date BETWEEN ? AND ?
        """, new String[]{Long.toString(area.id()), area.cycle().start(today).toString(), today.toString()})) {
    while (c.moveToNext()) ids.add(c.getLong(0));
```

[AreaBook.java](../app/src/main/java/kr/ac/kw/inspectflow/AreaBook.java) · 125–130행

### 5-3. 점검 이력 필터와 이어서 작성

`HistoryActivity.refreshRows()`는 선택한 기간을 시작 날짜로 바꾸고, 시설명·상태·관리구역 조건과 함께 `InspectionStore.history()`에 전달한다. ‘이번 주’는 월요일부터, ‘최근 30일’은 오늘을 포함해 계산한다. 이력 행의 ‘이어서 작성’·‘입력 수정’·‘결과 확인’은 같은 점검 ID를 해당 화면에 넘긴다. [InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java)

```java
String since = switch (periods.getSelectedItemPosition()) {
    case 1 -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString();
    case 2 -> today.minusDays(29).toString();
    default -> null;
};
List<ItemList.Row> rows = new ArrayList<>();
for (InspectionStore.Inspection inspection : store.history(selectedSite, since, statuses.getSelectedItemPosition(), areaFilter)) {
```

[HistoryActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/HistoryActivity.java) · 115–121행

### 5-4. 다음 점검 알림 예약·해제·재부팅 복구

`HistoryActivity.editReminder()`는 선택한 양식과 앞으로의 날짜·시간을 SQLite에 저장한다. 앱은 다음 알림 한 건을 관리하며, 변경하면 예약을 갱신하고 해제하면 `ReminderReceiver.cancel()`을 호출한다. `schedule()`은 시스템 알람을 예약한다. `onReceive()`는 재부팅 시 미래 예약을 복원하고, 알림 시각에는 알림 채널에 메시지를 게시한다. Android 13 이상에서는 알림 권한을 요청한다. 알림을 누르면 해당 양식으로 새 점검을 시작할 수 있다. [HistoryActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/HistoryActivity.java)

```java
static void schedule(Context context, InspectionStore.Reminder reminder) {
    context.getSystemService(AlarmManager.class).setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP, reminder.time(), alarm(context, reminder.time()));
}
```

[ReminderReceiver.java](../app/src/main/java/kr/ac/kw/inspectflow/ReminderReceiver.java) · 17–20행

### 5-5. 점검 한 건 삭제와 양식 전체 삭제

이력에서 한 건을 삭제하면 `InspectionStore.deleteInspection()`가 점검 ID로 레코드와 앱 내부 사진·보고서를 정리한다. 홈에서 양식을 삭제하는 경우 `MainActivity.deleteTemplate()`가 전체 구역의 작성 중·완료 건수를 먼저 보여 준다. 사용자가 확인하면 DB에서도 건수를 재확인하고 해당 양식의 기록들을 트랜잭션으로 삭제한다. 확인 사이에 건수가 바뀌면 다시 묻는다. 파일 선택기로 사용자가 외부에 저장한 사본은 별개다. [HistoryActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/HistoryActivity.java) · [InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java)

```java
InspectionStore.TemplateUsage usage = store.templateUsage(template.id());
String prompt = "‘" + template.name() + "’ 양식을 삭제할까요?";
if (usage.hasInspections()) {
    prompt = "‘" + template.name() + "’ 양식으로 작성 중인 점검 " + usage.drafts()
            + "건, 완료된 점검 " + usage.completed() + "건이 있습니다.\n\n"
            + "삭제하면 모든 관리구역에서 이 양식과 해당 점검 기록, 앱에 보관된 사진·보고서가 함께 삭제됩니다.";
}
```

[MainActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/MainActivity.java) · 141–147행

<a id="structure"></a>

## 6. SQLite 구조와 Android 화면 구성

### 6-1. 양식·점검·파일을 나눠 저장

`InspectionStore`는 Android의 `SQLiteOpenHelper`를 상속한다. `onCreate()`에서 테이블을 만들고 `onConfigure()`에서 외래 키를 활성화한다. 아래 `inspection_values`의 기본 키는 ‘점검 ID + 셀 주소’다. 같은 칸이라도 날짜가 다른 두 점검의 값은 각각 보관된다. `ON DELETE CASCADE`는 상위 점검을 삭제하면 그 점검의 세부 값도 함께 정리한다. `onUpgrade()`는 이전 DB에 구역, 등급 선택지, 기본 판정 설정, 연결 상태 등을 버전별로 추가한다.

```sql
CREATE TABLE inspection_values (
    inspection_id INTEGER NOT NULL REFERENCES inspections(id) ON DELETE CASCADE,
    cell TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, unit TEXT NOT NULL,
    required INTEGER NOT NULL, ordering INTEGER NOT NULL, value TEXT NOT NULL DEFAULT '',
    valid INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (inspection_id, cell))
```

[InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java) · 137–141행

| 저장할 내용 | 테이블 | 사용하는 기능 |
| --- | --- | --- |
| 양식 파일과 연결 설정 | `templates`, `template_fields` | 원본 파일명, 연결 여부, 셀별 입력 유형·단위·순서 |
| 현장 점검과 개별 값 | `inspections`, `inspection_values` | 구역·날짜·점검자·완료 상태, 항목별 입력값과 유효 여부 |
| 사진과 출력물 | `photos`, `reports` | 앱에 보관한 파일명과 소속 점검, 출력 형식과 수정 번호. 실제 파일은 앱 저장소에 보관 |
| 구역과 양식 배정 | `areas`, `area_templates` | 구역의 갱신 주기, 구역과 양식의 다대다 관계 |
| 사용자 설정과 알림 | `preferences`, `reminders` | 현재 구역·자동 날짜·기본 판정, 다음 점검 양식과 예약 시각 |

### 6-2. 저장값 검증과 주의·불량 건수 집계

`InspectionStore.saveInspection()`은 변경된 셀의 값과 형식 검사 결과(`valid`)를 함께 저장한다. 조회할 때는 `SUM(CASE WHEN …)`으로 유효한 필수 입력 수와 판정별 건수를 한 번에 집계한다. 예를 들어 `△` 또는 ‘수리요’는 수리·주의 건수, `X` 또는 ‘부적합’은 불량 건수에 포함된다. 이 결과를 결과 화면과 이력이 함께 사용한다.

```sql
SUM(CASE WHEN required = 1 AND valid = 1 THEN 1 ELSE 0 END) AS filled,
SUM(required) AS required,
SUM(CASE WHEN (kind = 'VERDICT' AND value = '△') OR (kind='CHOICE' AND value IN ('주의','수리요','보완')) THEN 1 ELSE 0 END) AS repair,
SUM(CASE WHEN (kind = 'VERDICT' AND value = 'X') OR (kind='CHOICE' AND value IN ('불량','부적합','미흡')) THEN 1 ELSE 0 END) AS bad
FROM inspection_values GROUP BY inspection_id) e ON e.inspection_id = i.id
```

[InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java) · 91–95행

### 6-3. 탭 이동과 오래 걸리는 파일 작업

공통 화면 클래스 `Screen.tabs()`가 점검표·점검 이력·설정 탭에 각 Activity를 연결한다. 목록은 `ItemList`가 `RecyclerView`에 표시한다. 파일을 읽거나 출력하는 화면에서는 `Screen.work()`가 작업을 별도 실행 스레드로 보내고 끝난 뒤 `runOnUiThread()`에서 화면을 갱신한다. 양식 읽기가 끝나면 UI에서 미리보기와 다음 동작을 표시할 수 있는 이유다. [ItemList.java](../app/src/main/java/kr/ac/kw/inspectflow/ItemList.java)

```java
working = new AlertDialog.Builder(this).setMessage(label).setCancelable(false).show();
FILE_IO.execute(() -> {
    try {
        T value = task.call();
        runOnUiThread(() -> {
            finishWork();
            if (!isFinishing() && !isDestroyed()) success.accept(value);
```

[Screen.java](../app/src/main/java/kr/ac/kw/inspectflow/Screen.java) · 169–175행

<a id="tests"></a>

## 7. OO관 양식으로 따라가는 코드와 테스트

**‘HV-4의 A–B 전압에 22.9를 입력하면 어느 칸에 저장되는가?’**　기본 양식 [oo-substation.docx](../app/src/main/assets/oo-substation.docx)에서 특고압 수전반의 머리글은 ‘전압 [kV]’, 하위 열은 ‘A-B’, 데이터 행의 첫 셀은 ‘HV-4’다. `DocxTemplate.inspect()`가 이 빈칸에 `2:2:1`을 부여한다. 세 수는 0부터 센 표 번호·행 번호·그 행 안의 실제 셀 순번이다.

| 원본에서 보이는 항목 | DOCX 셀 주소 | 테스트에서 쓰는 값 |
| --- | --- | --- |
| 외관 점검 · 특고압반 LBS 판정 | `1:1:2` | △ |
| 특고압 수전반 · HV-4 A–B 전압 | `2:2:1` | 22.9 kV |
| 특고압 수전반 · HV-4 C–A 전압 | `2:2:3` | 23.0 kV |
| 저압 수전반 · LV-2 전력 | `3:3:7` | 105 kW |
| 저압 수전반 · LV-2 역률 | `3:3:8` | -98% |

휴대전화에서는 `buildForm()`이 만든 입력란에 `22.9`만 친다. `watch()`가 `put(field.cell(), value)`를 호출하고, `saveInspection()`은 이번 점검 ID와 `2:2:1`로 DB의 한 행을 갱신한다. `filledTemplate()`는 그 주소와 숫자를 파일 쓰기 함수에 넘긴다. `kV`는 양식 머리글에 남으므로 숫자 뒤에 단위를 중복해서 넣을 필요가 없다. [InspectionActivity.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionActivity.java) · [InspectionStore.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionStore.java) · [InspectionReport.java](../app/src/main/java/kr/ac/kw/inspectflow/InspectionReport.java)

**소스에 포함된 검증 예시**　`DocxTemplateTest.substationSheetPreservesSourceAddressesAndRecognizesPreviouslyFilledMeasurements()`는 위 주소와 값으로 시연 양식의 사본을 작성한다. 아래 코드는 출력한 파일을 다시 열어 주소별 값과 인식한 항목 목록이 기대한 내용과 같은지 비교하는 부분이다.

```java
File result=folder.newFile("recorded.docx");
DocxTemplate.write(template,result,sample,"",List.of());
var restored=DocxTemplate.read(result);
assertEquals(sample,DocxTemplate.sourceReadings(restored));
assertEquals(fields,DocxTemplate.defaultFields(restored));
assertEquals("kV",fields.stream().filter(f->f.cell().equals("2:2:3")).findFirst().get().unit());
```

[DocxTemplateTest.java](../app/src/test/java/kr/ac/kw/inspectflow/DocxTemplateTest.java) · 78–83행

다른 양식의 검증도 같은 프로젝트에 있다. `HancomTemplateTest`의 두 테스트는 실제 HWP·HWPX 양식의 읽기와 다시 쓰기를 다룬다. `ReportConversionTest`는 HWPX를 바탕으로 출력한 편집 가능 문서를 다시 읽어 병합 너비, 음수, 단위, 여러 줄 메모와 원본 파일 보존 여부를 검사한다. [HancomTemplateTest.java](../app/src/test/java/kr/ac/kw/inspectflow/HancomTemplateTest.java) · [ReportConversionTest.java](../app/src/test/java/kr/ac/kw/inspectflow/ReportConversionTest.java)
