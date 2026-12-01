package app.pwhs.blockadstv.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import app.pwhs.blockadstv.data.entities.PortRule
import kotlinx.coroutines.flow.Flow

@Dao
interface PortRuleDao {

    @Query("SELECT * FROM port_rules ORDER BY packageName ASC, direction ASC, portStart ASC")
    fun getAll(): Flow<List<PortRule>>

    @Query("SELECT * FROM port_rules WHERE isEnabled = 1 ORDER BY packageName ASC, portStart ASC")
    suspend fun getEnabledSnapshot(): List<PortRule>

    @Query("SELECT * FROM port_rules ORDER BY packageName ASC, portStart ASC")
    suspend fun getAllSnapshot(): List<PortRule>

    @Query("SELECT COUNT(*) FROM port_rules")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM port_rules WHERE isEnabled = 1")
    fun getEnabledCount(): Flow<Int>

    @Query("SELECT * FROM port_rules WHERE packageName = :packageName")
    fun getByPackage(packageName: String): Flow<List<PortRule>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rule: PortRule): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(rules: List<PortRule>)

    @Update
    suspend fun update(rule: PortRule)

    @Query("DELETE FROM port_rules WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM port_rules WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)

    @Query("DELETE FROM port_rules WHERE presetId != ''")
    suspend fun deletePresetRules()

    @Query("DELETE FROM port_rules")
    suspend fun deleteAll()
}
