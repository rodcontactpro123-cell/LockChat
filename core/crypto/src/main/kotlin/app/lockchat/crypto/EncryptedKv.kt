package app.lockchat.crypto

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** SQLite-backed [SecureKv]. Every value is sealed with the non-exportable Keystore key before it touches disk. */
class EncryptedKv(context: Context, private val box: KeystoreBox = KeystoreBox()) :
    SQLiteOpenHelper(context, "signal_store.db", null, 1), SecureKv {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE kv (kind TEXT NOT NULL, id TEXT NOT NULL, value BLOB NOT NULL, PRIMARY KEY (kind, id))")
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) = Unit

    private fun aad(kind: String, id: String) = "$kind:$id".toByteArray()

    @Synchronized override fun put(kind: String, id: String, value: ByteArray) {
        val cv = ContentValues().apply { put("kind", kind); put("id", id); put("value", box.seal(value, aad(kind, id))) }
        writableDatabase.insertWithOnConflict("kv", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized override fun get(kind: String, id: String): ByteArray? =
        writableDatabase.query("kv", arrayOf("value"), "kind=? AND id=?", arrayOf(kind, id), null, null, null).use {
            if (it.moveToFirst()) box.open(it.getBlob(0), aad(kind, id)) else null
        }

    @Synchronized override fun delete(kind: String, id: String) {
        writableDatabase.delete("kv", "kind=? AND id=?", arrayOf(kind, id))
    }

    @Synchronized override fun clear() { writableDatabase.delete("kv", null, null) }

    @Synchronized override fun ids(kind: String, prefix: String, limit: Int, descending: Boolean): List<String> =
        writableDatabase.query("kv", arrayOf("id"), "kind=? AND substr(id,1,?)=?", arrayOf(kind, prefix.length.toString(), prefix),
            null, null, if (descending) "id DESC" else "id ASC", if (limit == Int.MAX_VALUE) null else limit.toString())
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    /** One SQLite transaction on the single shared connection: nested calls join it, an exception rolls everything back. */
    @Synchronized override fun <T> atomically(block: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try { val r = block(); db.setTransactionSuccessful(); return r } finally { db.endTransaction() }
    }
}
