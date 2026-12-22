package com.hyouka.commands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    @Test fun quotesSingleQuotes() = assertEquals("'a'\\''b'", quote("a'b"))

    @Test fun parsesMultilineValues() {
        assertEquals(listOf(Entry("a", "1\n2"), Entry("b", "x=y")), parseEntries(Section.GLOBAL, "b=x=y\na=1\n2\n"))
        assertEquals(listOf(Entry("k", "v\nw")), parseEntries(Section.PROP, "[k]: [v\nw]\n"))
    }

    @Test fun flagsDangerousCommands() {
        listOf("rm -rf /sdcard/x", "ls\nreboot", "pm uninstall a.b", "settings delete global x", "true && setprop a b")
            .forEach { assertTrue(it, requiresConfirmation(it)) }
        listOf("ls", "getprop ro.product.model", "echo format").forEach { assertFalse(it, requiresConfirmation(it)) }
    }

    @Test fun roPropsAreReadOnly() = assertTrue(Section.PROP.isReadOnly("ro.build.id"))
}
