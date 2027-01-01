package com.smartscheduler
import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity data class Message(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val phone: String,
    val text: String, val at: Long, val status: Status = Status.SCHEDULED, val repeat: String = "NONE", val anchor: Long = 0)
@Entity data class History(@PrimaryKey(autoGenerate = true) val id: Long = 0, val messageId: Long, val time: Long, val event: String)
@Entity(foreignKeys = [ForeignKey(entity = Message::class, parentColumns = ["id"], childColumns = ["messageId"], onDelete = ForeignKey.CASCADE)], indices = [Index("messageId")])
data class Attachment(@PrimaryKey(autoGenerate = true) val id: Long = 0, val messageId: Long, val path: String, val mime: String)

class Converters {
    @TypeConverter fun fromStatus(s: Status): String = s.name
    @TypeConverter fun toStatus(s: String): Status = Status.valueOf(s)
}
@Dao interface MessageDao {
    @Query("UPDATE Message SET status = :newStatus WHERE id = :id AND status = :oldStatus") suspend fun swap(id: Long, oldStatus: Status, newStatus: Status): Int
    @Transaction suspend fun create(m: Message, a: List<Attachment>): Long {
        val id = insert(m); attach(a.map { it.copy(id = 0, messageId = id) })
        log(History(messageId = id, time = System.currentTimeMillis(), event = "Created as ${m.status}")); return id
    }
    @Query("SELECT * FROM Message ORDER BY at DESC") fun all(): Flow<List<Message>>
    @Query("SELECT * FROM Message WHERE id = :id") suspend fun get(id: Long): Message?
    @Query("SELECT * FROM Message WHERE status = 'SCHEDULED'") suspend fun pending(): List<Message>
    @Query("SELECT * FROM Message WHERE status = 'SENDING'") suspend fun sending(): List<Message>
    @Query("SELECT * FROM Attachment WHERE messageId = :id") suspend fun files(id: Long): List<Attachment>
    @Insert suspend fun log(h: History)
    @Query("SELECT * FROM History ORDER BY id DESC LIMIT 20") fun history(): Flow<List<History>>
    @Query("DELETE FROM Message WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT COUNT(*) FROM Attachment a JOIN Message m ON m.id = a.messageId WHERE a.path = :path AND m.status NOT IN ('SENT','CANCELLED')") suspend fun live(path: String): Int
    @Insert suspend fun insert(m: Message): Long
    @Update suspend fun update(m: Message)
    @Query("DELETE FROM Attachment WHERE messageId = :id") suspend fun detach(id: Long)
    /** Edits in place: the ID, and with it the history and handoff marker, is kept. */
    @Transaction suspend fun replace(m: Message, a: List<Attachment>) {
        update(m); detach(m.id); attach(a.map { it.copy(id = 0, messageId = m.id) })
        log(History(messageId = m.id, time = System.currentTimeMillis(), event = "Edited, now ${m.status}"))
    }
    @Insert suspend fun attach(a: List<Attachment>)
}
@Database(entities = [Message::class, Attachment::class, History::class], version = 2, exportSchema = false)
@TypeConverters(Converters::class)
abstract class Db : RoomDatabase() {
    abstract fun dao(): MessageDao
    companion object {
        @Volatile private var db: Db? = null
        fun dao(c: Context) = get(c).dao()
        fun get(c: Context): Db = db ?: synchronized(this) {
            db ?: Room.databaseBuilder(c.applicationContext, Db::class.java, "sms.db").addMigrations(UPGRADE).build().also { db = it }
        }
    }
}
val UPGRADE = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Message ADD COLUMN repeat TEXT NOT NULL DEFAULT 'NONE'")
        db.execSQL("ALTER TABLE Message ADD COLUMN anchor INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS History (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `messageId` INTEGER NOT NULL, `time` INTEGER NOT NULL, `event` TEXT NOT NULL)")
    }
}
suspend fun cleanup(c: Context, files: List<Attachment>) =
    files.forEach { if (Db.dao(c).live(it.path) == 0) java.io.File(it.path).delete() }
suspend fun move(c: Context, id: Long, to: Status): Boolean {
    val m = Db.dao(c).get(id) ?: return false
    if (!m.status.canMoveTo(to)) return false
    if (Db.dao(c).swap(id, m.status, to) != 1) return false
    Db.dao(c).log(History(messageId = id, time = System.currentTimeMillis(), event = "$to"))
    return true
}
