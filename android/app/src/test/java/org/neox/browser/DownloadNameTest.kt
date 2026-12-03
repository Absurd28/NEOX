package org.neox.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadNameTest {
    @Test fun names() {
        assertEquals("report.pdf", Downloads.fileName("attachment; filename=\"report.pdf\"", "https://x.org/dl?id=1", null))
        assertEquals("Grüße.txt", Downloads.fileName("attachment; filename*=UTF-8''Gr%C3%BC%C3%9Fe.txt", "https://x.org/a", null))
        assertEquals("paper v2.pdf", Downloads.fileName(null, "https://x.org/files/paper%20v2.pdf?x=1#y", null))
        // no folders and no hidden files
        assertEquals("passwd", Downloads.fileName("attachment; filename=\"../../etc/passwd\"", "https://x.org/", null))
        assertEquals("bashrc", Downloads.fileName("attachment; filename=\".bashrc\"", "https://x.org/", null))
        assertEquals("download", Downloads.fileName(null, "https://x.org/", null))
    }
}
