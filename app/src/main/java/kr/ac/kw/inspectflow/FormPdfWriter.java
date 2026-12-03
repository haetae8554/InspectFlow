package kr.ac.kw.inspectflow;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import static kr.ac.kw.inspectflow.FormDocument.*;

final class FormPdfWriter {
    private record Cell(int row, HangulPage.Box box, StaticLayout text) {}
    private final PdfDocument pdf;
    private final Paper paper;
    private PdfDocument.Page page;
    private int pageNumber;
    private float y;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    private FormPdfWriter(PdfDocument pdf,Paper paper) {this.pdf=pdf;this.paper=paper;}
    static void write(FormDocument doc,File file) throws IOException {
        PdfDocument pdf = new PdfDocument();
        try(FileOutputStream out=new FileOutputStream(file)) {
            FormPdfWriter writer=new FormPdfWriter(pdf,doc.paper);
            try {
                writer.newPage();
                for(Block block:doc.blocks) {
                    if(block==Break.PAGE) { if(writer.y>0)writer.newPage(); }
                    else if(block instanceof Text text) writer.paragraph(text);
                    else if(block instanceof Table table) writer.table(table);
                    else if(block instanceof Picture pic) writer.picture(pic);
                }
            } finally {writer.finishPage();}
            pdf.writeTo(out);
        } finally { pdf.close(); }
    }
    private void finishPage() {if(page!=null){pdf.finishPage(page);page=null;}}
    private void newPage() {
        finishPage();
        page=pdf.startPage(new PdfDocument.PageInfo.Builder(Math.round(paper.width()*.75f),Math.round(paper.height()*.75f),++pageNumber).create());
        page.getCanvas().drawColor(Color.WHITE);
        page.getCanvas().scale(.75f,.75f);page.getCanvas().translate(paper.left(),paper.top());y=0;
    }
    private float height() {return paper.height()-paper.top()-paper.bottom();}
    private StaticLayout layout(String value,String css,float width) {
        TextPaint font=new TextPaint(Paint.ANTI_ALIAS_FLAG);
        font.setColor(Color.BLACK);font.setTextSize((float)(size(css,"font-size",10)*4/3));
        font.setTypeface(css.contains("font-weight:bold")?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
        Layout.Alignment alignment=switch(property(css,"text-align","left")){
            case "center" -> Layout.Alignment.ALIGN_CENTER;
            case "right" -> Layout.Alignment.ALIGN_OPPOSITE;
            default -> Layout.Alignment.ALIGN_NORMAL;
        };
        return StaticLayout.Builder.obtain(value,0,value.length(),font,Math.max(1,(int)width))
                .setAlignment(alignment).setIncludePad(false).build();
    }
    private void paragraph(Text text) {
        var layout=layout(text.value(),text.style(),paper.inside());
        y+=(float)size(text.style(),"margin-top",0);
        int i=0;
        while(i<layout.getLineCount()) {
            int top=layout.getLineTop(i),end=i;
            while(end<layout.getLineCount() && layout.getLineBottom(end)-top<=height()-y)end++;
            if(end==i && y>0){newPage();continue;}
            if(end==i)end++;
            int h=layout.getLineBottom(end-1)-top;
            Canvas canvas=page.getCanvas();canvas.save();
            canvas.clipRect(0,y,paper.inside(),y+h);canvas.translate(0,y-top);layout.draw(canvas);canvas.restore();
            y+=h;i=end;
            if(i<layout.getLineCount())newPage();
        }
        y+=(float)size(text.style(),"margin-bottom",3);
    }
    private void table(Table table) {
        float scale=(float)Math.min(1,paper.inside()/table.width());
        double[] edges=table.edges(), heights=table.rowHeights();
        List<Cell> cells=new ArrayList<>();
        for(int r=0;r<table.rows().size();r++) for(var box:table.rows().get(r)) {
            float w=(float)(edges[box.column()+box.across()]-edges[box.column()]);
            var text=layout(box.text(),box.style(),Math.max(1,w-4));
            cells.add(new Cell(r,box,text));
            if(box.down()==1)heights[r]=Math.max(heights[r],text.getHeight()+2);
        }
        for(var c:cells) if(c.box().down()>1) {
            int last=c.row()+c.box().down();
            double h=0;for(int i=c.row();i<last;i++)h+=heights[i];
            heights[last-1]+=Math.max(0,c.text().getHeight()+2-h);
        }
        float[] rowY=new float[heights.length+1];
        for(int i=0;i<heights.length;i++)rowY[i+1]=rowY[i]+(float)heights[i];
        float total=rowY[heights.length],start=0;
        if(y>0 && total*scale<=height() && y+total*scale>height())newPage();
        while(start<total) {
            float available=(height()-y)/scale;
            float end=start;
            for(float edge:rowY)if(edge>start && edge<=start+available)end=edge;
            if(end==start && y>0){newPage();continue;}
            if(end==start)end=Math.min(total,start+available);
            Canvas canvas=page.getCanvas();canvas.save();canvas.translate(0,y);canvas.scale(scale,scale);
            canvas.clipRect(0,0,(float)table.width()+1,end-start);canvas.translate(0,-start);
            for(var cell:cells) {
                var b=cell.box();float t=rowY[cell.row()],bottom=rowY[cell.row()+b.down()];
                if(bottom<=start || t>=end)continue;
                float left=(float)edges[b.column()],right=(float)edges[b.column()+b.across()];
                String fill=property(b.style(),"background-color","");
                if(!fill.isEmpty()) {
                    paint.setStyle(Paint.Style.FILL);paint.setColor(Color.parseColor(fill));canvas.drawRect(left,t,right,bottom,paint);
                }
                paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(.8f);paint.setColor(0xff333333);
                canvas.drawRect(left+.4f,t+.4f,right-.4f,bottom-.4f,paint);
                canvas.save();canvas.clipRect(left+1,t,right-1,bottom);
                canvas.translate(left+2,t+Math.max(1,(bottom-t-cell.text().getHeight())/2));
                cell.text().draw(canvas);canvas.restore();
            }
            canvas.restore();y+=(end-start)*scale;start=end;
            if(start<total)newPage();
        }
        y+=4;
    }
    private void picture(Picture pic)throws IOException {
        if(y>0 && y+pic.height()>height())newPage();
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(pic.bytes(),0,pic.bytes().length,options);
        int sample=1;
        while(Math.max(options.outWidth,options.outHeight)/(double)sample>Math.max(2048,2*Math.max(pic.width(),pic.height())))sample*=2;
        options.inSampleSize=sample;options.inJustDecodeBounds=false;
        Bitmap bitmap=BitmapFactory.decodeByteArray(pic.bytes(),0,pic.bytes().length,options);
        if(bitmap==null)throw new IOException("문서 그림을 읽을 수 없습니다.");
        try {
            paint.setStyle(Paint.Style.FILL);paint.setColor(Color.WHITE);
            page.getCanvas().drawBitmap(bitmap,null,new RectF(0,y,pic.width(),y+pic.height()),paint);
            y+=pic.height()+4;
        } finally {bitmap.recycle();}
    }
}
