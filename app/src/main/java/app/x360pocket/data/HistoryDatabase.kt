package app.x360pocket.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "operacoes")
data class OperationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,      // nome de OperationType
    val title: String,
    val status: String,    // nome de OperationStatus
    val message: String?,
    val startedAt: Long,
    val finishedAt: Long?,
)

@Dao
interface OperationDao {
    @Query("SELECT * FROM operacoes ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<OperationEntity>>

    @Insert
    suspend fun insert(entity: OperationEntity): Long

    @Query("UPDATE operacoes SET status = :status, message = :message, finishedAt = :finishedAt WHERE id = :id")
    suspend fun finish(id: Long, status: String, message: String?, finishedAt: Long)

    /** Operações que ficaram "em andamento" quando o processo morreu passam a "interrompidas". */
    @Query(
        "UPDATE operacoes SET status = 'INTERRUPTED', " +
            "message = 'Interrompida: o app foi encerrado durante a operação.', finishedAt = :now " +
            "WHERE status = 'RUNNING'"
    )
    suspend fun markRunningAsInterrupted(now: Long)

    @Query("DELETE FROM operacoes")
    suspend fun clear()
}

@Database(entities = [OperationEntity::class], version = 1, exportSchema = false)
abstract class HistoryDatabase : RoomDatabase() {
    abstract fun operationDao(): OperationDao
}
