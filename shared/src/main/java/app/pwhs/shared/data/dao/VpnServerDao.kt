package app.pwhs.shared.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.pwhs.shared.data.entities.VpnServerEntry
import kotlinx.coroutines.flow.Flow

@Dao
interface VpnServerDao {

    @Query("SELECT * FROM vpn_servers ORDER BY provider COLLATE NOCASE, country COLLATE NOCASE, name COLLATE NOCASE")
    fun getAll(): Flow<List<VpnServerEntry>>

    @Query("SELECT * FROM vpn_servers")
    suspend fun getAllSync(): List<VpnServerEntry>

    @Query("SELECT * FROM vpn_servers WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): VpnServerEntry?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: VpnServerEntry)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<VpnServerEntry>)

    @Query("DELETE FROM vpn_servers WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM vpn_servers WHERE source = :source")
    suspend fun deleteBySource(source: String)

    @Query("SELECT COUNT(*) FROM vpn_servers")
    suspend fun count(): Int
}
