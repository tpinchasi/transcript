package io.github.tpinchasi.perfectspouse

import java.io.File
import java.lang.ref.SoftReference
import java.util.concurrent.ConcurrentHashMap

/**
 * Files read and parsed once, kept while they stay as they were (their time
 * and length): the tabs read every chat and every call's transcript, some of
 * them several times over, each time a tab is opened; with a few months of
 * messages that took seconds (22.10.2026). One written is read again
 * ([forget]: what's read is what's saved). Soft: what memory needs goes,
 * and is read again.
 */
class ParsedFiles<T : Any>(private val parse: (File) -> T?) {
    private class Entry<T>(val modified: Long, val length: Long, val value: SoftReference<T>)

    private val entries = ConcurrentHashMap<String, Entry<T>>()

    /** `f` parsed; null if it isn't there, or can't be. */
    fun get(f: File): T? {
        val modified = f.lastModified()
        val length = f.length()
        entries[f.path]?.takeIf { it.modified == modified && it.length == length }?.value?.get()?.let { return it }
        val value = parse(f)
        if (value == null) entries.remove(f.path) else entries[f.path] = Entry(modified, length, SoftReference(value))
        return value
    }

    /** `f` was just written: read it again next time. */
    fun forget(f: File) {
        entries.remove(f.path)
    }
}
