package kr.ac.kw.inspectflow;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

final class DocxTemplate {
    private static final String MAIN = "word/document.xml";
    static final String RELATIONSHIPS = "word/_rels/document.xml.rels";
    static final String TYPES = "[Content_Types].xml";
    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final String REL = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final String TYPE_NS = "http://schemas.openxmlformats.org/package/2006/content-types";
    static final String WP = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing";
    private static final int XML_LIMIT = 4 * 1024 * 1024;
    private static final long PACKAGE_LIMIT = 80L * 1024 * 1024;
    private static final int MAX_CELLS = 8192;
    private static final int MAX_COLUMNS = 64;
    private static final Pattern MARKER = Pattern.compile("^\\{\\{([^{}]{1,100})\\}\\}$");
    private static final String UNITS = "kWh|Wh|MW|kW|W|kV|mV|V|kA|mA|A|%|°C|℃|°F|℉|kHz|Hz|MΩ|kΩ|Ω|MPa|kPa|Pa|bar|rpm|mm|cm|m";
    private static final Pattern UNIT = Pattern.compile("(?i)[(（\\[]\\s*(" + UNITS + ")\\s*[)）\\]]");
    private static final Pattern UNIT_CELL = Pattern.compile("(?i)" + UNITS);

    record Cell(String key, int column, int span, String text, String suggestion, String unit, boolean editable, boolean continued, boolean sheetReading) {
        Cell(String key,int column,int span,String text,String suggestion,String unit,boolean editable,boolean continued){
            this(key,column,span,text,suggestion,unit,editable,continued,false);
        }
    }
    record Table(String title, List<List<Cell>> rows) {}
    record Preview(String title, List<Table> tables) {
        Map<String, String> instructions() {
            Map<String, String> result = new LinkedHashMap<>();
            for (Table table : tables) {
                int descriptionColumn = -1;
                for (List<Cell> row : table.rows()) {
                    String description = "";
                    for (Cell cell : row) {
                        if (cell.editable()) continue;
                        String label = cell.text().replace(" ", "");
                        if (java.util.Arrays.asList("확인내용", "점검내용", "점검기준", "확인사항", "점검방법").contains(label)) {
                            descriptionColumn = cell.column();
                        } else if (cell.column() == descriptionColumn) {
                            description = cell.text();
                        }
                    }
                    if (!description.isEmpty()) for (Cell cell : row) {
                        if (cell.editable()) result.put(cell.key(), description);
                    }
                }
            }
            return result;
        }

        boolean large() { return tables.size() > 16 || available() > 300; }

        boolean chooseTables() {
            if (!large()) return false;
            // Repeated equipment sheets form one inspection. Very large workbooks still open by table.
            if (available()>900) return true;
            for (Table table:tables) for (var row:table.rows())
                for (Cell c:row) if (c.sheetReading() && c.editable()) return false;
            return true;
        }

        int available() {
            int count = 0;
            for (Table table : tables) for (List<Cell> row : table.rows()) {
                for (Cell cell : row) if (cell.editable()) count++;
            }
            return count;
        }
    }

    private record Parsed(Preview preview, Map<String, Element> targets) {}

    private DocxTemplate() {}

    static Preview read(File file) throws IOException {
        try (ZipFile zip = new ZipFile(file)) {
            checkPackage(zip);
            return inspect(readXml(zip, MAIN)).preview();
        } catch (java.util.zip.ZipException error) {
            throw new IOException("Word에서 열 수 있는 .docx 파일인지 확인하세요. 암호가 있으면 해제한 사본을 가져오세요.", error);
        } catch (IllegalArgumentException error) {
            throw new IOException("DOCX 파일을 해석할 수 없습니다.", error);
        }
    }

    static void readPage(File file, HangulPage page) throws IOException {
        try (ZipFile zip = new ZipFile(file)) {
            checkPackage(zip);
            Document document = readXml(zip, MAIN);
            Parsed parsed = inspect(document);
            WordPage.render(zip, document, parsed.preview(), page);
        }
    }

    static InspectionStore.Field suggest(Cell cell) {
        String label = cell.suggestion();
        if (label.equals("단위") || label.endsWith(" / 단위") || label.endsWith(" / 비고")) {
            return new InspectionStore.Field(cell.key(), label, InspectionStore.Kind.TEXT, "", false);
        }
        InspectionStore.Kind kind = switch (label.replace(" ", "")) {
            case "시설명", "시설명(주소)", "건물명", "청사명", "점검장소", "대상시설", "시설물명" -> InspectionStore.Kind.SITE;
            case "점검자", "점검자명", "작성자", "점검자성명" -> InspectionStore.Kind.INSPECTOR;
            case "점검일", "점검일자", "작성일", "작성일자" -> InspectionStore.Kind.INSPECTION_DATE;
            case "특이사항", "비고" -> InspectionStore.Kind.NOTE;
            default -> InspectionStore.Kind.TEXT;
        };
        String unit = "";
        Matcher matcher = UNIT.matcher(label);
        if (matcher.find()) {
            unit = matcher.group(1);
            String name = matcher.replaceFirst("").trim().replaceAll(" {2,}", " ");
            if (!name.isEmpty()) label = name;
            if (kind.manual()) kind = InspectionStore.Kind.NUMBER;
        }
        if (!cell.unit().isEmpty() && (kind == InspectionStore.Kind.TEXT || kind == InspectionStore.Kind.NUMBER)) {
            kind = InspectionStore.Kind.NUMBER;
            unit = cell.unit();
        } else if (kind == InspectionStore.Kind.TEXT) {
            if (label.endsWith("조치 내용") || label.endsWith("조치사항")) kind = InspectionStore.Kind.TEXT;
            else if (has(label, "판정", "점검결과", "점검 결과", "양호", "불량")) kind = InspectionStore.Kind.VERDICT;
            else if (has(label, "전압")) { kind = InspectionStore.Kind.NUMBER; unit = "V"; }
            else if (has(label, "전류")) { kind = InspectionStore.Kind.NUMBER; unit = "A"; }
            else if (has(label, "전력")) { kind = InspectionStore.Kind.NUMBER; unit = "kW"; }
            else if (has(label, "역률")) { kind = InspectionStore.Kind.NUMBER; unit = "%"; }
            else if (has(label, "온도")) { kind = InspectionStore.Kind.NUMBER; unit = "℃"; }
            else if (has(label, "날짜", "일자")) kind = InspectionStore.Kind.DATE;
        }
        boolean required = kind == InspectionStore.Kind.VERDICT || (kind == InspectionStore.Kind.NUMBER && !cell.sheetReading());
        return new InspectionStore.Field(cell.key(), shorten(label, 100), kind, unit, required);
    }

    private static final java.util.Set<String> GRADE_LABELS = new java.util.HashSet<>(java.util.Arrays.asList(
            "양호", "주의", "불량", "수리요", "적합", "부적합", "미흡", "보완", "해당없음", "해당무", "네", "아니요", "예", "아니오"));

    static Map<String,String> sourceReadings(Preview preview) {
        Map<String,String> values=new LinkedHashMap<>();
        for(Table table:preview.tables()) for(List<Cell> row:table.rows()) for(Cell c:row){
            if(!c.editable() || c.text().trim().isEmpty())continue;
            String raw=c.text().trim().replace('−','-');
            if(raw.matches("[Oo◯〇]"))raw="○";
            if(raw.matches("[x×]"))raw="X";
            if(InspectionStore.Kind.NUMBER.valid(raw) || InspectionStore.Kind.VERDICT.valid(raw))values.put(c.key(),raw);
            else if(!suggest(c).kind().manual() && !raw.startsWith("{{") && !raw.matches("[_＿.·…\\s-]+"))values.put(c.key(),raw);
        }
        for(var f:defaultFields(preview))for(var option:f.options()){
            if("○".equals(values.get(option.cell()))){values.put(f.cell(),option.label());break;}
        }
        return values;
    }

    static boolean gradeHeader(String value){return GRADE_LABELS.contains(value);}

    static List<InspectionStore.Field> defaultFields(Preview preview) {
        List<InspectionStore.Field> fields = new ArrayList<>();
        for (Table table : preview.tables()) {
            Map<Integer,String> headers = new LinkedHashMap<>();
            for (int index = 0; index < table.rows().size(); index++) {
                List<Cell> row = table.rows().get(index);
                if (index + 1 < table.rows().size() && row.size() == 1 && row.get(0).span() > 1
                        && row.get(0).text().isEmpty() && table.rows().get(index + 1).stream()
                        .anyMatch(c -> c.text().replace(" ", "").equals("점검항목"))) continue;
                Map<Integer,String> grades = new LinkedHashMap<>();
                for (Cell cell : row) {
                    String text = cell.text().replaceAll("\\s+", "");
                    if (cell.span() == 1 && GRADE_LABELS.contains(text)) grades.put(cell.column(), text);
                }
                if (grades.size() >= 2 && new java.util.HashSet<>(grades.values()).size() == grades.size()) headers = grades;
                List<InspectionStore.Option> options = new ArrayList<>();
                String question = "";
                for (Cell cell : row) {
                    if (headers.containsKey(cell.column()) && cell.editable() && cell.span() == 1)
                        options.add(new InspectionStore.Option(cell.key(), headers.get(cell.column())));
                    else if (options.isEmpty() && !cell.continued() && isLabel(cell)) question = cell.text();
                }
                // 같은 문항의 판정 열은 선택 항목 하나로 묶는다.
                boolean grouped = !question.isEmpty() && options.size() >= 2 && options.size() == headers.size();
                for (Cell cell : row) {
                    if (!cell.editable()) continue;
                    // A blank unit in a verdict or free-text row is often deliberately empty.
                    // It remains available in the mapping editor when the form needs a unit entered.
                    if (cell.text().isEmpty() && cell.suggestion().equals(SheetColumns.UNUSED_VERDICT)) continue;
                    if (cell.text().isEmpty() && (cell.suggestion().equals("단위") || cell.suggestion().endsWith(" / 단위"))) continue;
                    if (grouped && headers.containsKey(cell.column())) {
                        if (cell.key().equals(options.get(0).cell())) fields.add(new InspectionStore.Field(
                                cell.key(), shorten(question, 100), InspectionStore.Kind.CHOICE, "", true, options));
                    } else fields.add(suggest(cell));
                }
                if (grades.size() < 2 && row.stream().noneMatch(Cell::editable) && row.stream().noneMatch(Cell::continued)) headers.clear();
            }
        }
        return fields;
    }

    static boolean recommend(Cell cell, InspectionStore.Field field) {
        return cell.editable() && (field.kind() != InspectionStore.Kind.TEXT || MARKER.matcher(cell.text()).matches());
    }

    static void write(File original, File output, Map<String, String> values, String extraNote, List<File> photos)
            throws IOException {
        if (original.getCanonicalFile().equals(output.getCanonicalFile())) {
            throw new IOException("원본 양식과 다른 파일에 저장해야 합니다.");
        }
        try (ZipFile zip = new ZipFile(original)) {
            checkPackage(zip);
            Document document = readXml(zip, MAIN);
            Parsed parsed = inspect(document);
            for (Map.Entry<String, String> entry : values.entrySet()) {
                Element target = parsed.targets().get(entry.getKey());
                if (target == null) throw new IOException("기존 연결 칸을 찾을 수 없습니다. 양식 연결을 확인하세요.");
                if (!entry.getValue().isEmpty() || !"-".equals(text(target))) setCellText(target, entry.getValue());
            }
            Element body = first(document.getDocumentElement(), "body");
            if (!extraNote.trim().isEmpty()) appendParagraph(body, "특이사항: " + extraNote);
            Map<String, byte[]> replacements = new LinkedHashMap<>();
            Map<String, File> addedImages = DocxImages.append(zip, document, body, photos, replacements);
            replacements.put(MAIN, xmlBytes(document));

            try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(output))) {
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry item = entries.nextElement();
                    if (replacements.containsKey(item.getName())) continue;
                    out.putNextEntry(new ZipEntry(item.getName()));
                    try (InputStream in = zip.getInputStream(item)) {
                        AppFiles.copy(in, out, PACKAGE_LIMIT);
                    }
                    out.closeEntry();
                }
                for (Map.Entry<String, byte[]> changed : replacements.entrySet()) {
                    out.putNextEntry(new ZipEntry(changed.getKey()));
                    out.write(changed.getValue());
                    out.closeEntry();
                }
                for (Map.Entry<String, File> image : addedImages.entrySet()) {
                    out.putNextEntry(new ZipEntry(image.getKey()));
                    try (InputStream in = new java.io.FileInputStream(image.getValue())) {
                        AppFiles.copy(in, out, AppFiles.MAX_DOCX);
                    }
                    out.closeEntry();
                }
            }
        }
    }

    private static Parsed inspect(Document document) throws IOException {
        Element root = document.getDocumentElement();
        if (!W.equals(root.getNamespaceURI()) || !"document".equals(root.getLocalName())) {
            throw new IOException("지원되는 Word DOCX 양식인지 확인하세요.");
        }
        Element body = first(root, "body");
        if (body == null) throw new IOException("DOCX 본문을 찾을 수 없습니다.");

        String title = "";
        String heading = "";
        List<Table> tables = new ArrayList<>();
        Map<String, Element> targets = new LinkedHashMap<>();
        int order = 0;
        for (Node node = body.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element element) || !W.equals(element.getNamespaceURI())) continue;
            if ("p".equals(element.getLocalName())) {
                String text = text(element);
                if (!text.isEmpty()) {
                    if (title.isEmpty()) title = shorten(text, 120);
                    heading = shorten(text, 90);
                }
            }
            if (!"tbl".equals(element.getLocalName())) continue;
            List<List<Cell>> rows = new ArrayList<>();
            for (Element rowNode : children(element, "tr")) {
                List<Cell> row = new ArrayList<>();
                int column = positiveAttribute(first(first(rowNode, "trPr"), "gridBefore"), 0);
                List<Element> sourceCells = children(rowNode, "tc");
                for (Element cellNode : sourceCells) {
                    if (++order > MAX_CELLS) throw new IOException("표가 너무 큽니다. 작은 양식으로 나눠 가져오세요.");
                    int physicalCell = row.size();
                    Element props = first(cellNode, "tcPr");
                    int span = Math.max(1, positiveAttribute(first(props, "gridSpan"), 1));
                    if (column + span > MAX_COLUMNS) throw new IOException("열이 너무 많은 표입니다.");
                    Element vertical = first(props, "vMerge");
                    boolean continuation = vertical != null && !"restart".equals(vertical.getAttributeNS(W, "val"));
                    String raw = text(cellNode);
                    Matcher marker = MARKER.matcher(raw);
                    boolean named = marker.matches();
                    boolean placeholder = raw.isEmpty() || raw.matches("[_＿.·…\\s]+") || named || contactPlaceholder(raw, row);
                    SheetColumns.Column context = SheetColumns.find(rows,row,column);
                    String meta=metadata(row,raw);
                    boolean editable = (placeholder || context.accepts(raw) || !meta.isEmpty()) && !continuation && plainCell(cellNode);
                    String key = tables.size() + ":" + rows.size() + ":" + physicalCell;
                    String suggestion = named ? marker.group(1).trim() : label(rows, row, column, tables.size());
                    if (!named && editable && context.active()) suggestion=context.label();
                    if (!meta.isEmpty())suggestion=meta;
                    if (continuation) raw = previousRowLabel(rows, column);
                    String unit = "";
                    if (editable && physicalCell + 1 < sourceCells.size()) {
                        String next = text(sourceCells.get(physicalCell + 1));
                        if (UNIT_CELL.matcher(next).matches()) unit = next;
                    }
                    if (unit.isEmpty() && context.active()) unit=context.unit();
                    Cell cell = new Cell(key, column, span, raw, suggestion, unit, editable, continuation, !context.unit().isEmpty() && !named);
                    if (editable) targets.put(key, cellNode);
                    row.add(cell);
                    column += span;
                }
                if (row.size() > 0) rows.add(row);
            }
            if (!rows.isEmpty()) tables.add(new Table(heading, rows));
            heading = "";
        }
        return new Parsed(new Preview(title, tables), targets);
    }

    private static boolean plainCell(Element cell) {
        for (Node child = cell.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (!(child instanceof Element element)) continue;
            if (!W.equals(element.getNamespaceURI())) return false;
            if ("tcPr".equals(element.getLocalName())) continue;
            if (!"p".equals(element.getLocalName())) return false;
            for (Node part = element.getFirstChild(); part != null; part = part.getNextSibling()) {
                if (!(part instanceof Element item)) continue;
                if (!W.equals(item.getNamespaceURI())) return false;
                if (ListKind.paragraphDecoration(item.getLocalName())) continue;
                if (!"r".equals(item.getLocalName())) return false;
                for (Node run = item.getFirstChild(); run != null; run = run.getNextSibling()) {
                    if (!(run instanceof Element contents)) continue;
                    if (!W.equals(contents.getNamespaceURI())
                            || !ListKind.plainRun(contents.getLocalName())) return false;
                }
            }
        }
        return true;
    }

    private static final class ListKind {
        static boolean paragraphDecoration(String tag) {
            return switch (tag) {
                case "pPr", "bookmarkStart", "bookmarkEnd", "proofErr" -> true;
                default -> false;
            };
        }

        static boolean plainRun(String tag) {
            return switch (tag) {
                case "rPr", "t", "tab", "br", "cr" -> true;
                default -> false;
            };
        }
    }

    static Cell hancomCell(String key, int column, int span, String raw, String neighbour, boolean plain,
                           List<List<Cell>> rows, List<Cell> row, int table) {
        Matcher marker = MARKER.matcher(raw);
        boolean named = marker.matches();
        SheetColumns.Column context=SheetColumns.find(rows,row,column);
        String meta=metadata(row,raw);
        boolean editable = plain && (!meta.isEmpty() || context.accepts(raw) || raw.isEmpty() || named || raw.matches("[_＿.·…\\s]+") || contactPlaceholder(raw, row));
        String suggestion = named ? marker.group(1).trim() : label(rows, row, column, table);
        String unit = editable && UNIT_CELL.matcher(neighbour).matches() ? neighbour : "";
        if(!named && editable && context.active())suggestion=context.label();
        if(!meta.isEmpty())suggestion=meta;
        if(unit.isEmpty() && context.active())unit=context.unit();
        return new Cell(key, column, span, raw, suggestion, unit, editable, false, !context.unit().isEmpty() && !named);
    }

    private static String metadata(List<Cell> row,String raw) {
        if(row.isEmpty() || raw.isEmpty() || raw.startsWith("{{") || raw.matches("[_＿.·…\\s]+"))return "";
        Cell left=row.get(row.size()-1);
        if(left.editable() || left.continued())return "";
        String label=left.text().replaceAll("\\s+","");
        if(!label.matches("시설명|시설명\\(주소\\)|건물명|청사명|점검장소|대상시설|시설물명|점검자|점검자명|작성자|점검자성명|점검일|점검일자|작성일|작성일자|특이사항"))return "";
        if(raw.replaceAll("\\s+","").matches("시설명|건물명|점검자|작성자|점검일자?|작성일자?|특이사항|구분|대상|판정|기록|단위|비고|측정값"))return "";
        if(label.matches("점검일자?|작성일자?") && !InspectionStore.Kind.DATE.valid(raw))return "";
        return label;
    }

    private static boolean contactPlaceholder(String raw, List<Cell> row) {
        if (!"-".equals(raw) || row.isEmpty()) return false;
        return has(row.get(row.size() - 1).text(), "연락처", "전화번호");
    }

    private static String label(List<List<Cell>> rows, List<Cell> row, int column, int tables) {
        String left = "";
        for (int index = row.size() - 1; index >= 0; index--) {
            Cell previous = row.get(index);
            if (isLabel(previous)) {
                left = shorten(previous.text(), 42);
                break;
            }
        }
        String top = "";
        for (int index = rows.size() - 1; index >= 0 && top.isEmpty(); index--) {
            for (Cell previous : rows.get(index)) {
                if (previous.column() <= column && column < previous.column() + previous.span()
                        && isLabel(previous)) {
                    top = shorten(previous.text(), 42);
                    break;
                }
            }
        }
        if (java.util.Arrays.asList("시설명","건물명","청사명","점검장소","대상시설","시설물명","점검자","점검자명","작성자","점검자성명","점검일","점검일자","작성일","작성일자","특이사항","비고").contains(left.replace(" ", ""))) return left;
        if (has(top, "판정", "점검결과", "점검 결과", "조치 내용") && !row.isEmpty() && isLabel(row.get(0))) {
            left = shorten(row.get(0).text(), 42);
        }
        if (has(left, "연락처", "전화번호")) return left;
        if (top.isEmpty() || left.equals(top)) return left.isEmpty()
                ? "표 " + (tables + 1) + " · " + (rows.size() + 1) + "행 " + (column + 1) + "열" : left;
        return left.isEmpty() ? top : left + " / " + top;
    }

    private static String previousRowLabel(List<List<Cell>> rows, int column) {
        if (rows.isEmpty()) return "";
        for (Cell previous : rows.get(rows.size() - 1)) {
            if (previous.column() == column && !previous.editable()) return previous.text();
        }
        return "";
    }

    private static boolean isLabel(Cell cell) {
        String value = cell.text();
        return !cell.editable() && !value.isEmpty()
                && !value.matches("(?i)[+−-]?[0-9]+(?:[.,][0-9]+)?(?:\\s*[%a-z℃°Ω]+)?")
                && !value.matches("(?i)○|△|x") && !UNIT_CELL.matcher(value).matches();
    }

    static String text(Element node) {
        StringBuilder result = new StringBuilder();
        collectText(node, result);
        return result.toString().replace('\u00a0', ' ').trim();
    }

    private static void collectText(Element element, StringBuilder text) {
        for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element child) || !W.equals(child.getNamespaceURI())) continue;
            switch (child.getLocalName()) {
                case "t" -> text.append(child.getTextContent());
                case "tab" -> text.append(' ');
                case "br", "cr" -> text.append('\n');
                case "p" -> {
                    if (text.length() > 0 && text.charAt(text.length() - 1) != '\n') text.append('\n');
                    collectText(child, text);
                }
                default -> collectText(child, text);
            }
        }
    }

    private static void setCellText(Element cell, String value) {
        NodeList textNodes = cell.getElementsByTagNameNS(W, "t");
        Element run;
        if (textNodes.getLength() > 0) {
            run = (Element) textNodes.item(0).getParentNode();
        } else {
            Element paragraph = first(cell, "p");
            if (paragraph == null) {
                paragraph = word(cell, "p");
                cell.appendChild(paragraph);
            }
            run = first(paragraph, "r");
            if (run == null) {
                run = word(cell, "r");
                paragraph.appendChild(run);
            }
        }
        for (String tag : new String[]{"t", "tab", "br", "cr"}) {
            NodeList nodes = cell.getElementsByTagNameNS(W, tag);
            while (nodes.getLength() > 0) {
                Node item = nodes.item(0);
                item.getParentNode().removeChild(item);
            }
        }
        appendText(run, value);
    }

    static void appendParagraph(Element body, String value) {
        Element paragraph = word(body, "p");
        Element run = word(body, "r");
        paragraph.appendChild(run);
        appendText(run, value);
        body.insertBefore(paragraph, first(body, "sectPr"));
    }

    private static void appendText(Element run, String value) {
        String[] lines = value.split("\\R", -1);
        for (int index = 0; index < lines.length; index++) {
            if (index > 0) run.appendChild(word(run, "br"));
            Element text = word(run, "t");
            text.setAttributeNS("http://www.w3.org/XML/1998/namespace", "xml:space", "preserve");
            text.setTextContent(lines[index]);
            run.appendChild(text);
        }
    }

    static Element word(Element parent, String tag) {
        return parent.getOwnerDocument().createElementNS(W, "w:" + tag);
    }

    static Element first(Element node, String tag) {
        if (node == null) return null;
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element && W.equals(element.getNamespaceURI())
                    && tag.equals(element.getLocalName())) return element;
        }
        return null;
    }

    static List<Element> children(Element node, String tag) {
        List<Element> result = new ArrayList<>();
        if(node==null)return result;
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element && W.equals(element.getNamespaceURI())
                    && tag.equals(element.getLocalName())) result.add(element);
        }
        return result;
    }

    private static int positiveAttribute(Element element, int fallback) {
        if (element == null) return fallback;
        try {
            int value = Integer.parseInt(element.getAttributeNS(W, "val"));
            return Math.max(0, Math.min(value, MAX_COLUMNS + 1));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static boolean has(String text, String... terms) {
        for (String term : terms) if (text.contains(term)) return true;
        return false;
    }

    private static String shorten(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length - 1) + "…";
    }

    private static void checkPackage(ZipFile zip) throws IOException {
        if (zip.getEntry(MAIN) == null || zip.getEntry(TYPES) == null) {
            throw new IOException("Word DOCX 양식을 선택하세요.");
        }
        checkArchive(zip);
    }

    static void checkArchive(ZipFile zip) throws IOException {
        long total = 0;
        int count = 0;
        var entries = zip.entries();
        java.util.Set<String> names = new java.util.HashSet<>();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            long size = entry.getSize();
            if (size < 0 || size > PACKAGE_LIMIT || (total += size) > PACKAGE_LIMIT || ++count > 2048
                    || !names.add(entry.getName())) throw new IOException("문서 내부 파일 정보를 확인할 수 없습니다.");
        }
    }

    static Document readXml(ZipFile zip, String name) throws IOException {
        ZipEntry item = zip.getEntry(name);
        if (item == null) throw new IOException("문서 내부 파일이 누락되었습니다.");
        try (InputStream input = zip.getInputStream(item); ByteArrayOutputStream data = new ByteArrayOutputStream()) {
            AppFiles.copy(input, data, XML_LIMIT);
            return parseXml(data.toByteArray());
        }
    }

    static Document parseXml(byte[] bytes) throws IOException {
        String declaration = new String(bytes, StandardCharsets.ISO_8859_1).replace("\u0000", "");
        if (declaration.contains("<!DOCTYPE") || declaration.contains("<!ENTITY")) {
            throw new IOException("외부 XML 선언이 있는 문서는 지원하지 않습니다.");
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setEntityResolver((publicId, systemId) -> {
                throw new SAXException("External XML reference");
            });
            return builder.parse(new ByteArrayInputStream(bytes));
        } catch (ParserConfigurationException | SAXException error) {
            throw new IOException("문서의 XML을 해석할 수 없습니다.", error);
        }
    }

    static byte[] xmlBytes(Document document) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            TransformerFactory.newInstance().newTransformer().transform(new DOMSource(document), new StreamResult(out));
            return out.toByteArray();
        } catch (TransformerException error) {
            throw new IOException("문서를 작성하지 못했습니다.", error);
        }
    }
}
