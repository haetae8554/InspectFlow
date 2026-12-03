package kr.ac.kw.inspectflow;

import android.net.Uri;
import androidx.core.content.FileProvider;

public final class ReportFileProvider extends FileProvider {
    @Override public String getType(Uri uri) {
        String type = super.getType(uri);
        String name = uri.getLastPathSegment();
        if (name != null) {
            TemplateFormat format = TemplateFormat.stored(name);
            if (format == TemplateFormat.HWP || format == TemplateFormat.HWPX) return format.mime;
        }
        return type;
    }
}
