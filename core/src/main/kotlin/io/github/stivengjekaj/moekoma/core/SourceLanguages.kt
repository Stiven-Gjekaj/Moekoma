package io.github.stivengjekaj.moekoma.core

import java.util.Locale

/** Chooses the sources of a list that the app installs with no question. */
object SourceLanguages {
    /** Codes of sources for all languages. */
    private val everyLanguage = setOf("", "multi", "all", "global", "international")

    /** True when the source is in one of the languages, such as "en" or "en-US", or in all languages. A list can give a code, such as "en", or a name, such as "English". */
    fun matches(language: String, preferred: List<String>): Boolean {
        val value = language.trim().lowercase()
        if (value in everyLanguage) return true
        val codes = preferred.map(::code).toSet()
        if (code(value) in codes) return true
        return codes.any { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH).lowercase() == value }
    }

    /** The sources to install: in the languages, and not for adults when [adult] is false. */
    fun pick(sources: List<SourceInfo>, preferred: List<String>, adult: Boolean): List<SourceInfo> =
        sources.filter { (adult || !it.adult) && matches(it.language, preferred) }

    /** The changes to the sources of one list after a save of the source list. */
    data class Plan(val install: List<SourceInfo>, val update: List<SourceInfo>, val remove: Set<String>)

    /**
     * The app installs the English sources that are not on the device yet, and removes the installed sources that
     * left the list. An installed source gets the version of the list when it has a different one, in each language.
     * The list decides, because not each version has numbers, and a list can take back a version that does not work.
     * The other installed sources stay as they are, so a save does not download them again.
     * A list with no sources is most likely a fault of its server, and a source that goes takes its settings with it.
     * So an empty list removes nothing.
     */
    fun sync(available: List<SourceInfo>, installed: List<SourceInfo>, adult: Boolean): Plan {
        val versions = installed.associate { it.id to it.version }
        val install = pick(available, listOf("en"), adult).filter { it.id !in versions }
        val update = available.filter { it.id in versions && versions[it.id] != it.version }
        val remove = if (available.isEmpty()) emptySet() else versions.keys - available.map { it.id }.toSet()
        return Plan(install, update, remove)
    }

    /** "en" from "en-US" or "en_GB". */
    private fun code(language: String): String = language.lowercase().split('-', '_').first()
}
