package com.lumina.player

import java.util.Locale
import java.util.TreeSet

private const val PRO_SUBTITLE_MAX_CUES = 25_000

internal data class ProSubtitleEntry(val start: Long, val end: Long, val text: String)
private data class ProSubtitleBoundary(val time: Long, val index: Int, val active: Boolean)
internal data class ProSubtitleTrack(
    val title: String,
    val cues: List<ProSubtitleEntry>,
    val boundaries: LongArray,
    val activeCues: List<IntArray>,
) {
    fun at(position: Long): String {
        val boundary = boundaries.binarySearch(position).let { if (it >= 0) it else -it - 2 }
        return if (boundary < 0) "" else activeCues[boundary].joinToString("\n") { cues[it].text }
    }
}

private val proSubtitleTiming = Regex("""^\s*((?:\d{1,4}:)?\d{2}:\d{2}[,.]\d{3})\s*-->\s*((?:\d{1,4}:)?\d{2}:\d{2}[,.]\d{3})(?:\s+.*)?$""")

private fun proSubtitleMillis(timestamp: String): Long? {
    val parts = timestamp.replace(',', '.').split(':')
    val secondParts = parts.last().split('.')
    val hours = if (parts.size == 3) parts[0].toLong() else 0
    val minutes = parts[parts.size - 2].toInt()
    val seconds = secondParts[0].toInt()
    if (minutes !in 0..59 || seconds !in 0..59) return null
    return hours * 3_600_000 + minutes * 60_000 + seconds * 1_000 + secondParts[1].toInt()
}

internal fun proSubtitleParse(name: String, body: String, normalizeText: (String) -> String, checkpoint: () -> Unit = {}): ProSubtitleTrack {
    val formatHint = name.substringAfterLast('.').lowercase(Locale.ROOT)
    if (formatHint == "ass" || formatHint == "ssa" || Regex("""(?im)^\s*\[Script Info]\s*$""").containsMatchIn(body)) {
        return proSubtitleIndex(name, proSubtitleAss(body, checkpoint), checkpoint)
    }
    val lines = body.lineSequence().iterator()
    val entries = mutableListOf<ProSubtitleEntry>()
    var malformedAt = 0
    var lineNumber = 0
    var start = 0L
    var end = 0L
    var haveTime = false
    var skipBlock = false
    val cue = StringBuilder()
    fun flush() {
        if (haveTime && cue.isNotBlank()) {
            val text = normalizeText(cue.toString()).trim().take(1200)
            if (text.isNotEmpty()) entries.add(ProSubtitleEntry(start, end, text))
            require(entries.size <= PRO_SUBTITLE_MAX_CUES) { "Subtitle files may have at most 25,000 cues." }
        }
        cue.setLength(0)
        haveTime = false
    }
    while (lines.hasNext()) {
        val line = lines.next().trimEnd()
        lineNumber++
        if (lineNumber % 256 == 0) checkpoint()
        if (line.isBlank()) { flush(); skipBlock = false; continue }
        if (skipBlock) continue
        if (!haveTime && (line == "REGION" || line == "STYLE" || line == "NOTE" || line.startsWith("NOTE "))) {
            skipBlock = true
            continue
        }
        val match = proSubtitleTiming.matchEntire(line)
        if (match != null) {
            flush()
            val a = proSubtitleMillis(match.groupValues[1])
            val b = proSubtitleMillis(match.groupValues[2])
            if (a == null || b == null || b <= a) {
                if (malformedAt == 0) malformedAt = lineNumber
                continue
            }
            start = a
            end = b
            haveTime = true
        } else if (haveTime) {
            if (cue.isNotEmpty()) cue.append('\n')
            if (cue.length < 3000) cue.append(line.take(3000 - cue.length))
        } else if ("-->" in line && malformedAt == 0) {
            malformedAt = lineNumber
        }
    }
    flush()
    require(entries.isNotEmpty()) {
        if (malformedAt > 0) "No usable subtitles. Check the timing around line $malformedAt."
        else "No subtitle cues found. Choose an SRT or WebVTT file."
    }
    return proSubtitleIndex(name, entries, checkpoint)
}

private fun proSubtitleIndex(name: String, entries: List<ProSubtitleEntry>, checkpoint: () -> Unit): ProSubtitleTrack {
    val sorted = entries.sortedBy { it.start }
    val events = ArrayList<ProSubtitleBoundary>(sorted.size * 2)
    sorted.forEachIndexed { index, item ->
        events.add(ProSubtitleBoundary(item.start, index, true))
        events.add(ProSubtitleBoundary(item.end, index, false))
    }
    events.sortBy { it.time }
    val active = TreeSet<Int>()
    val boundaries = mutableListOf<Long>()
    val snapshots = mutableListOf<IntArray>()
    var i = 0
    while (i < events.size) {
        if (i % 256 == 0) checkpoint()
        val time = events[i].time
        while (i < events.size && events[i].time == time) {
            val event = events[i++]
            if (event.active) active.add(event.index) else active.remove(event.index)
        }
        val next = active.asSequence().take(4).toList().toIntArray()
        if (snapshots.lastOrNull()?.contentEquals(next) != true) {
            boundaries.add(time)
            snapshots.add(next)
        }
    }
    return ProSubtitleTrack(name.take(120), sorted, boundaries.toLongArray(), snapshots)
}

private val proSubtitleAssTiming = Regex("""^(\d{1,4}):(\d{2}):(\d{2})\.(\d{1,3})$""")
private val proSubtitleAssTag = Regex("""\{[^{}]*\}""")

private fun proSubtitleAssMillis(value: String): Long? {
    val match = proSubtitleAssTiming.matchEntire(value.trim()) ?: return null
    val hours = match.groupValues[1].toLong()
    val minutes = match.groupValues[2].toInt()
    val seconds = match.groupValues[3].toInt()
    if (minutes !in 0..59 || seconds !in 0..59) return null
    val millis = match.groupValues[4].padEnd(3, '0').toInt()
    return hours * 3_600_000 + minutes * 60_000 + seconds * 1000 + millis
}

private fun proSubtitleAss(body: String, checkpoint: () -> Unit): List<ProSubtitleEntry> {
    var inEvents = false
    var fields = emptyList<String>()
    var malformedAt = 0
    val entries = mutableListOf<ProSubtitleEntry>()
    body.lineSequence().forEachIndexed { index, line ->
        if (index % 256 == 0) checkpoint()
        val trimmed = line.trimStart()
        if (trimmed.startsWith('[')) {
            inEvents = trimmed.trim().equals("[Events]", ignoreCase = true)
            return@forEachIndexed
        }
        if (!inEvents) return@forEachIndexed
        if (trimmed.startsWith("Format:", ignoreCase = true)) {
            fields = trimmed.substringAfter(':').split(',').map { it.trim().lowercase(Locale.ROOT) }
            return@forEachIndexed
        }
        if (!trimmed.startsWith("Dialogue:", ignoreCase = true)) return@forEachIndexed
        if (fields.isEmpty()) {
            // Canonical ASS/SSA layout: text last; SSA's Marked takes the Layer slot.
            fields = listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
        }
        val parts = trimmed.substringAfter(':').split(',', limit = fields.size)
        val from = parts.getOrNull(fields.indexOf("start"))?.let(::proSubtitleAssMillis)
        val to = parts.getOrNull(fields.indexOf("end"))?.let(::proSubtitleAssMillis)
        val raw = parts.getOrNull(fields.indexOf("text"))
        if (from == null || to == null || to <= from || raw == null || fields.last() != "text") {
            if (malformedAt == 0) malformedAt = index + 1
            return@forEachIndexed
        }
        // Ignore vector drawing cues; parsing their coordinates as caption text would be misleading.
        if (Regex("""\{[^{}]*\\p[1-9]\d*[^{}]*}""", RegexOption.IGNORE_CASE).containsMatchIn(raw)) return@forEachIndexed
        val text = raw.replace(proSubtitleAssTag, "").replace("\\N", "\n").replace("\\n", "\n")
            .replace("\\h", "\u00A0").trim().take(1200)
        if (text.isNotBlank()) entries.add(ProSubtitleEntry(from, to, text))
        require(entries.size <= PRO_SUBTITLE_MAX_CUES) { "Subtitle files may have at most 25,000 cues." }
    }
    require(entries.isNotEmpty()) {
        if (malformedAt > 0) "No readable ASS/SSA cues. Check the event around line $malformedAt."
        else "No readable ASS/SSA dialogue cues found."
    }
    return entries
}
