package app.x360pocket.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** Dados gerais da última varredura (uma linha). */
@Entity(tableName = "varredura")
data class ScanMetaEntity(
    @PrimaryKey val id: Int = 1,
    val rootUri: String,
    val rootName: String,
    val scannedAt: Long,
    val filesAnalyzed: Long,
    val unexpected: String,
)

/** Um item por linha (evita linhas gigantes que estourariam a janela do cursor do SQLite). */
@Entity(tableName = "itens")
data class ItemRowEntity(
    @PrimaryKey val path: String,
    val ord: Int,
    val data: String,
)

@Entity(tableName = "nomes_manuais")
data class ManualNameEntity(@PrimaryKey val titleId: String, val name: String)

@Dao
abstract class ContentDao {
    @Query("SELECT * FROM varredura WHERE id = 1")
    abstract suspend fun meta(): ScanMetaEntity?

    @Query("SELECT * FROM itens ORDER BY ord")
    abstract suspend fun items(): List<ItemRowEntity>

    @Query("DELETE FROM itens")
    abstract suspend fun clearItems()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertItems(rows: List<ItemRowEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun saveMeta(meta: ScanMetaEntity)

    @Transaction
    open suspend fun replaceScan(meta: ScanMetaEntity, rows: List<ItemRowEntity>) {
        clearItems()
        insertItems(rows)
        saveMeta(meta)
    }

    @Query("SELECT * FROM nomes_manuais")
    abstract fun manualNames(): Flow<List<ManualNameEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun setName(entity: ManualNameEntity)

    @Query("DELETE FROM nomes_manuais WHERE titleId = :titleId")
    abstract suspend fun clearName(titleId: String)
}

@Database(
    entities = [ScanMetaEntity::class, ItemRowEntity::class, ManualNameEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class ContentDatabase : RoomDatabase() {
    abstract fun dao(): ContentDao
}
