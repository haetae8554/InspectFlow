package kr.ac.kw.inspectflow;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

final class HwpxTemplate {
    private static final String HP = "http://www.hancom.co.kr/hwpml/2011/paragraph";
    private static final String OPF = "http://www.idpf.org/2007/opf/";
    private final HancomTables<Element> grid = new HancomTables<>();
    private final Map<String, Document> sections = new LinkedHashMap<>();
    private String title = "";
    private final ZipFile zip;
    private final Map<String,String> images = new HashMap<>();
    private final Map<String,Element> fills = new HashMap<>(), chars = new HashMap<>(), paragraphs = new HashMap<>();

    private static Element descendant(Element node,String name) {
        if(node==null)return null;
        return (Element)node.getElementsByTagNameNS("*",name).item(0);
    }
    private static void index(Document doc,String name,Map<String,Element> target){
        var nodes=doc.getElementsByTagNameNS("*",name);
        for(int i=0;i<nodes.getLength();i++){
            Element e=(Element)nodes.item(i);target.put(e.getAttribute("id"),e);
        }
    }
    private static int dimension(Element e,String name){
        try{return Integer.parseInt(e.getAttribute(name));}catch(NullPointerException|NumberFormatException ignored){return 0;}
    }
    private String css(Element p,String fill){
        Element run=descendant(p,"run");
        Element ch=run==null?null:chars.get(run.getAttribute("charPrIDRef"));
        Element align=p==null?null:descendant(paragraphs.get(p.getAttribute("paraPrIDRef")),"align");
        Element brush=descendant(fills.get(fill),"winBrush");
        String color=brush==null?"":brush.getAttribute("faceColor");
        if(color.matches("#[0-9A-Fa-f]{8}"))color=color.substring(3);
        String borders="";
        Element def=fills.get(fill);
        if(def!=null)for(String side:new String[]{"left","right","top","bottom"}){
            Element edge=descendant(def,side+"Border");
            if(edge==null)continue;
            double width=1;
            try{width=Double.parseDouble(edge.getAttribute("width").replace("mm",""))*96/25.4;}catch(NumberFormatException ignored){}
            String c=edge.getAttribute("color");
            if(c.matches("#[0-9a-fA-F]{8}"))c=c.substring(3);
            borders+=HangulPage.border(side,edge.getAttribute("type"),width,c);
        }
        return borders+HangulPage.style(align==null?"":align.getAttribute("horizontal"),dimension(ch,"height")/100.0,descendant(ch,"bold")!=null,color);
    }

    private HwpxTemplate(ZipFile zip, HangulPage page) throws IOException {
        this.zip = zip;
        DocxTemplate.checkArchive(zip);
        if (page == null && zip.getEntry("META-INF/documentsignatures.xml") != null)
            throw new IOException("서명이 없는 편집용 HWPX 사본을 선택하세요.");
        if(page!=null && zip.getEntry("Contents/header.xml")!=null){
            Document header=DocxTemplate.readXml(zip,"Contents/header.xml");
            index(header,"borderFill",fills);index(header,"paraPr",paragraphs);index(header,"charPr",chars);
        }
        Document content = DocxTemplate.readXml(zip, "Contents/content.hpf");
        Map<String, String> paths = new HashMap<>();
        var items = content.getElementsByTagNameNS(OPF, "item");
        for (int i = 0; i < items.getLength(); i++) {
            Element item = (Element) items.item(i);
            String path = item.getAttribute("href");
            if (page != null && path.matches("(?i)(?:\\.\\./)?BinData/[A-Za-z0-9_. -]+\\.(?:jpg|jpeg|png)"))
                images.put(item.getAttribute("id"),path.startsWith("../")?path.substring(3):path);
            if (path.matches("section[0-9]+\\.xml")) path = "Contents/" + path;
            if (path.matches("Contents/section[0-9]+\\.xml")) paths.put(item.getAttribute("id"), path);
        }
        var refs = content.getElementsByTagNameNS(OPF, "itemref");
        long total = 0;
        for (int i = 0; i < refs.getLength(); i++) {
            String path = paths.get(((Element) refs.item(i)).getAttribute("idref"));
            if (path == null) continue;
            ZipEntry entry = zip.getEntry(path);
            if (entry == null || sections.containsKey(path)) throw new IOException("한글 문서의 본문 순서를 확인할 수 없습니다.");
            if ((total += entry.getSize()) > 12L * 1024 * 1024) throw new IOException("본문이 너무 큰 한글 양식입니다.");
            Document section = DocxTemplate.readXml(zip, path);
            sections.put(path, section);
            inspect(section, page);
        }
        if (sections.isEmpty()) throw new IOException("한글 HWPX 본문을 찾을 수 없습니다.");
    }

    static DocxTemplate.Preview read(File file) throws IOException {
        try (ZipFile zip = new ZipFile(file)) {
            HwpxTemplate template = new HwpxTemplate(zip, null);
            return new DocxTemplate.Preview(template.title, template.grid.tables);
        }
    }

    static void readPage(File file, HangulPage page) throws IOException {
        try (ZipFile zip = new ZipFile(file)) { new HwpxTemplate(zip, page); }
    }

    private void inspect(Document document, HangulPage page) throws IOException {
        if(page!=null){
            Element size=descendant(document.getDocumentElement(),"pagePr"),margin=descendant(size,"margin");
            page.paper(dimension(size,"width")/75.0,dimension(margin,"left")/75.0,dimension(margin,"right")/75.0,
                    dimension(size,"height")/75.0,dimension(margin,"top")/75.0,dimension(margin,"bottom")/75.0);
        }
        String heading = "";
        for (Element p : children(document.getDocumentElement(), "p")) {
            if(page!=null && "1".equals(p.getAttribute("pageBreak")))page.pageBreak();
            StringBuilder text = new StringBuilder();
            for (Element run : children(p, "run")) {
                for (Node n = run.getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (!(n instanceof Element e) || !HP.equals(e.getNamespaceURI())) continue;
                    if ("t".equals(e.getLocalName())) text.append(runText(e));
                    if (page != null && "pic".equals(e.getLocalName())) {
                        page.paragraph(text.toString().trim(),css(p,""));
                        text.setLength(0);
                        picture(e,page);
                    }
                    if ("tbl".equals(e.getLocalName())) {
                        String line = text.toString().trim();
                        if (page != null) page.paragraph(line,css(p,""));
                        inspectTable(e, line.isEmpty() ? heading : line, page);
                        text.setLength(0);
                        heading = "";
                    }
                }
            }
            String line = text.toString().trim();
            if (!line.isEmpty()) {
                if (page != null) page.paragraph(line,css(p,""));
                heading = line.substring(0, Math.min(90, line.length()));
                if (title.isEmpty()) title = heading;
            }
        }
    }

    private void picture(Element picture, HangulPage page) throws IOException {
        Element image=descendant(picture,"img");
        if(image==null)return;
        String path=images.get(image.getAttribute("binaryItemIDRef"));
        if(path==null)return;
        ZipEntry entry=zip.getEntry(path);
        if(entry==null || entry.getSize()<0 || entry.getSize()>4*1024*1024)return;
        try(InputStream in=zip.getInputStream(entry);var bytes=new java.io.ByteArrayOutputStream()) {
            AppFiles.copy(in,bytes,4*1024*1024);
            page.pictureBytes(bytes.toByteArray(),path.substring(path.lastIndexOf('.')+1),dimension(descendant(picture,"sz"),"width")/75);
        }
    }

    private void inspectTable(Element table, String heading, HangulPage page) throws IOException {
        List<List<HancomTables.Slot<Element>>> rows = new ArrayList<>();
        for (Element tr : children(table, "tr")) {
            List<HancomTables.Slot<Element>> row = new ArrayList<>();
            for (Element tc : children(tr, "tc")) {
                Element addr = first(tc, "cellAddr"), span = first(tc, "cellSpan"), list = first(tc, "subList");
                if (number(addr, "rowAddr") != rows.size() || list == null) throw HancomTables.invalidGrid();
                StringBuilder text = new StringBuilder();
                boolean plain = !"1".equals(tc.getAttribute("protect")) && !"true".equals(tc.getAttribute("protect"));
                List<Element> paragraphs = children(list, "p");
                for (Element p : paragraphs) {
                    if (text.length() > 0) text.append('\n');
                    for (Element run : children(p, "run")) {
                        for (Node n = run.getFirstChild(); n != null; n = n.getNextSibling()) {
                            if (!(n instanceof Element e)) continue;
                            if (HP.equals(e.getNamespaceURI()) && "t".equals(e.getLocalName())) {
                                text.append(runText(e));
                                if (e.getElementsByTagName("*").getLength() > 0) plain = false;
                            } else plain = false;
                        }
                    }
                    plain &= only(p, "run", "linesegarray");
                }
                plain &= paragraphs.size() == 1 && only(list, "p", "");
                row.add(new HancomTables.Slot<>(number(addr, "colAddr"), number(span, "colSpan"),
                        number(span, "rowSpan"), text.toString().trim(), plain, list));
            }
            rows.add(row);
        }
        grid.add(heading, rows);
        if (page != null) {
            List<List<HangulPage.Box>> boxes=new ArrayList<>();
            for(var row:rows){
                List<HangulPage.Box> line=new ArrayList<>();
                for(var c:row){
                    Element tc=(Element)c.target().getParentNode(), size=first(tc,"cellSz");
                    String key=(grid.tables.size()-1)+":"+boxes.size()+":"+c.column();
                    line.add(new HangulPage.Box(c.column(),c.width(),c.height(),key,c.text(),dimension(size,"width")/75.0,
                            dimension(size,"height")/75.0,css(first(c.target(),"p"),tc.getAttribute("borderFillIDRef"))));
                }
                boxes.add(line);
            }
            page.table(boxes,null);
        }
    }

    private static String runText(Element text) {
        StringBuilder value = new StringBuilder();
        for (Node n = text.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (HP.equals(n.getNamespaceURI()) && "lineBreak".equals(n.getLocalName())) value.append('\n');
            else if (HP.equals(n.getNamespaceURI()) && "tab".equals(n.getLocalName())) value.append('\t');
            else value.append(n.getTextContent());
        }
        return value.toString();
    }

    private static boolean only(Element parent, String a, String b) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && (!HP.equals(e.getNamespaceURI()) ||
                    !(a.equals(e.getLocalName()) || b.equals(e.getLocalName())))) return false;
        }
        return true;
    }

    private static int number(Element e, String attr) throws IOException {
        try { return Integer.parseInt(e == null ? "" : e.getAttribute(attr)); }
        catch (NumberFormatException ex) { throw HancomTables.invalidGrid(); }
    }

    private static List<Element> children(Element parent, String tag) {
        List<Element> found = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && HP.equals(e.getNamespaceURI()) && tag.equals(e.getLocalName())) found.add(e);
        }
        return found;
    }

    private static Element first(Element parent, String tag) {
        List<Element> found = children(parent, tag);
        return found.isEmpty() ? null : found.get(0);
    }

    private static Element add(Element parent, String tag) {
        Element e = parent.getOwnerDocument().createElementNS(HP, "hp:" + tag);
        parent.appendChild(e);
        return e;
    }

    private static void setText(Element p, String value) {
        Element run = first(p, "run");
        String style = run == null ? "0" : run.getAttribute("charPrIDRef");
        while (p.hasChildNodes()) p.removeChild(p.getFirstChild());
        run = add(p, "run");
        run.setAttribute("charPrIDRef", style.isEmpty() ? "0" : style);
        Element text = add(run, "t");
        String[] lines = value.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) add(text, "lineBreak");
            text.appendChild(p.getOwnerDocument().createTextNode(lines[i]));
        }
    }

    static void write(File original, File output, Map<String, String> values, String note) throws IOException {
        try (ZipFile zip = new ZipFile(original)) {
            HwpxTemplate template = new HwpxTemplate(zip, null);
            java.util.Set<Document> changed = new java.util.HashSet<>();
            for (var value : values.entrySet()) {
                Element list = template.grid.targets.get(value.getKey());
                if (list == null) throw new IOException("한글 표에서 연결한 칸을 찾을 수 없습니다.");
                if (value.getValue().isEmpty() && "-".equals(list.getTextContent().trim())) continue;
                setText(first(list, "p"), value.getValue());
                changed.add(list.getOwnerDocument());
            }
            if (!note.isEmpty()) {
                Document last = null;
                for (Document section : template.sections.values()) last = section;
                Element p = add(last.getDocumentElement(), "p");
                p.setAttribute("id", "0"); p.setAttribute("paraPrIDRef", "0"); p.setAttribute("styleIDRef", "0");
                p.setAttribute("pageBreak", "0"); p.setAttribute("columnBreak", "0"); p.setAttribute("merged", "0");
                setText(p, "특이사항: " + note);
                changed.add(last);
            }
            Map<String, byte[]> replacements = new HashMap<>();
            StringBuilder preview = new StringBuilder();
            for (var section : template.sections.entrySet()) {
                if (changed.contains(section.getValue())) replacements.put(section.getKey(), DocxTemplate.xmlBytes(section.getValue()));
                var texts = section.getValue().getElementsByTagNameNS(HP, "t");
                for (int i = 0; i < texts.getLength() && preview.length() < 4000; i++)
                    preview.append(runText((Element) texts.item(i))).append(' ');
            }
            replacements.put("Preview/PrvText.txt", preview.toString().getBytes(StandardCharsets.UTF_8));
            try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(output))) {
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry originalEntry = entries.nextElement();
                    String path = originalEntry.getName();
                    ZipEntry dest = new ZipEntry(path);
                    byte[] replacement = replacements.get(path);
                    if (originalEntry.getMethod() == ZipEntry.STORED) {
                        dest.setMethod(ZipEntry.STORED);
                        if (replacement == null) { dest.setSize(originalEntry.getSize()); dest.setCrc(originalEntry.getCrc()); }
                        else {
                            CRC32 crc = new CRC32(); crc.update(replacement);
                            dest.setSize(replacement.length); dest.setCrc(crc.getValue());
                        }
                    }
                    out.putNextEntry(dest);
                    if (replacement != null) out.write(replacement);
                    else try (InputStream in = zip.getInputStream(originalEntry)) { AppFiles.copy(in, out, 80L * 1024 * 1024); }
                    out.closeEntry();
                }
            }
        }
    }
}

