package kr.ac.kw.inspectflow;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class ReportConversionTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void editableFormatsKeepMergedAddressAndMultilineValue() throws Exception {
        File source=temp.newFile("source.hwpx");
        try(var in=getClass().getResourceAsStream("/hancom/electrical.hwpx")) {
            assertNotNull(in);
            Files.write(source.toPath(),in.readAllBytes());
        }
        byte[] original=Files.readAllBytes(source.toPath());
        var rows=HwpxTemplate.read(source).tables().get(0).rows();
        var site=rows.get(1).get(1);
        var number=rows.get(2).get(1);
        var note=rows.get(4).get(1);
        var entries=List.of(
            entry(site,InspectionStore.Kind.SITE,""),
            entry(number,InspectionStore.Kind.NUMBER,"-22.9"),
            entry(note,InspectionStore.Kind.NOTE,""));
        var inspection=new InspectionStore.Inspection(1,1,"설비",source.getName(),"OO관 <A&B>","김","2026-12-01",
                "첫 줄\n둘째 줄",true,1,3,3,0,0);
        for(TemplateFormat format:TemplateFormat.values()) {
            File output=temp.newFile("report."+format.extension);
            InspectionReport.exportForm(format.extension, source, output, temp.getRoot(), inspection, entries, Collections.emptyList());
            assertEquals(format,TemplateFormat.detect(output));
            var result=format.read(output).tables().get(0).rows();
            assertEquals(2,result.get(1).get(1).span());
            assertEquals("OO관 <A&B>",result.get(1).get(1).text());
            assertEquals("-22.9",result.get(2).get(1).text());
            assertEquals("kV",result.get(2).get(2).text());
            assertEquals("첫 줄\n둘째 줄",result.get(4).get(1).text());
        }
        assertArrayEquals(original,Files.readAllBytes(source.toPath()));
    }

    private static InspectionStore.Entry entry(DocxTemplate.Cell cell,InspectionStore.Kind kind,String value) {
        return new InspectionStore.Entry(new InspectionStore.Field(cell.key(),cell.suggestion(),kind,cell.unit(),false),value);
    }
}
