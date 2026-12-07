package app.lockchat.crypto

import java.util.TreeMap

/**
 * Encrypted key-value storage used for BOTH Signal state and the local message history, so a decrypt and the
 * message write that depends on it can commit atomically ([atomically]). Values are opaque bytes.
 */
interface SecureKv {
    fun put(kind: String, id: String, value: ByteArray)
    fun get(kind: String, id: String): ByteArray?
    fun delete(kind: String, id: String)
    /** Ids of [kind] sorted by id (ascending, or descending), optionally filtered by [prefix]. */
    fun ids(kind: String, prefix: String = "", limit: Int = Int.MAX_VALUE, descending: Boolean = false): List<String>
    fun clear()
    /** All-or-nothing: if [block] throws, every write made inside it is rolled back. Re-entrant. */
    fun <T> atomically(block: () -> T): T
}

/** In-memory implementation: used by the self-test and JVM unit tests (same semantics, including rollback). */
class MemoryKv : SecureKv {
    private var map = TreeMap<String, ByteArray>()
    private var depth = 0
    private var snapshot: TreeMap<String, ByteArray>? = null
    private fun k(kind: String, id: String) = "$kind\u0000$id"

    @Synchronized override fun put(kind: String, id: String, value: ByteArray) { map[k(kind, id)] = value.copyOf() }
    @Synchronized override fun get(kind: String, id: String): ByteArray? = map[k(kind, id)]?.copyOf()
    @Synchronized override fun delete(kind: String, id: String) { map.remove(k(kind, id)) }
    @Synchronized override fun clear() { map = TreeMap() }
    @Synchronized override fun ids(kind: String, prefix: String, limit: Int, descending: Boolean): List<String> {
        val head = "$kind\u0000"
        val all = map.subMap(head + prefix, head + prefix + Char.MAX_VALUE).keys.map { it.substring(head.length) }
        return (if (descending) all.reversed() else all).take(limit)
    }
    @Synchronized override fun <T> atomically(block: () -> T): T {
        val outermost = depth == 0
        if (outermost) snapshot = TreeMap(map)
        depth++
        try { return block() } catch (e: Throwable) { if (outermost) map = snapshot!!; throw e }
        finally { depth--; if (outermost) snapshot = null }
    }
}
