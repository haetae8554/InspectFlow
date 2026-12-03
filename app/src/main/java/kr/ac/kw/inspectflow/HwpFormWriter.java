package kr.ac.kw.inspectflow;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import kr.dogfoot.hwplib.object.HWPFile;
import kr.dogfoot.hwplib.object.bodytext.Section;
import kr.dogfoot.hwplib.object.bodytext.paragraph.Paragraph;
import kr.dogfoot.hwplib.object.bodytext.control.*;
import kr.dogfoot.hwplib.object.bodytext.control.ctrlheader.CtrlHeaderGso;
import kr.dogfoot.hwplib.object.bodytext.control.ctrlheader.gso.*;
import kr.dogfoot.hwplib.object.bodytext.control.gso.*;
import kr.dogfoot.hwplib.object.bodytext.control.gso.textbox.TextVerticalAlignment;
import kr.dogfoot.hwplib.object.bodytext.control.table.DivideAtPageBoundary;
import kr.dogfoot.hwplib.object.docinfo.borderfill.*;
import kr.dogfoot.hwplib.object.docinfo.bindata.*;
import kr.dogfoot.hwplib.object.docinfo.borderfill.fillinfo.PatternType;
import kr.dogfoot.hwplib.object.docinfo.borderfill.fillinfo.PictureEffect;
import kr.dogfoot.hwplib.object.docinfo.parashape.Alignment;
import kr.dogfoot.hwplib.tool.blankfilemaker.BlankFileMaker;
import kr.dogfoot.hwplib.writer.HWPWriter;
import static kr.ac.kw.inspectflow.FormDocument.*;

final class HwpFormWriter {
    private final HWPFile file;
    private final Section section;

    private HwpFormWriter(HWPFile source) {
        file=source;
        var sections=file.getBodyText().getSectionList();
        section=sections.get(sections.size()-1);
    }
    private final Map<String,Integer> fonts=new HashMap<>(), paragraphs=new HashMap<>(), borders=new HashMap<>();
    private boolean first=true, pageBreak;
    private int y, width, pageHeight, z;

    static void write(FormDocument doc,File output) throws IOException {
        try { new HwpFormWriter(BlankFileMaker.make()).save(doc,output); }
        catch(Exception e) { throw new IOException("한글 문서를 작성할 수 없습니다.",e); }
    }
    private void save(FormDocument doc,File output) throws Exception {
        var p=doc.paper;
        width=units(p.inside());pageHeight=units(p.height()-p.top()-p.bottom());
        for(var control:section.getParagraph(0).getControlList()) if(control instanceof ControlSectionDefine def) {
            var page=def.getPageDef();
            page.setPaperWidth(units(p.width()));page.setPaperHeight(units(p.height()));
            page.setLeftMargin(units(p.left()));page.setRightMargin(units(p.right()));
            page.setTopMargin(units(p.top()));page.setBottomMargin(units(p.bottom()));
            page.setHeaderMargin(0);page.setFooterMargin(0);
        }
        var info=file.getDocInfo();
        for(var names:java.util.Arrays.asList(info.getHangulFaceNameList(),info.getEnglishFaceNameList(),info.getHanjaFaceNameList(),
                info.getJapaneseFaceNameList(),info.getEtcFaceNameList(),info.getSymbolFaceNameList(),info.getUserFaceNameList()))names.get(1).setName("맑은 고딕");
        for(Block block:doc.blocks) {
            if(block==Break.PAGE) pageBreak=true;
            else if(block instanceof Text text) for(String line:text.value().split("\\R",-1)) {
                int height=lineHeight(text.style());
                Paragraph paragraph=next(height);
                text(paragraph,line,text.style(),width,y);
                y+=height+units(size(text.style(),"margin-bottom",2));
            }
            else if(block instanceof Table table) table(table);
            else if(block instanceof Picture picture) picture(picture);
        }
        HWPWriter.toFile(file,output.getPath());
    }
    private Paragraph next(int height) {
        Paragraph p=first?section.getParagraph(0):section.addNewParagraph();
        if(!first && (pageBreak || (y>0 && y+height>pageHeight && height<=pageHeight))) {
            y=0;p.getHeader().getDivideSort().setDividePage(true);
        }
        pageBreak=false;first=false;
        if(p.getText()==null)p.createText();
        return p;
    }
    private static int lineHeight(String css) { return (int)Math.ceil(size(css,"font-size",10)*118); }
    private void shape(Paragraph p,String css) {
        int size=(int)Math.round(FormDocument.size(css,"font-size",10)*100);
        boolean bold=css.contains("font-weight:bold");
        int font=fonts.computeIfAbsent(size+"/"+bold,k->{
            var list=file.getDocInfo().getCharShapeList();var f=list.get(0).clone();
            f.setBaseSize(size);f.getProperty().setBold(bold);list.add(f);return list.size()-1;
        });
        String align=property(css,"text-align","left");
        int para=paragraphs.computeIfAbsent(align,k->{
            var list=file.getDocInfo().getParaShapeList();var s=list.get(0).clone();
            s.getProperty1().setAlignment("center".equals(k)?Alignment.Center:"right".equals(k)?Alignment.Right:Alignment.Left);
            s.setLeftMargin(0);s.setRightMargin(0);s.setIndent(0);s.setLineSpace(110);s.setLineSpace2(110);
            list.add(s);return list.size()-1;
        });
        p.getHeader().setParaShapeId(para);p.createCharShape();p.getCharShape().addParaCharShape(0,font);
    }
    private static void segment(Paragraph p,int start,int pos,int height,int width) {
        var line=p.getLineSeg().addNewLineSegItem();
        line.setTextStartPosition(start);line.setLineVerticalPosition(pos);line.setLineHeight(height);
        line.setTextPartHeight(height);line.setDistanceBaseLineToLineVerticalPosition(Math.max(1,height*85/100));
        line.setSegmentWidth(width);line.getTag().setFirstSegmentAtLine(true);line.getTag().setLastSegmentAtLine(true);
    }
    private void text(Paragraph p,String value,String css,int width,int top) throws Exception {
        if(p.getText()==null)p.createText();
        p.getText().addString(value.replace('\t',' '));shape(p,css);p.createLineSeg();
        // Let the word processor lay out long paragraphs from their original editable text.
        if(value.length()*size(css,"font-size",10)*100 > width) p.deleteLineSeg();
        else segment(p,0,top,lineHeight(css),width);
    }
    private void inline(Paragraph p,CtrlHeaderGso header,int w,int h) {
        var prop=header.getProperty();
        prop.setLikeWord(true);prop.setApplyLineSpace(true);
        prop.setWidthCriterion(WidthCriterion.Absolute);prop.setHeightCriterion(HeightCriterion.Absolute);
        header.setWidth(w);header.setHeight(h);header.setzOrder(z++);
        shape(p,"");p.createLineSeg();segment(p,0,y,h,width);
        y=(y+h<=pageHeight)?y+h:(y+h)%pageHeight;
    }
    private int border(String fill) {
        return borders.computeIfAbsent(fill,k->{
            var b=file.getDocInfo().addNewBorderFill();
            b.getDiagonalBorder().setType(BorderType.None);b.getDiagonalBorder().setThickness(BorderThickness.MM0_2);
            for(var side:java.util.Arrays.asList(b.getLeftBorder(),b.getRightBorder(),b.getTopBorder(),b.getBottomBorder())) {
                side.setType(BorderType.Solid);side.setThickness(BorderThickness.MM0_2);side.getColor().setValue(0x333333);
            }
            if(!k.isEmpty()) {
                int rgb=Integer.parseInt(k.substring(1),16);
                b.getFillInfo().getType().setPatternFill(true);b.getFillInfo().createPatternFill();
                var brush=b.getFillInfo().getPatternFill();brush.setPatternType(PatternType.None);
                brush.getBackColor().setValue((rgb>>16)| (rgb&0xff00) | ((rgb&255)<<16));brush.getPatternColor().setValue(0);
            }
            return file.getDocInfo().getBorderFillList().size();
        });
    }
    private void table(Table src) throws Exception {
        double[] edges=src.edges(),heights=src.rowHeights();
        int[] offsets=new int[heights.length+1];
        for(int i=0;i<heights.length;i++)offsets[i+1]=offsets[i]+units(heights[i]);
        int h=offsets[heights.length];
        Paragraph p=next(h);p.getText().addExtendCharForTable();
        var control=(ControlTable)p.addNewControl(ControlType.Table);
        inline(p,control.getHeader(),units(src.width()),h);
        control.getHeader().getProperty().setObjectNumberSort(ObjectNumberSort.Table);
        var table=control.getTable();table.setRowCount(src.rows().size());table.setColumnCount(src.columns());
        table.setBorderFillId(border(""));table.getProperty().setDivideAtPageBoundary(DivideAtPageBoundary.DivideByCell);
        table.setLeftInnerMargin(100);table.setRightInnerMargin(100);
        for(int r=0;r<src.rows().size();r++) {
            var row=control.addNewRow();
            for(var c:src.rows().get(r)) {
                var cell=row.addNewCell();var head=cell.getListHeader();
                int w=units(edges[c.column()+c.across()])-units(edges[c.column()]);
                head.setColIndex(c.column());head.setRowIndex(r);head.setColSpan(c.across());head.setRowSpan(c.down());
                head.setWidth(w);head.setHeight(offsets[r+c.down()]-offsets[r]);
                head.setLeftMargin(100);head.setRightMargin(100);head.setTextWidth(Math.max(1,w-200));
                head.setFieldName("");head.getProperty().setTextVerticalAlignment(TextVerticalAlignment.Center);
                head.setBorderFillId(border(property(c.style(),"background-color","")));
                String[] lines=c.text().split("\\R",-1);
                head.setParaCount(lines.length);
                int pos=0;
                for(String line:lines) {
                    var cp=cell.getParagraphList().addNewParagraph();
                    text(cp,line,c.style(),Math.max(1,w-200),pos);pos+=lineHeight(c.style());
                }
            }
            table.addCellCountOfRow(row.getCellList().size());
        }
    }
    static void appendPhotos(HWPFile file,java.util.List<File> photos) throws IOException {
        if (photos.isEmpty()) return;
        HwpFormWriter writer=new HwpFormWriter(file);
        FormDocument gallery=new FormDocument();
        for (var p : writer.section) if (p.getControlList()!=null) for (var c : p.getControlList())
            if (c instanceof ControlSectionDefine def) {
                var page=def.getPageDef();
                gallery.setPaper((int)(page.getPaperWidth()/75),(int)(page.getLeftMargin()/75),(int)(page.getRightMargin()/75),
                        page.getPaperHeight()/75.0,page.getTopMargin()/75.0,page.getBottomMargin()/75.0);
            }
        gallery.appendPhotos(photos);
        writer.first=false;writer.pageBreak=true;writer.width=units(gallery.paper.inside());
        writer.pageHeight=units(gallery.paper.height()-gallery.paper.top()-gallery.paper.bottom());
        try {
            for (Block b:gallery.blocks) {
                if(b instanceof Text t) {
                    Paragraph p=writer.next(lineHeight(t.style()));
                    writer.text(p,t.value(),t.style(),writer.width,0);writer.y+=lineHeight(t.style());
                } else if(b instanceof Picture pic)writer.picture(pic);
            }
        } catch (Exception e) { throw new IOException("한글에 사진을 첨부하지 못했습니다.",e); }
    }

    private void picture(Picture picture) {
        int w=units(picture.width()),h=units(picture.height());
        Paragraph p=next(h);p.getText().addExtendCharForGSO();
        var control=(ControlPicture)p.addNewGsoControl(GsoControlType.Picture);
        inline(p,control.getHeader(),w,h);
        var shape=control.getShapeComponent();
        shape.setWidthAtCreate(w);shape.setHeightAtCreate(h);shape.setWidthAtCurrent(w);shape.setHeightAtCurrent(h);shape.setMatrixsNormal();
        var pic=control.getShapeComponentPicture();
        pic.getRightTop().setX(w);pic.getLeftBottom().setY(h);pic.getRightBottom().setX(w);pic.getRightBottom().setY(h);
        pic.setRightAfterCutting(w);pic.setBottomAfterCutting(h);
        int id=1;
        for(var stored:file.getDocInfo().getBinDataList())id=Math.max(id,stored.getBinDataID()+1);
        var bin=file.getDocInfo().addNewBinData();
        bin.getProperty().setType(BinDataType.Embedding);bin.getProperty().setCompress(BinDataCompress.NoCompress);
        bin.setBinDataID(id);bin.setExtensionForEmbedding(picture.extension());
        file.getBinData().addNewEmbeddedBinaryData(String.format(Locale.ROOT,"BIN%04X.%s",id,picture.extension()),picture.bytes(),BinDataCompress.NoCompress);
        pic.getPictureInfo().setBinItemID(file.getDocInfo().getBinDataList().size());pic.getPictureInfo().setEffect(PictureEffect.RealPicture);
    }
}
