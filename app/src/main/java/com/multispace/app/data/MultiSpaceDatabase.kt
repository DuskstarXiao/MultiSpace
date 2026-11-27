package com.multispace.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "clone_instances")
data class CloneInstanceEntity(
    @PrimaryKey val instanceId: String,
    val clonePackageName: String,
    val targetPackageName: String,
    val displayName: String,
    val iconPath: String,
    val targetAbi: String,
    val apkMode: Int,
    val shellCoreVersion: Int,
    val isInstalled: Boolean,
    val isLocked: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val lastLaunchedAt: Long = 0L
)

@Entity(tableName = "clone_env_configs")
data class CloneEnvConfigEntity(
    @PrimaryKey val instanceId: String,
    val envMode: String = "MIRROR", // MIRROR | FINETUNE | CUSTOM
    val mockLocationEnabled: Boolean = false,
    val mockLatWgs84: Double = 31.230416,
    val mockLngWgs84: Double = 121.473701,
    val mockAltitude: Double = 15.0,
    val mockLocationLabel: String = "本机当前定位",
    val deviceMockEnabled: Boolean = false,
    val fakeBrand: String = "",
    val fakeManufacturer: String = "",
    val fakeModel: String = "",
    val fakeDevice: String = "",
    val fakeProduct: String = "",
    val fakeBoard: String = "",
    val fakeHardware: String = "",
    val fakeFingerprint: String = "",
    val fakeDisplay: String = "",
    val fakeBuildId: String = "",
    val fakeBuildType: String = "",
    val fakeBuildTags: String = "",
    val fakeAndroidId: String = "",
    val fakeAndroidRelease: String = "",
    val fakeIncremental: String = "",
    val fakeSecurityPatch: String = "",
    val fakeImei: String = "",
    val fakeImei2: String = "",
    val fakeSerial: String = "",
    val fakeMacAddress: String = "",
    val fakeSimOperator: String = "",
    val wifiMockEnabled: Boolean = false,
    val wifiProtectEnabled: Boolean = false,
    val fakeWifiSsid: String = "",
    val fakeWifiBssid: String = "",
    val fakeWifiIp: String = "192.168.1.108",
    val fakeWifiGateway: String = "192.168.1.1",
    val fakeWifiNetmask: String = "255.255.255.0",
    val fakeWifiDns: String = "223.5.5.5",
    val cameraProtectEnabled: Boolean = false,
    val cameraImagePath: String = "",
    val cameraImageLabel: String = "",
    val stepMockEnabled: Boolean = false,
    val stepMode: String = "FIXED",
    val stepTargetCount: Int = 8888,
    val stepMultiplier: Float = 2.0f,
    val stepAutoPerMin: Int = 90,
    val adBlockEnabled: Boolean = false,
    val adBlockSkipSplash: Boolean = true,
    val kernelMode: String = "STANDARD_V2",
    val routeWaypointsJson: String = "",
    val xposedModulesCsv: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "private_notes")
data class PrivateNoteEntity(
    @PrimaryKey val noteId: String,
    val title: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "locked_apps")
data class LockedAppEntity(
    @PrimaryKey val packageName: String,
    val appName: String,
    val hideNotification: Boolean = false,
    val locked: Boolean = true
)

@Entity(tableName = "vault_items")
data class VaultItemEntity(
    @PrimaryKey val itemId: String,
    val originalName: String,
    val mimeType: String,
    val encryptedFilePath: String,
    val sizeBytes: Long,
    val inTrash: Boolean = false,
    val importedAt: Long = System.currentTimeMillis()
)

@Dao
interface CloneDao {
    @Query("SELECT * FROM clone_instances ORDER BY createdAt DESC")
    fun observeAllClones(): Flow<List<CloneInstanceEntity>>

    @Query("SELECT * FROM clone_instances ORDER BY createdAt DESC")
    suspend fun getAllClones(): List<CloneInstanceEntity>

    @Query("SELECT * FROM clone_instances WHERE clonePackageName = :pkg LIMIT 1")
    suspend fun findByClonePackage(pkg: String): CloneInstanceEntity?

    @Query("SELECT COUNT(*) FROM clone_instances WHERE targetPackageName = :targetPkg")
    suspend fun countForTarget(targetPkg: String): Int

    @Query("SELECT clonePackageName FROM clone_instances WHERE targetPackageName = :targetPkg")
    suspend fun getClonePackagesForTarget(targetPkg: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertClone(entity: CloneInstanceEntity)

    @Query("UPDATE clone_instances SET isInstalled = :installed WHERE clonePackageName = :clonePkg")
    suspend fun setInstalled(clonePkg: String, installed: Boolean)

    @Query("UPDATE clone_instances SET lastLaunchedAt = :ts WHERE instanceId = :id")
    suspend fun markLaunched(id: String, ts: Long)

    @Delete
    suspend fun deleteClone(entity: CloneInstanceEntity)

    @Query("DELETE FROM clone_env_configs WHERE instanceId = :id")
    suspend fun deleteEnvConfig(id: String)

    @Query("SELECT * FROM clone_env_configs WHERE instanceId = :id LIMIT 1")
    suspend fun getEnvConfig(id: String): CloneEnvConfigEntity?

    @Query("SELECT * FROM clone_env_configs")
    fun observeAllEnvConfigs(): Flow<List<CloneEnvConfigEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEnvConfig(config: CloneEnvConfigEntity)
}

@Dao
interface PrivacyDao {
    @Query("SELECT * FROM locked_apps ORDER BY appName ASC")
    fun observeLockedApps(): Flow<List<LockedAppEntity>>

    @Query("SELECT * FROM locked_apps")
    suspend fun getAllLockedApps(): List<LockedAppEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLockedApp(entity: LockedAppEntity)

    @Query("DELETE FROM locked_apps WHERE packageName = :pkg")
    suspend fun removeLockedApp(pkg: String)

    @Query("SELECT * FROM vault_items WHERE inTrash = :inTrash ORDER BY importedAt DESC")
    fun observeVaultItems(inTrash: Boolean): Flow<List<VaultItemEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVaultItem(item: VaultItemEntity)

    @Delete
    suspend fun deleteVaultItem(item: VaultItemEntity)

    @Query("SELECT * FROM private_notes ORDER BY updatedAt DESC")
    fun observeNotes(): Flow<List<PrivateNoteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(note: PrivateNoteEntity)

    @Delete
    suspend fun deleteNote(note: PrivateNoteEntity)
}

@Database(
    entities = [
        CloneInstanceEntity::class,
        CloneEnvConfigEntity::class,
        LockedAppEntity::class,
        VaultItemEntity::class,
        PrivateNoteEntity::class
    ],
    version = 4,
    exportSchema = true
)
abstract class MultiSpaceDatabase : RoomDatabase() {
    abstract fun cloneDao(): CloneDao
    abstract fun privacyDao(): PrivacyDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `private_notes` (
                        `noteId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`noteId`)
                    )
                    """.trimIndent()
                )
                val envCols = listOf(
                    "envMode TEXT NOT NULL DEFAULT 'MIRROR'",
                    "fakeProduct TEXT NOT NULL DEFAULT ''",
                    "fakeDisplay TEXT NOT NULL DEFAULT ''",
                    "fakeBuildId TEXT NOT NULL DEFAULT ''",
                    "fakeBuildType TEXT NOT NULL DEFAULT ''",
                    "fakeBuildTags TEXT NOT NULL DEFAULT ''"
                )
                for (colDef in envCols) {
                    runCatching { db.execSQL("ALTER TABLE `clone_env_configs` ADD COLUMN $colDef") }
                }
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                runCatching {
                    db.execSQL("ALTER TABLE `clone_env_configs` ADD COLUMN `xposedModulesCsv` TEXT NOT NULL DEFAULT ''")
                }
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val cols = listOf(
                    "`fakeAndroidRelease` TEXT NOT NULL DEFAULT ''",
                    "`fakeIncremental` TEXT NOT NULL DEFAULT ''",
                    "`fakeSecurityPatch` TEXT NOT NULL DEFAULT ''",
                    "`fakeImei` TEXT NOT NULL DEFAULT ''",
                    "`fakeImei2` TEXT NOT NULL DEFAULT ''",
                    "`fakeSerial` TEXT NOT NULL DEFAULT ''",
                    "`fakeMacAddress` TEXT NOT NULL DEFAULT ''",
                    "`fakeSimOperator` TEXT NOT NULL DEFAULT ''",
                    "`wifiProtectEnabled` INTEGER NOT NULL DEFAULT 0",
                    "`fakeWifiIp` TEXT NOT NULL DEFAULT '192.168.1.108'",
                    "`fakeWifiGateway` TEXT NOT NULL DEFAULT '192.168.1.1'",
                    "`fakeWifiNetmask` TEXT NOT NULL DEFAULT '255.255.255.0'",
                    "`fakeWifiDns` TEXT NOT NULL DEFAULT '223.5.5.5'",
                    "`cameraProtectEnabled` INTEGER NOT NULL DEFAULT 0",
                    "`cameraImagePath` TEXT NOT NULL DEFAULT ''",
                    "`cameraImageLabel` TEXT NOT NULL DEFAULT ''",
                    "`stepMockEnabled` INTEGER NOT NULL DEFAULT 0",
                    "`stepMode` TEXT NOT NULL DEFAULT 'FIXED'",
                    "`stepTargetCount` INTEGER NOT NULL DEFAULT 8888",
                    "`stepMultiplier` REAL NOT NULL DEFAULT 2.0",
                    "`stepAutoPerMin` INTEGER NOT NULL DEFAULT 90",
                    "`adBlockEnabled` INTEGER NOT NULL DEFAULT 0",
                    "`adBlockSkipSplash` INTEGER NOT NULL DEFAULT 1",
                    "`kernelMode` TEXT NOT NULL DEFAULT 'STANDARD_V2'",
                    "`routeWaypointsJson` TEXT NOT NULL DEFAULT ''"
                )
                for (colDef in cols) {
                    runCatching { db.execSQL("ALTER TABLE `clone_env_configs` ADD COLUMN $colDef") }
                }
            }
        }

        fun create(context: Context): MultiSpaceDatabase =
            Room.databaseBuilder(context, MultiSpaceDatabase::class.java, "multispace.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
    }
}
