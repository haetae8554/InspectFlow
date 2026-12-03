package kr.ac.kw.inspectflow;

import android.content.Context;
import android.net.Uri;
import android.webkit.*;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Only app-generated anchors can invoke a native cell editor. Imported text is always escaped. */
final class PaperView extends WebView {
    private final Map<String,String> shown=new HashMap<>();
    private boolean ready;
    PaperView(Context context, Consumer<String> edit, Runnable loaded) {
        super(context);
        var s=getSettings();
        s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setBlockNetworkLoads(true);
        s.setUseWideViewPort(true);s.setLoadWithOverviewMode(true);s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);s.setTextZoom(100);
        s.setJavaScriptEnabled(edit!=null);
        setBackgroundColor(android.graphics.Color.WHITE);
        setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest request){
                Uri uri=request.getUrl();
                if(edit!=null && request.isForMainFrame() && "inspectflow".equals(uri.getScheme()) && "cell".equals(uri.getHost())){
                    String key=uri.getLastPathSegment();
                    if(key!=null && key.matches("[0-9]+:[0-9]+:[0-9]+"))edit.accept(key);
                }
                return true;
            }
            @Override public void onPageFinished(WebView view,String url){
                ready=true;
                if(loaded!=null)loaded.run();
            }
        });
    }
    void show(HangulPage.Document doc){
        ready=false;shown.clear();
        loadDataWithBaseURL("https://inspectflow.invalid/",doc.html(),"text/html","UTF-8",null);
    }
    void values(Map<String,HangulPage.Input> values){
        if(!ready)return;
        JSONObject changes=new JSONObject();
        try{
            for(var entry:values.entrySet()){
                String value=entry.getValue().value();
                if(!value.equals(shown.put(entry.getKey(),value)))changes.put(entry.getKey(),value);
            }
        }catch(org.json.JSONException e){throw new IllegalStateException(e);}
        if(changes.length()>0)evaluateJavascript("(function(v){Object.keys(v).forEach(function(k){var a=document.getElementById('c'+k);if(a)a.textContent=v[k]})})("+changes+")",null);
    }
}
