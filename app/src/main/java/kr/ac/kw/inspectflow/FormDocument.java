package kr.ac.kw.inspectflow;

import android.graphics.BitmapFactory;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Printable body in source order. All geometric dimensions are 96 dpi pixels. */
final class FormDocument {
    interface Block {}
    record Text(String value, String style) implements Block {}
    record Picture(byte[] bytes, String extension, int width, int height) implements Block {}
    record Paper(int width, int left, int right, int height, int top, int bottom) implements Block {
        int inside() { return width-left-right; }
    }
    enum Break implements Block { PAGE }
    record Table(List<List<HangulPage.Box>> rows, double[] edges) implements Block {
        int columns() { return edges.length-1; }
        double width() { return edges[columns()]; }
        double[] rowHeights() {
            double[] heights = new double[rows.size()];
            Arrays.fill(heights, 15);
            for (int i=0; i<rows.size(); i++) for (var c : rows.get(i)) {
                if (c.down()==1) heights[i] = Math.max(heights[i], c.height());
            }
            for (int i=0; i<rows.size(); i++) for (var c : rows.get(i)) {
                int end = Math.min(rows.size(), i+c.down());
                double current = 0;
                for (int r=i; r<end; r++) current += heights[r];
                if (current < c.height()) heights[end-1] += c.height()-current;
            }
            return heights;
        }
    }

    final List<Block> blocks = new ArrayList<>();
    Paper paper = new Paper(794,48,48,1123,48,48);
    void setPaper(int width,int left,int right,double height,double top,double bottom) {
        int h=height>=240 && height<=3600 ? (int)Math.round(height) : 1123;
        boolean valid=top>=0 && bottom>=0 && top+bottom<h*.8;
        Paper next=new Paper(width,left,right,h,valid?(int)Math.round(top):48,valid?(int)Math.round(bottom):48);
        if (blocks.isEmpty() || (blocks.size()==1 && blocks.get(0) instanceof Text)) paper=next;
    }
    void pageBreak() {
        if (!blocks.isEmpty() && blocks.get(blocks.size()-1)!=Break.PAGE) blocks.add(Break.PAGE);
    }
    void addPicture(byte[] bytes,String extension,int width) {
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);
        if(opts.outWidth>0 && opts.outHeight>0) {
            double scale=Math.min((double)Math.min(width,paper.inside())/opts.outWidth,
                    (double)(paper.height()-paper.top()-paper.bottom()-24)/opts.outHeight);
            blocks.add(new Picture(bytes,extension,Math.max(1,(int)(opts.outWidth*scale)),Math.max(1,(int)(opts.outHeight*scale))));
        }
    }
    void appendPhotos(List<File> photos) throws IOException {
        if (photos.isEmpty()) return;
        pageBreak();
        blocks.add(new Text("첨부 사진","font-weight:bold;font-size:14pt;"));
        for (File photo : photos) addPicture(Files.readAllBytes(photo.toPath()),"jpg",480);
    }

    static String property(String style,String name,String fallback) {
        String search=name+":";
        int start=style.indexOf(search);
        if(start<0) return fallback;
        start+=search.length();
        int end=style.indexOf(';',start);
        return style.substring(start,end<0?style.length():end).trim();
    }
    static double size(String style,String name,double fallback) {
        String s=property(style,name,"");
        try { return Double.parseDouble(s.replace("pt","").replace("px","")); }
        catch(NumberFormatException e) { return fallback; }
    }
    static int twips(double px) { return (int)Math.round(px*15); }
    static int units(double px) { return (int)Math.round(px*75); }
}
