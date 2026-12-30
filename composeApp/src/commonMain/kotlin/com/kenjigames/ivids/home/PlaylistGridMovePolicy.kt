package com.kenjigames.ivids.home

internal enum class PlaylistMoveDirection { Left, Right, Up, Down }

/** The web grid moves by the real column count and clamps only a partial final row. */
internal object PlaylistGridMovePolicy {
    fun target(index: Int, total: Int, columns: Int, direction: PlaylistMoveDirection): Int {
        if (total <= 0 || index !in 0 until total || columns <= 0) return index
        return when (direction) {
            PlaylistMoveDirection.Left -> (index - 1).coerceAtLeast(0)
            PlaylistMoveDirection.Right -> (index + 1).coerceAtMost(total - 1)
            PlaylistMoveDirection.Up -> if (index >= columns) index - columns else index
            PlaylistMoveDirection.Down -> if (index / columns < (total - 1) / columns)
                (index.toLong() + columns).coerceAtMost((total - 1).toLong()).toInt() else index
        }
    }
}
