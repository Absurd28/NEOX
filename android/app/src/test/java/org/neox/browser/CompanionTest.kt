package org.neox.browser

import org.junit.Assert.assertEquals
import org.junit.Test

/** Same answers as shared/addon/lib/companion.js; NEOX works with no companion at all. */
class CompanionTest {
    @Test fun helloAndNoCommandsYet() {
        val hello = CompanionService.handle("""{"type":"hello"}""", "0.1.0")
        assertEquals(true, hello.getBoolean("ok"))
        assertEquals("0.1.0", hello.getString("neox"))
        assertEquals(1, hello.getInt("protocol"))
        assertEquals(0, hello.getJSONArray("commands").length())
        for (c in listOf("open", "search", "read", "click", "back")) {
            assertEquals("not-available", CompanionService.handle("""{"type":"$c"}""", "0.1.0").getString("error"))
        }
        assertEquals("unknown-command", CompanionService.handle("""{"type":"rm"}""", "0.1.0").getString("error"))
        assertEquals("bad-message", CompanionService.handle("not json", "0.1.0").getString("error"))
        assertEquals("bad-message", CompanionService.handle(null, "0.1.0").getString("error"))
    }
}
