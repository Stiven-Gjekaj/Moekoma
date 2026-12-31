package io.github.stivengjekaj.moekoma.core

/**
 * The place in this novel of a chapter of an older copy, such as the copy of an open reader. A merge keeps the path of
 * each chapter. Null when this novel does not have the chapter.
 */
fun Novel.place(of: Int, from: Novel): Int? {
    val path = from.chapters.getOrNull(of)?.path ?: return null
    // Two chapters of a file can have the same path, and then their places do not move.
    if (chapters.getOrNull(of)?.path == path) return of
    return chapters.indexOfFirst { it.path == path }.takeIf { it >= 0 }
}
