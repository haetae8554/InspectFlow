package kr.ac.kw.inspectflow;

import org.junit.Test;
import static org.junit.Assert.*;

public class DocumentAccessTest {
    private static final String OWN = "kr.ac.kw.inspectflow.files";

    @Test public void acceptsDocumentProvidersAcrossUserProfiles() {
        assertTrue(AppFiles.isExternalProvider("content", "com.android.externalstorage.documents", OWN));
        assertTrue(AppFiles.isExternalProvider("content", "10@com.android.externalstorage.documents", OWN));
    }

    @Test public void reservesAppFilesForInternalScreens() {
        assertFalse(AppFiles.isExternalProvider("content", OWN, OWN));
        assertFalse(AppFiles.isExternalProvider("content", "0@" + OWN, OWN));
        assertFalse(AppFiles.isExternalProvider("file", "com.android.externalstorage.documents", OWN));
        assertFalse(AppFiles.isExternalProvider("content", null, OWN));
    }
}
