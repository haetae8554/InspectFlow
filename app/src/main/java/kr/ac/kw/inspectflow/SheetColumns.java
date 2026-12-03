package kr.ac.kw.inspectflow;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recognize recorded values only where the sheet declares a verdict or measurement. */
final class SheetColumns {
    static final String UNUSED_VERDICT = "빈 대상 / 판정";
    private static final Pattern UNIT=Pattern.compile("[\\[（(]\\s*(kV|V|mV|kA|A|mA|kW|MW|W|%|℃|°[cC]|[cC]°)\\s*[\\]）)]",Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER=Pattern.compile("[+−-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)");
    private static final Pattern MARK=Pattern.compile("[○◯〇Oo△×Xx]");
    record Column(String label,String unit,boolean verdict){
        boolean active(){return !label.isEmpty();}
        boolean accepts(String value){return active() && (verdict || !unit.isEmpty()) && (verdict?MARK:NUMBER).matcher(value.trim()).matches();}
    }
    private static final Column NONE=new Column("","",false);
    private static String flat(String text){return text.replaceAll("\\s+","");}
    static Column find(List<List<DocxTemplate.Cell>> above,List<DocxTemplate.Cell> row,int x){
        if(x==0 || row.isEmpty())return NONE;
        String equipment=row.get(0).text().trim(), sub="";
        Matcher horizontal=UNIT.matcher(equipment);
        if(horizontal.find() && flat(equipment).startsWith("온도")){
            String head=above.isEmpty()?"":at(above.get(above.size()-1),x);
            if(flat(head).matches("비고|특이사항|메모"))return new Column("변압기 / 비고","",false);
            return new Column(head+" / 온도",horizontal.group(1),false);
        }
        for(int y=above.size()-1;y>=0;y--){
            String text=at(above.get(y),x), compact=flat(text);
            if(compact.isEmpty() || NUMBER.matcher(compact).matches() || MARK.matcher(compact).matches())continue;
            if(DocxTemplate.gradeHeader(compact) && above.get(y).stream().filter(c->DocxTemplate.gradeHeader(flat(c.text()))).count()>=2)
                return new Column(equipment+" / "+compact,"",true);
            if(compact.matches("판정|점검결과")){
                var prev=row.get(row.size()-1);
                String target=flat(at(above.get(y),prev.column())).matches("대상|점검대상")?prev.text().trim():equipment;
                return new Column(target.isEmpty()?UNUSED_VERDICT:target+" / 판정","",true);
            }
            if(compact.matches("(?i)([ABCRST][-–][ABCRST]|[ABCRST])")){sub=text;continue;}
            Matcher m=UNIT.matcher(text);
            if(m.find() && compact.matches(".*(전압|전류|역률|전력|온도|압\\[|압\\().*")){
                String group=text.substring(0,m.start()).trim();
                if(group.equals("압"))group="전압";
                return new Column(equipment+" / "+group+(sub.isEmpty()?"":" "+sub),m.group(1),false);
            }
            break;
        }
        return NONE;
    }
    private static String at(List<DocxTemplate.Cell> row,int x){
        for(var cell:row)if(cell.column()<=x && x<cell.column()+cell.span())return cell.editable()?"":cell.text().trim();
        return "";
    }
}
