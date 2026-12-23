package app.comicly

import app.comicly.ui.common.ExportDestination
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The save dialog lets the user pick a file they already have. */
class ExportDestinationTest {
    private var deleted = 0
    private var asked = 0

    private fun document(full: Boolean, open: () -> ByteArrayOutputStream = { ByteArrayOutputStream() }) =
        ExportDestination("x.cbz", open, { deleted++ }, { asked++; full })

    @Test
    fun `a new document goes when the export is cancelled`() {
        document(full = false).discard()
        assertEquals(1, deleted)
    }

    @Test
    fun `a file the user picked to replace stays until something was written over it`() {
        document(full = true).discard()
        assertEquals(0, deleted)

        val failing = document(full = true) { throw IOException("read-only") }
        assertThrows(IOException::class.java) { failing.open() }
        failing.discard()
        assertEquals(0, deleted)

        document(full = true).run { open(); discard() }
        assertEquals(1, deleted)
    }

    @Test
    fun `whether it held something is asked before opening empties it`() {
        document(full = false).open()
        assertEquals(1, asked)
    }
}
