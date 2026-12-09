package com.synch.remote.shared.http

sealed class ByteRangeResult {
    data class FullContent(val totalLength: Long) : ByteRangeResult()
    data class PartialContent(val start: Long, val endInclusive: Long, val totalLength: Long) : ByteRangeResult() {
        val contentLength: Long get() = (endInclusive - start) + 1L
        val contentRangeHeader: String get() = "bytes $start-$endInclusive/$totalLength"
    }
    data class Unsatisfiable(val totalLength: Long) : ByteRangeResult() {
        val contentRangeHeader: String get() = "bytes */$totalLength"
    }
}

object HttpRangeParser {

    fun parseRangeHeader(rangeHeader: String?, totalLength: Long): ByteRangeResult {
        if (totalLength <= 0L) return ByteRangeResult.Unsatisfiable(0L)
        if (rangeHeader.isNullOrBlank()) return ByteRangeResult.FullContent(totalLength)

        val trimmed = rangeHeader.trim()
        if (!trimmed.startsWith("bytes=", ignoreCase = true)) {
            return ByteRangeResult.FullContent(totalLength)
        }
        val spec = trimmed.substring(6).substringBefore(',').trim()
        val dashIdx = spec.indexOf('-')
        if (dashIdx < 0) return ByteRangeResult.Unsatisfiable(totalLength)

        val startPart = spec.substring(0, dashIdx).trim()
        val endPart = spec.substring(dashIdx + 1).trim()

        if (startPart.isEmpty()) {
            val suffixLen = endPart.toLongOrNull() ?: return ByteRangeResult.Unsatisfiable(totalLength)
            if (suffixLen <= 0L) return ByteRangeResult.Unsatisfiable(totalLength)
            val start = (totalLength - suffixLen).coerceAtLeast(0L)
            return ByteRangeResult.PartialContent(start, totalLength - 1L, totalLength)
        }

        val start = startPart.toLongOrNull() ?: return ByteRangeResult.Unsatisfiable(totalLength)
        if (start < 0L || start >= totalLength) {
            return ByteRangeResult.Unsatisfiable(totalLength)
        }

        val end = if (endPart.isEmpty()) {
            totalLength - 1L
        } else {
            val parsedEnd = endPart.toLongOrNull() ?: return ByteRangeResult.Unsatisfiable(totalLength)
            if (parsedEnd < start) return ByteRangeResult.Unsatisfiable(totalLength)
            minOf(parsedEnd, totalLength - 1L)
        }

        return ByteRangeResult.PartialContent(start, end, totalLength)
    }

    fun guessMimeType(fileNameOrPath: String): String {
        val ext = fileNameOrPath.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "m4a", "aac" -> "audio/mp4"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            else -> "application/octet-stream"
        }
    }
}
