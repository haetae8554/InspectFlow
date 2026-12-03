package kr.ac.kw.inspectflow;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static kr.ac.kw.inspectflow.FormDocument.*;

final class WordFormWriter {
    private static final String REL="http://schemas.openxmlformats.org/package/2006/relationships";
    private static final String OFFICE="http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    private final StringBuilder xml=new StringBuilder();
    private final StringBuilder rels=new StringBuilder("<Relationships xmlns=\""+REL+"\">");
    private int imageId;
    static void write(FormDocument doc, File file) throws IOException {
        new WordFormWriter().save(doc,file);
    }

    private void save(FormDocument doc, File file) throws IOException {
        try(var zip=new ZipOutputStream(new FileOutputStream(file))) {
            part(zip,"[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                    +"<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                    +"<Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"jpg\" ContentType=\"image/jpeg\"/>"
                    +"<Default Extension=\"png\" ContentType=\"image/png\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>");
            part(zip,"_rels/.rels","<Relationships xmlns=\""+REL+"\"><Relationship Id=\"rDoc\" Type=\""+OFFICE+"officeDocument\" Target=\"word/document.xml\"/></Relationships>");
            xml.append("<w:document xmlns:w=\"").append(DocxTemplate.W).append("\"><w:body>");
            boolean pageBreak=false;
            for(Block block:doc.blocks) {
                if(block==Break.PAGE) {pageBreak=true; continue;}
                if(pageBreak && !(block instanceof Text)) xml.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
                if(block instanceof Text text) paragraph(text.value(),text.style(),pageBreak);
                else if(block instanceof Table table) table(table);
                else if(block instanceof Picture pic) {
                    String key="pic"+(++imageId),path="media/"+key+"."+pic.extension();
                    rels.append("<Relationship Id=\"").append(key).append("\" Type=\"").append(OFFICE).append("image\" Target=\"").append(path).append("\"/>");
                    xml.append(DocxImages.drawing(key,imageId,pic.width()*9525,pic.height()*9525));
                    zip.putNextEntry(new ZipEntry("word/"+path));zip.write(pic.bytes());zip.closeEntry();
                }
                pageBreak=false;
            }
            Paper p=doc.paper;
            xml.append("<w:sectPr><w:pgSz w:w=\"").append(twips(p.width())).append("\" w:h=\"").append(twips(p.height())).append("\"/>")
                .append("<w:pgMar w:top=\"").append(twips(p.top())).append("\" w:bottom=\"").append(twips(p.bottom())).append("\" w:left=\"").append(twips(p.left())).append("\" w:right=\"").append(twips(p.right())).append("\"/></w:sectPr></w:body></w:document>");
            part(zip,"word/document.xml",xml.toString());
            part(zip,"word/_rels/document.xml.rels",rels.append("</Relationships>").toString());
        }
    }
    private static void part(ZipOutputStream zip,String name,String value) throws IOException {
        zip.putNextEntry(new ZipEntry(name));zip.write(value.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
    }
    private void paragraph(String text,String style,boolean pageBreak) {
        xml.append("<w:p><w:pPr>");
        if(pageBreak)xml.append("<w:pageBreakBefore/>");
        xml.append("<w:spacing w:before=\"").append(twips(size(style,"margin-top",0))).append("\" w:after=\"").append(twips(size(style,"margin-bottom",1))).append("\"/>")
            .append("<w:jc w:val=\"").append(property(style,"text-align","left")).append("\"/></w:pPr><w:r><w:rPr><w:rFonts w:ascii=\"맑은 고딕\" w:eastAsia=\"맑은 고딕\"/>");
        if(style.contains("font-weight:bold"))xml.append("<w:b/>");
        xml.append("<w:sz w:val=\"").append(Math.round(2*size(style,"font-size",10))).append("\"/></w:rPr><w:t xml:space=\"preserve\">");
        xml.append(HangulPage.escape(text).replace("\r\n","\n").replace("\r","\n").replace("\n","</w:t><w:br/><w:t xml:space=\"preserve\">").replace("\t","</w:t><w:tab/><w:t xml:space=\"preserve\">"));
        xml.append("</w:t></w:r></w:p>");
    }
    private void table(Table table) {
        double[] edges=table.edges(), heights=table.rowHeights();
        xml.append("<w:tbl><w:tblPr><w:tblW w:type=\"dxa\" w:w=\"").append(twips(table.width())).append("\"/><w:tblBorders>");
        for(String side:new String[]{"top","left","bottom","right","insideH","insideV"})
            xml.append("<w:").append(side).append(" w:val=\"single\" w:sz=\"4\" w:color=\"333333\"/>");
        xml.append("</w:tblBorders><w:tblLayout w:type=\"fixed\"/><w:tblCellMar><w:left w:w=\"30\" w:type=\"dxa\"/><w:right w:w=\"30\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>");
        for(int c=0;c<table.columns();c++)xml.append("<w:gridCol w:w=\"").append(twips(edges[c+1]-edges[c])).append("\"/>");
        xml.append("</w:tblGrid>");
        HangulPage.Box[] active=new HangulPage.Box[table.columns()];
        int[] endRow=new int[active.length];
        for(int y=0;y<table.rows().size();y++) {
            var row=table.rows().get(y);
            for(var cell:row) {active[cell.column()]=cell;endRow[cell.column()]=y+cell.down();}
            xml.append("<w:tr><w:trPr><w:trHeight w:hRule=\"atLeast\" w:val=\"").append(twips(heights[y])).append("\"/></w:trPr>");
            for(int c=0;c<active.length;) {
                var cell=endRow[c]>y?active[c]:null;
                int span=cell==null?1:cell.across();
                boolean continuation=cell!=null && y>endRow[c]-cell.down();
                String css=cell==null?"":cell.style();
                xml.append("<w:tc><w:tcPr><w:tcW w:type=\"dxa\" w:w=\"").append(twips(edges[c+span]-edges[c])).append("\"/>");
                if(span>1)xml.append("<w:gridSpan w:val=\"").append(span).append("\"/>");
                if(cell!=null && cell.down()>1)xml.append(continuation?"<w:vMerge/>":"<w:vMerge w:val=\"restart\"/>");
                String fill=property(css,"background-color","");
                if(!fill.isEmpty())xml.append("<w:shd w:val=\"clear\" w:fill=\"").append(fill.substring(1)).append("\"/>");
                xml.append("<w:vAlign w:val=\"center\"/></w:tcPr>");
                paragraph(cell==null||continuation?"":cell.text(),css,false);
                xml.append("</w:tc>");c+=span;
            }
            xml.append("</w:tr>");
        }
        xml.append("</w:tbl>");
    }
}
