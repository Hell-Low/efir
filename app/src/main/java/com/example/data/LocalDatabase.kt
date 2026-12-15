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
    val mediaDurationMs: Long,
    val replyToMessageId: String? = null,
    val replyToSenderName: String? = null,
    val replyToPreview: String? = null,
    val reactionsJson: String = "",
    val isEdited: Boolean = false,
    val expiresAt: Long? = null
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

@Entity(
    tableName = "pending_outbound",
    indices = [Index(value = ["targetPeerId", "createdAt"])]
)
data class PendingOutboundEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val targetPeerId: String,
    val messageId: String,
    val packetJson: String,
    val createdAt: Long,
    val attempts: Int = 0
)

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC")
    fun observeAllMessages(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC")
    suspend fun getAllMessagesOnce(): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(entity: ChatMessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(entities: List<ChatMessageEntity>)

    @Query("UPDATE chat_messages SET delivered = 1 WHERE id = :messageId")
    suspend fun markDelivered(messageId: String)

    @Query("UPDATE chat_messages SET text = :newText, isEdited = 1 WHERE id = :messageId")
    suspend fun updateMessageText(messageId: String, newText: String)

    @Query("UPDATE chat_messages SET reactionsJson = :reactionsJson WHERE id = :messageId")
    suspend fun updateReactions(messageId: String, reactionsJson: String)

    @Query("DELETE FROM chat_messages WHERE id = :messageId")
    suspend fun deleteMessageById(messageId: String)

    @Query("DELETE FROM chat_messages WHERE peerId = :peerId")
    suspend fun deleteMessagesByPeer(peerId: String)

    @Query("SELECT * FROM chat_messages WHERE expiresAt IS NOT NULL AND expiresAt <= :nowMs")
    suspend fun getExpiredMessages(nowMs: Long): List<ChatMessageEntity>

    @Query("DELETE FROM chat_messages WHERE expiresAt IS NOT NULL AND expiresAt <= :nowMs")
    suspend fun deleteExpiredMessages(nowMs: Long)
}

@Dao
interface SavedPeerDao {
    @Query("SELECT * FROM saved_peers ORDER BY lastSeenAt DESC")
    suspend fun getAllPeersOnce(): List<SavedPeerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeer(entity: SavedPeerEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeers(entities: List<SavedPeerEntity>)

    @Query("DELETE FROM saved_peers WHERE id = :peerId")
    suspend fun deletePeer(peerId: String)
}

@Dao
interface GroupRoomDao {
    @Query("SELECT * FROM group_rooms ORDER BY createdAt DESC")
    fun observeAllGroups(): Flow<List<GroupRoomEntity>>

    @Query("SELECT * FROM group_rooms ORDER BY createdAt DESC")
    suspend fun getAllGroupsOnce(): List<GroupRoomEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroup(entity: GroupRoomEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroups(entities: List<GroupRoomEntity>)
}

@Dao
interface PendingOutboundDao {
    @Query("SELECT * FROM pending_outbound ORDER BY createdAt ASC")
    suspend fun getAllOnce(): List<PendingOutboundEntity>

    @Query("SELECT * FROM pending_outbound WHERE targetPeerId = :targetPeerId ORDER BY createdAt ASC")
    suspend fun getForPeer(targetPeerId: String): List<PendingOutboundEntity>

    @Query("SELECT COUNT(*) FROM pending_outbound")
    fun observeCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: PendingOutboundEntity)

    @Query("UPDATE pending_outbound SET attempts = attempts + 1 WHERE id = :id")
    suspend fun incrementAttempts(id: String)

    @Query("DELETE FROM pending_outbound WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM pending_outbound WHERE messageId = :messageId")
    suspend fun deleteByMessageId(messageId: String)

    @Query("DELETE FROM pending_outbound WHERE conversationId = :conversationId")
    suspend fun deleteByConversation(conversationId: String)

    @Query("DELETE FROM pending_outbound")
    suspend fun clearAll()
}

@Database(
    entities = [
        ChatMessageEntity::class,
        SavedPeerEntity::class,
        GroupRoomEntity::class,
        PendingOutboundEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class EtherDatabase : RoomDatabase() {
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun savedPeerDao(): SavedPeerDao
    abstract fun groupRoomDao(): GroupRoomDao
    abstract fun pendingOutboundDao(): PendingOutboundDao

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

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `replyToMessageId` TEXT")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `replyToSenderName` TEXT")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `replyToPreview` TEXT")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `reactionsJson` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `isEdited` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `expiresAt` INTEGER")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_outbound` (
                        `id` TEXT NOT NULL,
                        `conversationId` TEXT NOT NULL,
                        `targetPeerId` TEXT NOT NULL,
                        `messageId` TEXT NOT NULL,
                        `packetJson` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `attempts` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pending_outbound_targetPeerId_createdAt` ON `pending_outbound` (`targetPeerId`, `createdAt`)"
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
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
