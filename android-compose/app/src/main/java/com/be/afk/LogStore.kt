package com.be.afk

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shell-side in-memory log ring buffer: Kotlin shell events and mirrored native
 * logs both land here and show up on the log page.
 */
object LogStore {
    data class Line(val time: String, val level: Char, val text: String)

    private const val MAX = 300
    private const val MAX_DETAIL = 2000

    private val infoLines = mutableStateOf<List<Line>>(emptyList())
    private val errorLines = mutableStateOf<List<Line>>(emptyList())
    private val detailLines = mutableStateOf<List<Line>>(emptyList())

    fun info(text: String) = append(infoLines, text, 'I')

    fun error(text: String) = append(errorLines, text, 'E')

    /** 详细日志：事件 + 收发数据包，由内核快照镜像进来。 */
    fun detail(text: String) = append(detailLines, text, 'D', MAX_DETAIL)

    /** Full overview (info + errors newest-last), for the default "脚本日志" tab. */
    fun all(): List<Line> = infoLines.value

    fun errors(): List<Line> = errorLines.value

    fun detailed(): List<Line> = detailLines.value

    @Synchronized
    fun clear(alsoErrors: Boolean = true) {
        infoLines.value = emptyList()
        if (alsoErrors) errorLines.value = emptyList()
        detailLines.value = emptyList()
    }

    @Synchronized
    private fun append(
        bucket: MutableState<List<Line>>,
        text: String,
        level: Char,
        max: Int = MAX,
    ) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())
        val line = Line(time, level, text)
        val next = bucket.value + line
        bucket.value = if (next.size > max) next.drop(next.size - max) else next
    }
}
