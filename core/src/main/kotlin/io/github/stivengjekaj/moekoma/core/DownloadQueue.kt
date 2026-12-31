package io.github.stivengjekaj.moekoma.core

import kotlinx.serialization.Serializable
import java.util.UUID

/** The chapters that wait for their download, and the one that downloads now. As in Asabunko. */
data class DownloadQueue(
    /** The chapters that wait, in order. */
    val waiting: List<Job> = emptyList(),
    /** The chapter that downloads now. It is null from the time when the user stops it. */
    val active: Job? = null,
) {
    /** A chapter of a book, by its place in the book. */
    @Serializable
    data class Job(@Serializable(with = UuidSerializer::class) val book: UUID, val chapter: Int) {
        /** The same chapter after new chapters came between the chapters of [book]. */
        fun moved(book: UUID, places: List<Int>): Job = if (this.book == book) copy(chapter = places.getOrElse(chapter) { chapter }) else this
    }

    /** Each chapter that did not finish, in order. */
    val jobs: List<Job> get() = listOfNotNull(active) + waiting

    /** Adds chapters to the end. A chapter that is in the queue does not come in two times. */
    fun add(jobs: List<Job>): DownloadQueue = copy(waiting = (waiting + jobs.filter { it != active }).distinct())

    /** Takes the next chapter, which is then the active one. A chapter that is active already stays, such as after Android stopped the worker. */
    fun start(): DownloadQueue = if (active != null || waiting.isEmpty()) this else DownloadQueue(waiting.drop(1), waiting.first())

    /** Ends the active chapter. */
    fun finish(): DownloadQueue = copy(active = null)

    /**
     * Takes the chapters of a book before [end] out of the queue. The same chapter can come into the queue again at
     * once, also when its old download did not end yet.
     */
    fun cancel(book: UUID, end: Int = Int.MAX_VALUE): DownloadQueue {
        fun leaves(job: Job) = job.book == book && job.chapter < end
        return DownloadQueue(waiting.filterNot(::leaves), active?.takeUnless(::leaves))
    }

    /** Moves the chapters of a book to their new places. [places] has the new place of each old chapter. */
    fun move(book: UUID, places: List<Int>): DownloadQueue = DownloadQueue(waiting.map { it.moved(book, places) }, active?.moved(book, places))
}
