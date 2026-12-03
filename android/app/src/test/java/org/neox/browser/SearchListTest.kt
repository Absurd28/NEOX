package org.neox.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The same cases as tests/unit/addon.test.js, so the app and the add-on treat the address box alike. */
class SearchListTest {
    private val list = SearchList.parse(File("../../shared/search.json").readText())

    @Test fun listIsExactlyNeoxsFiveWithStartpageAsDefault() {
        assertEquals("startpage", list.default)
        assertEquals(listOf("startpage", "brave", "mojeek", "qwant", "ecosia"), list.engines.map { it.id })
        for (e in list.engines) assertTrue(e.search.startsWith("https://"))
    }

    @Test fun addressOrSearch() {
        for (a in listOf("example.com", "example.com/a?b=c", "http://localhost:8080", "192.168.1.2", "sub.domain.co.uk")) {
            assertTrue(a, SearchList.isAddress(a))
        }
        for (s in listOf("hello world", "neox", "what is 2+2", "", "  ")) assertFalse(s, SearchList.isAddress(s))
        assertEquals("https://example.com", SearchList.toAddress("example.com"))
        assertEquals("http://localhost:3000", SearchList.toAddress("localhost:3000"))
        assertEquals("http://10.0.0.1/x", SearchList.toAddress("10.0.0.1/x"))
        assertEquals("http://plain.example", SearchList.toAddress("http://plain.example"))
    }

    @Test fun searchUsesTheChosenEngineAndFallsBack() {
        assertEquals("https://search.brave.com/search?q=gecko+engine", list.resolve("brave", "gecko engine"))
        assertEquals("https://www.startpage.com/sp/search?q=a+b", list.resolve("nope", "a b"))
        assertEquals("https://www.startpage.com/sp/search?q=a+b", list.resolve(null, "a b"))
        assertEquals("https://example.org", list.resolve("mojeek", "example.org"))
    }
}
