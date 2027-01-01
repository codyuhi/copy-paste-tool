package online.codyuhi.copypastetool.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "sections",
    indices = [Index(value = ["name"], unique = false)]
)
data class SectionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val sortOrder: Int = 0,
    /** ID shared with the server. Empty until the first sync for data from before 1.2. */
    @ColumnInfo(defaultValue = "")
    val uid: String = UUID.randomUUID().toString(),
)

@Entity(
    tableName = "buttons",
    foreignKeys = [
        ForeignKey(
            entity = SectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sectionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["sectionId"])]
)
data class ButtonEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val sectionId: Long,
    val buttonName: String,
    val pasteValue: String,
    val sortOrder: Int = 0,
    val isFavorite: Boolean = false,
    /** ID shared with the server. Empty until the first sync for data from before 1.2. */
    @ColumnInfo(defaultValue = "")
    val uid: String = UUID.randomUUID().toString(),
)

/** The single row behind [online.codyuhi.copypastetool.data.sync.SyncState]. */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey
    val id: Int = 1,
    val userId: String,
    val revision: Long,
    val baseJson: String?,
)
