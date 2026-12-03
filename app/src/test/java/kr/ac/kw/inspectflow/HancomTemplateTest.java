package kr.ac.kw.inspectflow;

import static org.junit.Assert.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

public class HancomTemplateTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void binaryHwpRoundTrip() throws Exception { roundTrip(TemplateFormat.HWP); }
    @Test public void xmlHwpxRoundTrip() throws Exception { roundTrip(TemplateFormat.HWPX); }

    private void roundTrip(TemplateFormat expected) throws Exception {
        File input = temp.newFile("picked-without-extension");
        try (InputStream in = getClass().getResourceAsStream("/hancom/electrical." + expected.extension)) {
            assertNotNull(in);
            Files.write(input.toPath(), in.readAllBytes());
        }
        byte[] before = Files.readAllBytes(input.toPath());
        assertEquals(expected, TemplateFormat.detect(input));
        DocxTemplate.Preview preview = expected.read(input);
        assertEquals(4, preview.available());
        var rows = preview.tables().get(0).rows();
        assertEquals(2, rows.get(1).get(1).span());
        assertEquals("kV", DocxTemplate.suggest(rows.get(2).get(1)).unit());
        assertEquals("mA", DocxTemplate.suggest(rows.get(3).get(1)).unit());
        Map<String,String> values = new LinkedHashMap<>();
        values.put(rows.get(1).get(1).key(), "연구동 <A&B>");
        values.put(rows.get(2).get(1).key(), "22.9");
        values.put(rows.get(4).get(1).key(), "누설 없음\n재점검 완료");
        File output = temp.newFile("result." + expected.extension);
        if (expected == TemplateFormat.HWP) HwpTemplate.write(input, output, values, "추가 메모");
        else HwpxTemplate.write(input, output, values, "추가 메모");
        assertEquals(expected, TemplateFormat.detect(output));
        var result = expected.read(output).tables().get(0).rows();
        assertEquals("연구동 <A&B>", result.get(1).get(1).text());
        assertEquals("22.9", result.get(2).get(1).text());
        assertEquals("kV", result.get(2).get(2).text());
        assertTrue(result.get(3).get(1).editable());
        assertEquals("누설 없음\n재점검 완료", result.get(4).get(1).text());
        HangulPage.Document page = HangulPage.read(output);
        assertEquals(expected, page.format());
        assertTrue(page.html().contains("colspan=\"2\" rowspan=\"1\">연구동 &lt;A&amp;B&gt;</td>"));
        assertTrue(page.html().contains(">22.9</td>"));
        assertTrue(page.html().contains(">kV</td>"));
        assertTrue(page.html().contains("누설 없음\n재점검 완료"));
        assertTrue(page.html().indexOf("특이사항: 추가 메모") > page.html().lastIndexOf("</table>"));
        assertArrayEquals(before, Files.readAllBytes(input.toPath()));
    }
}

