package com.kenjigames.ivids.livetv

import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream

/** Converts authorized proxy bodies on the WebView worker, with no disk cache. */
class AndroidPlaylist {
    private val limit = 16 * 1024 * 1024

    /** Caps decoded playlist bytes and the JSON returned to the legacy source manager. */
    fun parse(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        output.write('['.code)
        val bounded = object : FilterInputStream(input) {
            private var remaining = limit

            /** Enforces the same limit for chunked and compressed responses. */
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val count = super.read(buffer, offset, minOf(length, remaining + 1))
                if (count > 0) remaining -= count
                require(remaining >= 0)
                return count
            }
        }
        bounded.bufferedReader().useLines { lines ->
            M3uReader().rows(lines, null) { row ->
                val bytes = row.toString().encodeToByteArray()
                if (output.size() > 1) output.write(','.code)
                require(output.size() + bytes.size < limit)
                output.write(bytes)
            }
        }
        output.write(']'.code)
        return output.toByteArray()
    }
}
