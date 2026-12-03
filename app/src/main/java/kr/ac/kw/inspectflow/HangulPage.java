package kr.ac.kw.inspectflow;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Fixed paper coordinates shared by document viewing and cell entry. Dimensions are CSS pixels. */
final class HangulPage {
    record Document(TemplateFormat format, String html) {}
    record Box(int column, int across, int down, String key, String text, double width, double height, String style) {}
    record Input(String name, String value) {}
    private final StringBuilder body = new StringBuilder();
    private final Map<String,Input> inputs;
    private FormDocument form;
    private int paper = 794, left = 48, right = 48;

    private HangulPage(Map<String,Input> inputs) { this.inputs = inputs; }

    static Document read(File file) throws IOException { return read(file, Collections.emptyMap()); }

    static Document read(File file, Map<String,Input> inputs) throws IOException {
        HangulPage page = new HangulPage(inputs);
        TemplateFormat format = page.readBody(file);
        if (page.body.length() == 0) page.paragraph("표시할 본문이 없습니다.");
        String start = "<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width="
                + page.paper + ",user-scalable=yes\"><style>";
        return new Document(format, start + """
                *{box-sizing:border-box}html,body{margin:0;color:#161616;background:white;-webkit-text-size-adjust:none}
                body{font:10pt/1.18 sans-serif}main{padding-top:18px;padding-bottom:32px}
                p{margin:0 0 3px;white-space:pre-wrap;overflow-wrap:break-word}table{border-collapse:collapse;table-layout:fixed;margin:0 0 4px}
                td{border:1px solid #333;padding:1px 2px;white-space:pre-wrap;overflow-wrap:break-word;vertical-align:middle}
                a.cell{color:inherit;text-decoration:none;display:flex;align-items:center;justify-content:inherit;min-height:1em;height:100%;
                white-space:pre-wrap;cursor:pointer}td.entry{position:relative}td.entry a:after{content:'';position:absolute;inset:0}
                a:focus{outline:2px solid #862239}td.entry:focus-within{background:#faecef}
                img{max-width:100%}
                </style></head>
                """ + "<body><main style=\"width:" + page.paper + "px;padding-left:" + page.left + "px;padding-right:"
                + page.right + "px\">" + page.body + "</main></body></html>");
    }

    private TemplateFormat readBody(File file) throws IOException {
        TemplateFormat format = TemplateFormat.detect(file);
        switch (format) {
            case HWPX -> HwpxTemplate.readPage(file, this);
            case HWP -> HwpTemplate.readPage(file, this);
            case DOCX -> DocxTemplate.readPage(file, this);
        }
        return format;
    }

    static FormDocument forExport(File filled) throws IOException {
        HangulPage reader = new HangulPage(Collections.emptyMap());
        reader.form = new FormDocument();
        reader.readBody(filled);
        return reader.form;
    }

    void paper(double width, double l, double r, double height, double top, double bottom) {
        if (width >= 250 && width <= 2400 && l >= 0 && r >= 0 && l+r < width*.8) {
            paper=(int)Math.round(width); left=(int)Math.round(l); right=(int)Math.round(r);
            if (form != null) form.setPaper(paper, left, right, height, top, bottom);
        }
    }

    void pageBreak() {
        if (form != null) { form.pageBreak(); return; }
        if(body.length()>0)body.append("<div style=\"height:22px;border-top:1px solid #ddd;margin-top:16px\"></div>");
    }
    static String border(String edge,String type,double px,String color){
        String line=switch(type.toLowerCase(Locale.ROOT)){
            case "none","nil" -> "none";
            case "dot","dotted","circledot" -> "dotted";
            case "dash","longdash","dashed","dashdot","dashdotdot" -> "dashed";
            case "double","doubleslim" -> "double";
            default -> "solid";
        };
        String safe=color.matches("#?[0-9A-Fa-f]{6}")?"#"+color.replace("#",""):"#333";
        return "border-"+edge+":"+Math.max(.5,Math.min(px,12))+"px "+line+" "+safe+";";
    }
    void paragraph(String value) { paragraph(value,""); }
    void paragraph(String value,String css) {
        if (form != null) { if (!value.isEmpty()) form.blocks.add(new FormDocument.Text(value, css)); return; }
        if (!value.isEmpty()) body.append("<p style=\"").append(css).append("\">").append(escape(value)).append("</p>");
    }
    private long embeddedBytes;
    void pictureBytes(byte[] bytes,String extension,int width) {
        if(bytes==null || bytes.length>4*1024*1024 || embeddedBytes+bytes.length>12*1024*1024)return;
        embeddedBytes+=bytes.length;
        int displayWidth=width>0?Math.min(width,1500):320;
        if(form!=null) {form.addPicture(bytes,"png".equalsIgnoreCase(extension)?"png":"jpg",displayWidth);return;}
        image("data:image/"+("png".equalsIgnoreCase(extension)?"png":"jpeg")+";base64,"+
                java.util.Base64.getEncoder().encodeToString(bytes),displayWidth);
    }

    private void image(String safeData, int width) {
        body.append("<img style=\"width:").append(width).append("px\" src=\"").append(safeData).append("\" alt=\"문서 그림\">");
    }

    static String style(String align,double pt,boolean bold,String fill) {
        String css = switch (align.toLowerCase(Locale.ROOT)) {
            case "center" -> "text-align:center;justify-content:center;";
            case "right","end" -> "text-align:right;justify-content:flex-end;";
            default -> "text-align:left;justify-content:flex-start;";
        };
        if (pt >= 4 && pt <= 144) css += "font-size:" + pt + "pt;";
        if (bold) css += "font-weight:bold;";
        if (fill.matches("#?[0-9A-Fa-f]{6}")) css += "background-color:#"+fill.replace("#","")+";";
        return css;
    }

    void table(List<List<Box>> rows, double[] grid) {
        if (rows.isEmpty()) return;
        int cols=0;
        for (List<Box> row:rows) for (Box c:row) cols=Math.max(cols,c.column()+c.across());
        if (cols==0) return;
        double[] edges = columnEdges(rows, grid, cols, paper-left-right);
        double total = edges[cols];
        if (form != null) { form.blocks.add(new FormDocument.Table(rows, edges)); return; }
        body.append("<table style=\"width:").append(Math.min(2400,total)).append("px\"><colgroup>");
        for(int x=0;x<cols;x++)body.append("<col style=\"width:").append(100*(edges[x+1]-edges[x])/total).append("%\">");
        body.append("</colgroup>");
        int[] occupied=new int[cols];
        for(int y=0;y<rows.size();y++) {
            body.append("<tr>"); int x=0;
            for(Box c:rows.get(y)){
                while(x<c.column()){if(occupied[x]<=y)body.append("<td></td>");x++;}
                Input input=inputs.get(c.key());
                body.append(input==null?"<td style=\"":"<td class=\"entry\" style=\"").append(c.style());
                if(c.height()>0)body.append("height:").append(Math.min(c.height(),2000)).append("px;");
                body.append("\" colspan=\"").append(c.across()).append("\" rowspan=\"").append(c.down()).append("\">");
                if(input==null)body.append(escape(c.text()));
                else body.append("<a class=\"cell\" id=\"c").append(c.key()).append("\" href=\"inspectflow://cell/")
                        .append(c.key()).append("\" aria-label=\"").append(escape(input.name())).append("\">")
                        .append(escape(input.value())).append("</a>");
                body.append("</td>");
                for(int end=c.column()+c.across();x<end;x++)occupied[x]=y+c.down();
            }
            body.append("</tr>");
        }
        body.append("</table>");
    }
    private static double[] columnEdges(List<List<Box>> rows, double[] grid, int cols, double available) {
        // Use physical edges from every row. Merged cells can supply an end edge even when no single cell spans that column.
        double[] edges=new double[cols+1];
        if (grid!=null && grid.length>=cols) {
            for(int x=0;x<cols;x++) edges[x+1]=edges[x]+grid[x];
        } else {
            for(int pass=0;pass<cols;pass++){
                boolean changed=false;
                for(List<Box> row:rows) for(Box c:row){
                    int x=c.column(), end=x+c.across();
                    if(c.width()<=0) continue;
                    if((x==0 || edges[x]>0) && edges[end]==0){edges[end]=edges[x]+c.width();changed=true;}
                    else if(x>0 && edges[x]==0 && edges[end]>c.width()){edges[x]=edges[end]-c.width();changed=true;}
                }
                if(!changed)break;
            }
        }
        double total=edges[cols];
        if(total<=0 || !Double.isFinite(total))total=available;
        edges[cols]=total;
        for(int x=1;x<cols;x++) if(edges[x]<=edges[x-1] || edges[x]>=total) {
            int next=x+1;while(next<cols && (edges[next]<=edges[x-1] || edges[next]>=total))next++;
            edges[x]=edges[x-1]+(edges[next]-edges[x-1])/(next-x+1);
        }
        return edges;
    }

    static String escape(String value){return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");}
}
