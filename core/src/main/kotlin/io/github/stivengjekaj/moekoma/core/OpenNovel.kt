package io.github.stivengjekaj.moekoma.core

/** The book at a chapter that the user chose outside the reader. The chapter that the user reads now keeps its place. */
fun Book.open(chapter: Int): Book =
    if (chapter == page) this else copy(page = chapter.coerceIn(0, maxOf(pageCount - 1, 0)), position = 0.0)
