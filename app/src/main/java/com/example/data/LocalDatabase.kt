package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "chat_messages",
    indices = [Index(value = ["peerId", "timestamp"])]
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val peerId: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val timestamp: Long,
    val isFromMe: Boolean,
    val delivered: Boolean,
    val mediaType: String,
    val mediaLocalPath: String?,
    val mediaMimeType: String?,
    val mediaFileName: String?,
    val mediaSizeBytes: Long,
    val mediaDurationMs: Long
)

@Entity(tableName = "saved_peers")
data class SavedPeerEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val host: String,
    val tcpPort: Int,
    val udpPort: Int,
    val meshIp: String,
    val lastSeenAt: Long
)

@Entity(tableName = "group_rooms")
data class GroupRoomEntity(
    @PrimaryKey val roomId: String,
    val name: String,
    val memberIdsCsv: String,
    val createdAt: Long
)

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC")
    fun observeAllMessages(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC")
    suspend fun getAllMessagesOnce(): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(entity: ChatMessageEntity)

    @Query("UPDATE chat_messages SET delivered = 1 WHERE id = :messageId")
    suspend fun markDelivered(messageId: String)
}

@Dao
interface SavedPeerDao {
    @Query("SELECT * FROM saved_peers ORDER BY lastSeenAt DESC")
    suspend fun getAllPeersOnce(): List<SavedPeerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeer(entity: SavedPeerEntity)
}

@Dao
interface GroupRoomDao {
    @Query("SELECT * FROM group_rooms ORDER BY createdAt DESC")
    fun observeAllGroups(): Flow<List<GroupRoomEntity>>

    @Query("SELECT * FROM group_rooms ORDER BY createdAt DESC")
    suspend fun getAllGroupsOnce(): List<GroupRoomEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroup(entity: GroupRoomEntity)
}

@Database(
    entities = [ChatMessageEntity::class, SavedPeerEntity::class, GroupRoomEntity::class],
    version = 2,
    exportSchema = false
)
abstract class EtherDatabase : RoomDatabase() {
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun savedPeerDao(): SavedPeerDao
    abstract fun groupRoomDao(): GroupRoomDao

    companion object {
        @Volatile
        private var INSTANCE: EtherDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_chat_messages_peerId_timestamp` ON `chat_messages` (`peerId`, `timestamp`)"
                )
            }
        }

        fun getInstance(context: Context): EtherDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    EtherDatabase::class.java,
                    "ether_local_history.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
