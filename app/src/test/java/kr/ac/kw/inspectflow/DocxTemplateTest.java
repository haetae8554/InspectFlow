package kr.ac.kw.inspectflow;

import static org.junit.Assert.*;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public class DocxTemplateTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void suggestionsPreferTheActualUnitAndSkipBlankUnitCells() throws Exception {
        File template = template();
        List<List<DocxTemplate.Cell>> rows = DocxTemplate.read(template).tables().get(0).rows();
        DocxTemplate.Cell voltage = rows.get(1).get(1);
        InspectionStore.Field field = DocxTemplate.suggest(voltage);
        assertEquals(InspectionStore.Kind.NUMBER, field.kind());
        assertEquals("kV", field.unit());
        assertTrue(DocxTemplate.recommend(voltage, field));
        DocxTemplate.Cell blankUnit = rows.get(2).get(2);
        assertFalse(DocxTemplate.recommend(blankUnit, DocxTemplate.suggest(blankUnit)));
        assertFalse(DocxTemplate.defaultFields(DocxTemplate.read(template)).stream().anyMatch(f -> f.cell().equals(blankUnit.key())));
    }

    @Test public void fillingTabOnlyCellPreservesOriginalAndNeighbouringUnit() throws Exception {
        File template = template();
        File result = folder.newFile("result.docx");
        DocxTemplate.Cell cell = DocxTemplate.read(template).tables().get(0).rows().get(1).get(1);
        DocxTemplate.write(template, result, Map.of(cell.key(), "22.9"), "", Collections.emptyList());
        List<DocxTemplate.Cell> written = DocxTemplate.read(result).tables().get(0).rows().get(1);
        assertEquals("22.9", written.get(1).text());
        assertEquals("kV", written.get(2).text());
        try (ZipFile original = new ZipFile(template); ZipFile filled = new ZipFile(result)) {
            assertEquals(1, DocxTemplate.readXml(original, "word/document.xml").getElementsByTagNameNS(DocxTemplate.W, "tab").getLength());
            assertEquals(0, DocxTemplate.readXml(filled, "word/document.xml").getElementsByTagNameNS(DocxTemplate.W, "tab").getLength());
        }
    }

    @Test public void plainFireChecklistProvidesFieldNamesCriteriaAndStableCellAddresses() throws Exception {
        File original = template(row("점검 항목", "확인 내용", "판정")
                + row("소화기", "위치 표지가 보이는지", "") + row("유도등", "표시를 식별할 수 있는지", ""));
        DocxTemplate.Preview preview = DocxTemplate.read(original);
        List<InspectionStore.Field> fields = DocxTemplate.defaultFields(preview);
        assertEquals(2, fields.size());
        InspectionStore.Field first = fields.get(0), last = fields.get(1);
        assertEquals("소화기 / 판정", first.name());
        assertEquals(InspectionStore.Kind.VERDICT, first.kind());
        assertEquals("표시를 식별할 수 있는지", preview.instructions().get(last.cell()));
        java.util.LinkedHashMap<String, String> answers = new java.util.LinkedHashMap<>();
        answers.put(last.cell(), "X");
        answers.put(first.cell(), "○");
        File saved = folder.newFile("fire.docx");
        DocxTemplate.write(original, saved, answers, "", Collections.emptyList());
        List<List<DocxTemplate.Cell>> rows = DocxTemplate.read(saved).tables().get(0).rows();
        assertEquals("○", rows.get(1).get(2).text());
        assertEquals("X", rows.get(2).get(2).text());
        assertEquals("위치 표지가 보이는지", rows.get(1).get(1).text());
        assertTrue(DocxTemplate.read(original).tables().get(0).rows().get(1).get(2).editable());
    }

    @Test public void substationSheetPreservesSourceAddressesAndRecognizesPreviouslyFilledMeasurements() throws Exception {
        File template=new File("src/main/assets/oo-substation.docx");
        var form=DocxTemplate.read(template);
        var fields=DocxTemplate.defaultFields(form);
        assertEquals(26,fields.stream().filter(f->f.kind()==InspectionStore.Kind.VERDICT).count());
        assertEquals(46,fields.stream().filter(f->f.kind()==InspectionStore.Kind.NUMBER).count());
        var sample=Map.of("1:1:2","△","2:2:1","22.9","2:2:3","23.0","3:3:7","105","3:3:8","-98","6:0:1","OO관","6:0:3","한태윤","6:1:1","2026-11-30");
        File result=folder.newFile("recorded.docx");
        DocxTemplate.write(template,result,sample,"",List.of());
        var restored=DocxTemplate.read(result);
        assertEquals(sample,DocxTemplate.sourceReadings(restored));
        assertEquals(fields,DocxTemplate.defaultFields(restored));
        assertEquals("kV",fields.stream().filter(f->f.cell().equals("2:2:3")).findFirst().get().unit());
        String html=HangulPage.read(result,Map.of("3:3:8",new HangulPage.Input("역률","-98"))).html();
        assertTrue(html.contains("rowspan=\"10\""));
        assertTrue(html.contains("inspectflow://cell/3:3:8"));
        assertTrue(html.contains("#D9D9D9"));
        assertTrue(html.contains(">22,900 V"));
    }

    @Test public void periodsUseLocalCalendarBoundariesAcrossNewYear() {
        java.time.LocalDate day = java.time.LocalDate.of(2027, 1, 1);
        assertEquals(day, AreaBook.Cycle.DAY.start(day));
        assertEquals(java.time.LocalDate.of(2026, 12, 28), AreaBook.Cycle.WEEK.start(day));
        assertEquals(day, AreaBook.Cycle.MONTH.start(day.plusDays(30)));
    }

    @Test public void gradeColumnsStoreOneAnswerAndOnlyMarkItsOriginalCell() throws Exception {
        File form = template(row("항목", "양호", "주의", "불량", "해당없음") + row("유도등", "", "", "", ""));
        List<InspectionStore.Field> fields = DocxTemplate.defaultFields(DocxTemplate.read(form));
        assertEquals(1, fields.size());
        InspectionStore.Field field = fields.get(0);
        assertEquals(InspectionStore.Kind.CHOICE, field.kind());
        assertEquals("유도등", field.name());
        assertEquals(field.options(), InspectionStore.Field.readOptions(field.storedOptions()));
        assertTrue(field.valid("주의"));
        assertFalse(field.valid("수리요"));
        File output = folder.newFile("checked.docx");
        InspectionStore.Inspection info = new InspectionStore.Inspection(1, 1, "점검표", form.getName(),
                "본관", "점검자", "2026-11-30", "", true, 1, 4, 4, 1, 0);
        InspectionReport.filledTemplate(form, output, info, List.of(new InspectionStore.Entry(field, "주의")), List.of());
        var cells = DocxTemplate.read(output).tables().get(0).rows().get(1);
        assertEquals(List.of("유도등", "", "○", "", ""), cells.stream().map(DocxTemplate.Cell::text).toList());
    }

    private File template() throws Exception {
        String rows = row("항목", "측정값", "단위") + row("전압 (V)", "", "kV") + row("외관 판정", "", "");
        return template(rows.replaceFirst("<w:t></w:t>", "<w:tab/>"));
    }

    @Test public void mappedCellAfterMergedLabelWritesAtItsDisplayedColumn() throws Exception {
        String merged = row("수전 전압", "", "kV").replaceFirst("<w:tc>", "<w:tc><w:tcPr><w:gridSpan w:val=\"2\"/></w:tcPr>");
        File original = template(row("설비", "항목", "측정값", "단위") + merged + row("예비", "전압", "", "V"));
        DocxTemplate.Cell target = DocxTemplate.read(original).tables().get(0).rows().get(1).get(1);
        assertEquals(2, target.column()); // The second physical cell is the third visible column.
        assertTrue(target.editable());
        File output = folder.newFile("merged-result.docx");
        DocxTemplate.write(original, output, Map.of(target.key(), "23.1"), "", Collections.emptyList());
        try (ZipFile zip = new ZipFile(output)) {
            var rows = DocxTemplate.readXml(zip, "word/document.xml").getElementsByTagNameNS(DocxTemplate.W, "tr");
            assertEquals("수전 전압", rows.item(1).getFirstChild().getTextContent());
            assertEquals("23.1", rows.item(1).getChildNodes().item(1).getTextContent());
            assertEquals("kV", rows.item(1).getLastChild().getTextContent());
            assertEquals("", rows.item(2).getChildNodes().item(2).getTextContent());
        }
    }

    private File template(String rows) throws Exception {
        File file = folder.newFile("form.docx");
        String xml = "<w:document xmlns:w=\"" + DocxTemplate.W + "\"><w:body><w:tbl>"
                + rows + "</w:tbl></w:body></w:document>";
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write(("<Types xmlns=\"" + DocxTemplate.TYPE_NS + "\"/>").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return file;
    }

    private static String row(String... values) {
        StringBuilder xml = new StringBuilder("<w:tr>");
        for (String value : values) xml.append("<w:tc><w:p><w:r><w:t>").append(value).append("</w:t></w:r></w:p></w:tc>");
        return xml.append("</w:tr>").toString();
    }
}
