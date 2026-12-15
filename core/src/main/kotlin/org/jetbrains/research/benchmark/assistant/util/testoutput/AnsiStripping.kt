package org.jetbrains.research.benchmark.assistant.util.testoutput

import org.fusesource.jansi.AnsiColors
import org.fusesource.jansi.AnsiMode
import org.fusesource.jansi.AnsiType
import org.fusesource.jansi.io.AnsiOutputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

internal fun stripAnsi(text: String): String {
    // 1. Create a ByteArrayOutputStream to capture output
    val baos = ByteArrayOutputStream()

    // 2. Wrap it with AnsiOutputStream in Strip mode
    val ansiStream = AnsiOutputStream(
        baos,  // Write to this underlying stream
        { 80 },
        AnsiMode.Strip,
        null,
        AnsiType.Emulation,
        AnsiColors.Colors16,
        StandardCharsets.UTF_8,
        null,
        null,
        false
    )

    // 3. Write to the AnsiOutputStream (it strips ANSI codes)
    ansiStream.write(text.toByteArray(StandardCharsets.UTF_8))
    ansiStream.flush()

    // 4. Read from the underlying ByteArrayOutputStream
    return baos.toString(StandardCharsets.UTF_8.name())
}