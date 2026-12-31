package io.github.stivengjekaj.moekoma.core

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/** The place of the secret values of one source, as one text. The app gives an entry of its key store. As in Asabunko. */
class SourceSecrets(val read: () -> String?, val write: (String?) -> Unit) {
    /** The same values in memory. A change of the copy does not go to the device. */
    fun copy(): SourceSecrets {
        val text = AtomicReference(read())
        return SourceSecrets(text::get, text::set)
    }
}

/**
 * The secret values of one source. They stay in the secrets of the device. [old] are the values in the file of an older
 * version. They stay in the file only until the secrets have them.
 */
internal class SecretValues(private val secrets: SourceSecrets?, old: Map<String, String>) {
    private val values = mutableMapOf<String, String>()

    /** True when the values have what the device keeps. A read can fail one time, and a save must not write over the secrets that it did not show. */
    private var known = false

    /** The values that must stay in the file, because the device refused them. */
    var left: Map<String, String> = old
        private set

    init {
        load()
        if (old.isNotEmpty()) {
            load()
            values += old
            save()
        }
    }

    val all: Map<String, String> get() = values

    operator fun get(key: String): String? = values[key]

    operator fun set(key: String, value: String?) {
        load()
        if (value == null) values.remove(key) else values[key] = value
        save()
    }

    /** Adds a value that was in the file until now. */
    fun move(key: String, value: String) {
        load()
        values[key] = value
        left = left + (key to value)
        save()
    }

    /** Reads the secrets of the device until one read gives them. A value that is here already is newer. */
    private fun load() {
        if (known) return
        val kept = secrets?.read?.invoke()?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() } ?: return
        for ((key, value) in kept) values.putIfAbsent(key, value)
        known = true
    }

    /** Puts the values into the secrets. A value of the file goes only when the secrets have it, so that no sign-in is lost. */
    private fun save() {
        val text = if (values.isEmpty()) null else Json.encodeToString(serializer, values)
        val moved = secrets?.let { runCatching { it.write(text); it.read() == text }.getOrDefault(false) } ?: false
        if (moved) known = true
        left = if (moved) emptyMap() else values.filterKeys { it in left }
    }

    private companion object {
        val serializer = MapSerializer(String.serializer(), String.serializer())
    }
}

/** Writes the settings of a source. A write that stops half way does not break the settings that the file has. */
internal fun File.replaceText(text: String) {
    parentFile?.mkdirs()
    val part = File("$path.part")
    part.writeText(text)
    part.renameTo(this)
}
