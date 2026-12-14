package com.pass.insight.infrastructure.dart

import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream

/**
 * DART ZIP bodies (`document.xml`, `corpCode.xml`): every entry's text, joined. An XML entry that declares `euc-kr` is read
 * that way (older filings), else UTF-8. Capped at 20 MB in total so a strange file cannot fill memory (same rule as
 * corporate-action-server; servers do not share code beyond the libs).
 */
object DartZip {
    private const val MAX_BYTES = 20 * 1024 * 1024
    private val ENCODING = Regex("encoding=\"([A-Za-z0-9_-]+)\"")

    fun text(zip: ByteArray): String = buildString {
        var total = 0
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.isDirectory) continue
                val bytes = input.readNBytes(MAX_BYTES - total)
                total += bytes.size
                val head = String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1)
                val charset = ENCODING.find(head)?.groupValues?.get(1)?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
                append(String(bytes, charset)).append('\n')
                if (total >= MAX_BYTES) break
            }
        }
    }
}
