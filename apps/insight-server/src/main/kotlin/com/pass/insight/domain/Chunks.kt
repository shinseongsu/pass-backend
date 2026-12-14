package com.pass.insight.domain

/**
 * Splits a filing's text into search rows (07 C4 `insight-docs`: one row per chunk, ID `<docId>#<chunkNo>`). Every row
 * also carries the title in its own field, so a filing without text is one row with empty text and is still found by its
 * title; the snippet comes from the text only (실제 실행 2026-12-14: a title inside the text came back in the snippet).
 * Pieces end at a sentence or space near [size] letters; at most [max] chunks (Mongo keeps the rest of a long report).
 */
object Chunks {
    fun of(body: String, size: Int = 1_000, max: Int = 40): List<String> {
        val text = body.replace(Regex("\\s+"), " ").trim()
        if (text.isEmpty()) return listOf("")
        val out = ArrayList<String>()
        var start = 0
        while (start < text.length && out.size < max) {
            var end = minOf(text.length, start + size)
            if (end < text.length) {
                val cut = text.lastIndexOf(". ", end)
                end = if (cut > start + size / 2) cut + 1 else text.lastIndexOf(' ', end).takeIf { it > start + size / 2 } ?: end
            }
            val piece = text.substring(start, end).trim()
            if (piece.isNotEmpty()) out += piece
            start = end
        }
        return out
    }
}
