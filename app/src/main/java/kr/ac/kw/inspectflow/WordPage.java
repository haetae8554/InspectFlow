package kr.ac.kw.inspectflow;

import org.w3c.dom.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import static kr.ac.kw.inspectflow.DocxTemplate.*;

final class WordPage {
    private final ZipFile zip;
    private final HangulPage page;
    private final Map<String,String> images = new HashMap<>();

    private WordPage(ZipFile zip, HangulPage page) throws IOException {
        this.zip=zip; this.page=page;
        if(zip.getEntry(RELATIONSHIPS)!=null){
            NodeList list=readXml(zip,RELATIONSHIPS).getElementsByTagNameNS(REL,"Relationship");
            for(int i=0;i<list.getLength();i++){
                Element item=(Element)list.item(i);
                String path=item.getAttribute("Target");
                if(path.matches("media/[A-Za-z0-9_. -]+") && !"External".equals(item.getAttribute("TargetMode")))
                    images.put(item.getAttribute("Id"),"word/"+path);
            }
        }
    }

    static void render(ZipFile zip,Document doc,Preview preview,HangulPage page) throws IOException {
        WordPage reader=new WordPage(zip,page);
        Element body=first(doc.getDocumentElement(),"body"), section=first(body,"sectPr");
        Element size=first(section,"pgSz"), margin=first(section,"pgMar");
        page.paper(num(size,"w",11906)/15,num(margin,"left",900)/15,num(margin,"right",900)/15,
                num(size,"h",16838)/15,num(margin,"top",720)/15,num(margin,"bottom",720)/15);
        int index=0;
        for(Node n=body.getFirstChild();n!=null;n=n.getNextSibling()){
            if(!(n instanceof Element e) || !W.equals(e.getNamespaceURI()))continue;
            if("p".equals(e.getLocalName())){
                if(first(first(e,"pPr"),"pageBreakBefore")!=null)page.pageBreak();
                page.paragraph(text(e),css(e,null));
                reader.pictures(e);
            } else if("tbl".equals(e.getLocalName()) && children(e,"tr").stream().anyMatch(r->!children(r,"tc").isEmpty())){
                reader.table(e,preview.tables().get(index++));
            }
        }
    }
    private void table(Element table,Table parsed){
        List<Element> cols=children(first(table,"tblGrid"),"gridCol");
        double[] widths=new double[cols.size()];
        for(int i=0;i<widths.length;i++)widths[i]=num(cols.get(i),"w",0)/15;
        List<List<HangulPage.Box>> rows=new ArrayList<>();
        List<Element> trs=children(table,"tr");
        int y=0;
        for (Element tr:trs){
            List<Element> cells=children(tr,"tc");
            if(cells.isEmpty())continue;
            List<HangulPage.Box> row=new ArrayList<>();
            double height=num(first(first(tr,"trPr"),"trHeight"),"val",0)/15;
            for(int k=0;k<cells.size();k++){
                Cell c=parsed.rows().get(y).get(k);
                if(c.continued())continue;
                Element tc=cells.get(k), props=first(tc,"tcPr"), para=first(tc,"p");
                int down=1;
                if(first(props,"vMerge")!=null){
                    for(int t=y+1;t<parsed.rows().size();t++){
                        boolean continues=parsed.rows().get(t).stream().anyMatch(v->v.continued() && v.column()==c.column() && v.span()==c.span());
                        if(!continues)break;
                        down++;
                    }
                }
                row.add(new HangulPage.Box(c.column(),c.span(),down,c.key(),c.text(),
                        num(first(props,"tcW"),"w",0)/15,down==1?height:0,css(para,props)));
            }
            rows.add(row);y++;
        }
        page.table(rows,widths);
    }
    private static String attr(Element e,String key){return e==null?"":e.getAttributeNS(W,key);}
    private static double num(Element e,String key,double fallback){
        try{return Integer.parseInt(attr(e,key));}catch(NumberFormatException ignored){return fallback;}
    }
    private static String css(Element p,Element cell){
        Element para=first(p,"pPr"), r=first(first(p,"r"),"rPr"), b=first(r,"b");
        String align=attr(first(para,"jc"),"val");
        String css=HangulPage.style(align,num(first(r,"sz"),"val",0)/2,b!=null && !Arrays.asList("0","false","off").contains(attr(b,"val")),attr(first(cell,"shd"),"fill"));
        Element border=first(cell,"tcBorders");
        for(String side:new String[]{"left","right","top","bottom"}){
            Element edge=first(border,side);
            if(edge!=null)css+=HangulPage.border(side,attr(edge,"val"),num(edge,"sz",6)/6,attr(edge,"color"));
        }
        Element spacing=first(para,"spacing");
        if(spacing!=null)css+="margin-top:"+num(spacing,"before",0)/15+"px;margin-bottom:"+num(spacing,"after",0)/15+"px;";
        return css;
    }
    private void pictures(Element para)throws IOException{
        NodeList shapes=para.getElementsByTagNameNS(WP,"inline");
        for(int i=0;i<shapes.getLength();i++){
            Element shape=(Element)shapes.item(i);
            NodeList blips=shape.getElementsByTagNameNS("http://schemas.openxmlformats.org/drawingml/2006/main","blip");
            if(blips.getLength()==0)continue;
            String path=images.get(((Element)blips.item(0)).getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships","embed"));
            if(path==null || !path.toLowerCase(Locale.ROOT).matches(".*\\.(png|jpeg|jpg)"))continue;
            ZipEntry entry=zip.getEntry(path);
            if(entry==null || entry.getSize()<0 || entry.getSize()>4*1024*1024)continue;
            NodeList ext=shape.getElementsByTagNameNS(WP,"extent");
            int width=320;
            if(ext.getLength()>0) try{width=(int)Math.max(1,Math.min(1500,Long.parseLong(((Element)ext.item(0)).getAttribute("cx"))/9525));}catch(NumberFormatException ignored){}
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream in=zip.getInputStream(entry)){AppFiles.copy(in,bytes,4*1024*1024);}
            page.pictureBytes(bytes.toByteArray(),path.toLowerCase(Locale.ROOT).endsWith(".png")?"png":"jpg",width);
        }
    }
}
