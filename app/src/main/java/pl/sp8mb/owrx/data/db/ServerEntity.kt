package pl.sp8mb.owrx.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "servers")
data class ServerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** host, host:port or full ws[s]:// URL */
    val address: String,
    val username: String? = null,
    val password: String? = null,
    /** OpenWebRX admin panel credentials (for SDR/profile management) */
    val adminUser: String? = null,
    val adminPassword: String? = null,
    /** magic key for center-frequency changes (server's magic_key setting) */
    val magicKey: String? = null,
) {
    fun wsUrl(): String = ServerAddress.parse(address).let { (if (it.tls) "wss://" else "ws://") + it.base + "/ws/" }

    /** Base http(s) URL of the same server. */
    fun httpUrl(): String = ServerAddress.parse(address).let { (if (it.tls) "https://" else "http://") + it.base }
}

/** Adres wpisany przez użytkownika → TLS tak/nie + "host[:port][/ścieżka]" bez końcowego "/". */
internal data class ServerAddress(val tls: Boolean, val base: String) {
    companion object {
        private val SCHEME = Regex("^(wss?|https?)://", RegexOption.IGNORE_CASE)
        private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

        fun parse(raw: String): ServerAddress {
            // klawiatury telefonów lubią wstawić spację albo wielką literę ("Http://")
            val a = raw.filterNot { it.isWhitespace() }
            val scheme = SCHEME.find(a)
            val base = a.substring(scheme?.range?.let { it.last + 1 } ?: 0)
                .substringBefore('#').substringBefore('?')   // link skopiowany z przeglądarki (#freq=…,mod=…)
                .trimEnd('/').removeSuffix("/ws").trimEnd('/')
            val tls = when (scheme?.groupValues?.get(1)?.lowercase()) {
                "wss", "https" -> true
                "ws", "http" -> false
                else -> guessTls(base.substringBefore('/'))
            }
            return ServerAddress(tls, base)
        }

        private fun guessTls(hostPort: String): Boolean {
            if (hostPort.endsWith(":443")) return true
            if (hostPort.contains(':')) return false          // host:port -> cleartext OWRX
            val host = hostPort.lowercase()
            return !(
                IPV4.matches(host) || !host.contains('.') || host.endsWith(".local") ||
                    host.endsWith(".ampr.org")                // HAMNET: bez szyfrowania
                )
        }
    }
}

@Dao
interface ServerDao {
    @Query("SELECT * FROM servers ORDER BY name")
    fun all(): Flow<List<ServerEntity>>

    @Query("SELECT * FROM servers WHERE id = :id")
    suspend fun byId(id: Long): ServerEntity?

    @Upsert
    suspend fun upsert(server: ServerEntity): Long

    @Delete
    suspend fun delete(server: ServerEntity)
}
