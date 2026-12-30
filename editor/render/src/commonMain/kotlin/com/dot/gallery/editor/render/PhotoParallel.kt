package com.dot.gallery.editor.render

import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Runs [block] over `0 until rows` split into contiguous row ranges on
 * [Dispatchers.Default]. Ranges are small enough for faster cores to take
 * more of them than slower ones; [block] must only write the rows it is given.
 */
internal suspend fun forEachRowChunk(rows: Int, block: suspend (from: Int, to: Int) -> Unit) {
    val chunks = min(rows, MAX_ROW_CHUNKS)
    if (chunks <= 1) {
        if (rows > 0) block(0, rows)
        return
    }
    coroutineScope {
        for (chunk in 0 until chunks) {
            val from = rows * chunk / chunks
            val to = rows * (chunk + 1) / chunks
            launch(Dispatchers.Default) { block(from, to) }
        }
    }
}

private const val MAX_ROW_CHUNKS = 32
