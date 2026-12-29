package com.zoka.zkapriv.ui.quantic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 4.2.6 closed on the first frame of every multi-transaction send: the
 * percent went inside a format string and «45% ·» threw
 * UnknownFormatConversionException. Found on the phone against the
 * mainnet rehearsal on 29/12/2026.
 */
class SendElapsedLabelTest {
    @Test
    fun single_send_shows_only_the_clock() {
        assertEquals("0:00", sendElapsedLabel(multi = false, progress = 0.3f, elapsedSeconds = 0))
        assertEquals("1:05", sendElapsedLabel(multi = false, progress = 0.3f, elapsedSeconds = 65))
    }

    @Test
    fun multi_send_shows_the_percent_and_the_clock_without_throwing() {
        val shape = Regex("""^\d{1,3}% · \d+:\d{2}$""")
        for (step in 0..1000) {
            val label = sendElapsedLabel(multi = true, progress = step / 1000f, elapsedSeconds = step.toLong())
            assertTrue(label, shape.matches(label))
        }
        assertEquals("50% · 12:03", sendElapsedLabel(multi = true, progress = 0.5f, elapsedSeconds = 723))
        assertEquals("25% · 0:59", sendElapsedLabel(multi = true, progress = 0.25f, elapsedSeconds = 59))
    }

    @Test
    fun out_of_range_values_are_clamped() {
        assertEquals("0% · 0:00", sendElapsedLabel(multi = true, progress = -1f, elapsedSeconds = -5))
        assertEquals("100% · 0:07", sendElapsedLabel(multi = true, progress = 1.7f, elapsedSeconds = 7))
    }
}
