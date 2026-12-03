package kr.ac.kw.inspectflow;

import kr.dogfoot.hwplib.object.HWPFile;
import kr.dogfoot.hwplib.object.bodytext.Section;
import kr.dogfoot.hwplib.object.bodytext.control.Control;
import kr.dogfoot.hwplib.object.bodytext.control.ControlTable;
import kr.dogfoot.hwplib.object.bodytext.control.table.Cell;
import kr.dogfoot.hwplib.object.bodytext.control.table.Row;
import kr.dogfoot.hwplib.object.bodytext.paragraph.Paragraph;
import kr.dogfoot.hwplib.object.bodytext.paragraph.ParagraphList;
import kr.dogfoot.hwplib.object.fileheader.FileHeader;
import kr.dogfoot.hwplib.reader.ForFileHeader;
import kr.dogfoot.hwplib.reader.HWPReader;
import kr.dogfoot.hwplib.util.compoundFile.reader.CompoundFileReader;
import kr.dogfoot.hwplib.util.compoundFile.reader.StreamReader;
import kr.dogfoot.hwplib.writer.HWPWriter;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class HwpTemplate {
    private final HWPFile document;
    private final HancomTables<ParagraphList> grid = new HancomTables<>();
    private String title = "";

    private HwpTemplate(File file, HangulPage page) throws IOException {
        FileHeader header = new FileHeader();
        try (FileInputStream in = new FileInputStream(file)) {
            CompoundFileReader compound = new CompoundFileReader(in);
            try {
                StreamReader stream = compound.getChildStreamReader("FileHeader", false, null);
                try { ForFileHeader.read(header, stream); } finally { stream.close(); }
            } finally { compound.close(); }
        } catch (Exception e) {
            throw new IOException("한글 5.x HWP 문서인지 확인하세요. 이전 형식은 한글에서 HWPX로 저장해 주세요.", e);
        }
        if (header.hasPassword() || header.isDistribution() || header.isDRMDocument()
                || header.isEncryptPublicCertification() || header.isPublicCertificationDRMDocument()
                || (page == null && header.hasSignature())) {
            throw new IOException("암호·배포용 보호·서명이 없는 편집용 HWP 사본을 선택하세요.");
        }
        try (FileInputStream in = new FileInputStream(file)) {
            document = HWPReader.fromInputStream(in);
            inspect(page);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("한글 표를 읽을 수 없습니다. 한글에서 HWPX로 저장한 사본을 사용해 주세요.", e);
        }
    }

    static DocxTemplate.Preview read(File file) throws IOException {
        HwpTemplate template = new HwpTemplate(file, null);
        return new DocxTemplate.Preview(template.title, template.grid.tables);
    }

    static void readPage(File file, HangulPage page) throws IOException {
        new HwpTemplate(file, page);
    }

    private void inspect(HangulPage page) throws IOException {
        for (Section section : document.getBodyText().getSectionList()) {
            String heading = "";
            for (Paragraph p : section) {
                if(page!=null && p.getHeader().getDivideSort().isDividePage())page.pageBreak();
                String line = paragraphText(p).trim();
                if (!line.isEmpty()) {
                    if (page != null) page.paragraph(line,css(p,0));
                    heading = line.substring(0, Math.min(90, line.length()));
                    if (title.isEmpty()) title = heading;
                }
                if (p.getControlList() == null) continue;
                for (Control control : p.getControlList()) {
                    if(page!=null && control instanceof kr.dogfoot.hwplib.object.bodytext.control.ControlSectionDefine sectionDef){
                        var def=sectionDef.getPageDef();
                        page.paper(def.getPaperWidth()/75.0,def.getLeftMargin()/75.0,def.getRightMargin()/75.0,
                                def.getPaperHeight()/75.0,def.getTopMargin()/75.0,def.getBottomMargin()/75.0);
                    }
                    if (page!=null && control instanceof kr.dogfoot.hwplib.object.bodytext.control.gso.ControlPicture picture)
                        showPicture(picture, page);
                    if (!(control instanceof ControlTable table)) continue;
                    List<List<HangulPage.Box>> boxes = new ArrayList<>();
                    List<List<HancomTables.Slot<ParagraphList>>> rows = new ArrayList<>();
                    for (Row source : table.getRowList()) {
                        List<HancomTables.Slot<ParagraphList>> row = new ArrayList<>();
                        List<HangulPage.Box> lineBoxes=new ArrayList<>();
                        for (Cell cell : source.getCellList()) {
                            var info = cell.getListHeader();
                            if (info.getRowIndex() != rows.size()) throw HancomTables.invalidGrid();
                            ParagraphList list = cell.getParagraphList();
                            boolean plain = list.getParagraphCount() == 1 && !info.getProperty().isProtectCell();
                            StringBuilder cellText = new StringBuilder();
                            for (Paragraph para : list) {
                                if (cellText.length() > 0) cellText.append('\n');
                                cellText.append(paragraphText(para));
                                if (para.getControlList() != null && !para.getControlList().isEmpty() || para.getRangeTag() != null)
                                    plain = false;
                                if (para.getText() != null) for (var ch : para.getText().getCharList()) {
                                    if (ch.getCode() < 32 && !ch.isParaBreak() && !ch.isLineBreak()) plain = false;
                                }
                            }
                            if(page!=null){
                                String key=grid.tables.size()+":"+rows.size()+":"+info.getColIndex();
                                lineBoxes.add(new HangulPage.Box(info.getColIndex(),info.getColSpan(),info.getRowSpan(),key,
                                        cellText.toString().trim(),info.getWidth()/75.0,info.getHeight()/75.0,
                                        css(list.getParagraphCount()==0?null:list.getParagraph(0),info.getBorderFillId())));
                            }
                            row.add(new HancomTables.Slot<>(info.getColIndex(), info.getColSpan(), info.getRowSpan(),
                                    cellText.toString().trim(), plain, list));
                        }
                        if(page!=null){
                            lineBoxes.sort(java.util.Comparator.comparingInt(HangulPage.Box::column));boxes.add(lineBoxes);
                        }
                        rows.add(row);
                    }
                    grid.add(heading, rows);
                    if (page != null) page.table(boxes,null);
                    heading = "";
                }
            }
        }
    }

    private void showPicture(kr.dogfoot.hwplib.object.bodytext.control.gso.ControlPicture picture, HangulPage page) {
        int index=picture.getShapeComponentPicture().getPictureInfo().getBinItemID()-1;
        var bins=document.getDocInfo().getBinDataList();
        if(index<0 || index>=bins.size())return;
        var ref=bins.get(index);
        String ext=ref.getExtensionForEmbedding();
        if(ext==null || !ext.matches("(?i)png|jpg|jpeg"))return;
        String name=String.format(java.util.Locale.ROOT,"BIN%04X.%s",ref.getBinDataID(),ext);
        for(var data:document.getBinData().getEmbeddedBinaryDataList()) if(name.equalsIgnoreCase(data.getName())){
            page.pictureBytes(data.getData(),ext,(int)(picture.getHeader().getWidth()/75));return;
        }
    }

    private String css(Paragraph p,int fillId){
        var info=document.getDocInfo();String color="",align="",borders="";double size=0;boolean bold=false;
        if(fillId>0 && fillId<=info.getBorderFillList().size()){
            var border=info.getBorderFillList().get(fillId-1);
            borders=edge("left",border.getLeftBorder())+edge("right",border.getRightBorder())
                    +edge("top",border.getTopBorder())+edge("bottom",border.getBottomBorder());
            var pattern=border.getFillInfo().getPatternFill();
            if(pattern!=null){
                var c=pattern.getBackColor();
                color=String.format(java.util.Locale.ROOT,"%02x%02x%02x",c.getR()&255,c.getG()&255,c.getB()&255);
            }
        }
        if(p!=null){
            int idx=p.getHeader().getParaShapeId();
            if(idx>=0 && idx<info.getParaShapeList().size())align=info.getParaShapeList().get(idx).getProperty1().getAlignment().name();
            if(p.getCharShape()!=null && !p.getCharShape().getPositonShapeIdPairList().isEmpty()){
                int id=(int)p.getCharShape().getPositonShapeIdPairList().get(0).getShapeId();
                if(id>=0 && id<info.getCharShapeList().size()){
                    var ch=info.getCharShapeList().get(id);size=ch.getBaseSize()/100.0;bold=ch.getProperty().isBold();
                }
            }
        }
        return borders+HangulPage.style(align,size,bold,color);
    }

    private static String edge(String side,kr.dogfoot.hwplib.object.docinfo.borderfill.EachBorder edge){
        if(edge==null || edge.getType()==null || edge.getThickness()==null)return "";
        var color=edge.getColor();
        String rgb=String.format(java.util.Locale.ROOT,"%02x%02x%02x",color.getR()&255,color.getG()&255,color.getB()&255);
        double mm=Double.parseDouble(edge.getThickness().name().substring(2).replace('_','.'));
        return HangulPage.border(side,edge.getType().name(),mm*96/25.4,rgb);
    }
    private static String paragraphText(Paragraph p) throws IOException {
        String text = p.getNormalString();
        return text == null ? "" : text;
    }

    private static void setLine(Paragraph p, String value) throws IOException {
        p.createText();
        p.getText().addString(value);
        long style = 0;
        if (p.getCharShape() != null && !p.getCharShape().getPositonShapeIdPairList().isEmpty())
            style = p.getCharShape().getPositonShapeIdPairList().get(0).getShapeId();
        p.createCharShape();
        p.getCharShape().addParaCharShape(0, style);
        p.deleteLineSeg();
    }

    static void write(File original, File output, Map<String,String> values, String note) throws IOException {
        write(original,output,values,note,java.util.Collections.emptyList());
    }

    static void write(File original, File output, Map<String,String> values, String note, List<File> photos) throws IOException {
        HwpTemplate template = new HwpTemplate(original, null);
        for (var value : values.entrySet()) {
            ParagraphList list = template.grid.targets.get(value.getKey());
            if (list == null) throw new IOException("HWP 표에서 연결한 칸을 찾을 수 없습니다.");
            Paragraph first = list.getParagraph(0);
            if (value.getValue().isEmpty() && "-".equals(paragraphText(first).trim())) continue;
            String[] lines = value.getValue().split("\\R", -1);
            setLine(first, lines[0]);
            for (int i = 1; i < lines.length; i++) {
                Paragraph next = first.clone();
                setLine(next, lines[i]);
                list.addParagraph(next);
            }
        }
        if (!note.isEmpty()) {
            var sections = template.document.getBodyText().getSectionList();
            Section last = sections.get(sections.size() - 1);
            for (String line : ("특이사항: " + note).split("\\R", -1)) setLine(last.addNewParagraph(), line);
        }
        HwpFormWriter.appendPhotos(template.document,photos);
        try {
            HWPWriter.toFile(template.document, output.getAbsolutePath());
        } catch (Exception e) { throw new IOException("점검 결과를 HWP로 저장하지 못했습니다.", e); }
    }
}

