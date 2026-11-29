package app.x360pocket.hub

import android.content.Context
import app.x360pocket.storage.SecretStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Perfil de conexão a um console. A senha NÃO fica aqui: vai cifrada no Keystore, por id. */
data class FtpProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val host: String,
    val port: Int = 21,
    val user: String = "xbox",
    /** Raiz no servidor, ex.: "/Hdd1". Vazio = "/". */
    val basePath: String = "",
    val overwrite: Boolean = false,
    val verifyHash: Boolean = false,
    val rememberDownloadFolder: Boolean = false,
    val downloadFolder: String? = null,
)

class FtpProfileStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("ftp_profiles", Context.MODE_PRIVATE)

    fun list(): List<FtpProfile> {
        val raw = prefs.getString(KEY_LIST, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                FtpProfile(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    host = o.getString("host"),
                    port = o.optInt("port", 21),
                    user = o.optString("user", "xbox"),
                    basePath = o.optString("base", ""),
                    overwrite = o.optBoolean("overwrite"),
                    verifyHash = o.optBoolean("verifyHash"),
                    rememberDownloadFolder = o.optBoolean("rememberDownloadFolder"),
                    downloadFolder = o.optString("downloadFolder").takeIf { it.isNotBlank() },
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** [password] null = manter a senha atual. */
    @Synchronized
    fun save(profile: FtpProfile, password: String?) {
        val current = list()
        val previous = current.firstOrNull { it.id == profile.id }
        val all = current.filter { it.id != profile.id } + profile
        val arr = JSONArray()
        all.forEach { arr.put(encode(it, local = true)) }
        val editor = prefs.edit().putString(KEY_LIST, arr.toString())
        if (password != null) editor.putString(pwKey(profile.id), SecretStore.encrypt(password))
        else if (previous != null && (previous.host != profile.host || previous.port != profile.port ||
                previous.user != profile.user)) editor.remove(pwKey(profile.id))
        editor.apply()
    }

    @Synchronized
    fun delete(id: String) {
        val arr = JSONArray()
        list().filter { it.id != id }.forEach { arr.put(encode(it, local = true)) }
        prefs.edit().putString(KEY_LIST, arr.toString()).remove(pwKey(id)).apply()
    }

    /** Vazio se não houver senha salva ou se ela não puder ser decifrada. */
    fun password(id: String): String =
        prefs.getString(pwKey(id), null)?.let { SecretStore.decrypt(it) } ?: ""

    private fun encode(p: FtpProfile, local: Boolean) = JSONObject()
        .put("name", p.name).put("host", p.host).put("port", p.port)
        .put("user", p.user).put("base", p.basePath).put("overwrite", p.overwrite)
        .put("verifyHash", p.verifyHash).put("rememberDownloadFolder", p.rememberDownloadFolder).apply {
            if (local) put("id", p.id).put("downloadFolder", p.downloadFolder)
        }

    fun exportSettings(parallelism: Int): String {
        val profiles = JSONArray()
        list().forEach { profiles.put(encode(it, local = false)) }
        return JSONObject().put("format", "set360x-android-settings-1").put("parallelism", parallelism)
            .put("profiles", profiles).toString(2)
    }

    @Synchronized
    fun importSettings(raw: String): Pair<Int, Int> {
        val backup = JSONObject(raw)
        require(backup.getString("format") == "set360x-android-settings-1") { "Formato de backup inválido." }
        val parallel = backup.getInt("parallelism")
        require(parallel in 1..4) { "Limite de transferências inválido." }
        val profiles = backup.getJSONArray("profiles")
        require(profiles.length() <= 250) { "O backup tem mais de 250 perfis." }
        val incoming = (0 until profiles.length()).map { index ->
            val o = profiles.getJSONObject(index)
            FtpProfile(name = o.getString("name"), host = o.getString("host"), port = o.getInt("port"),
                user = o.getString("user"), basePath = o.getString("base"), overwrite = o.optBoolean("overwrite"),
                verifyHash = o.optBoolean("verifyHash"), rememberDownloadFolder = o.optBoolean("rememberDownloadFolder")).also {
                require(it.name.isNotBlank() && it.host.isNotBlank() && it.port in 1..65535 &&
                    listOf(it.name, it.host, it.user, it.basePath).all { text -> text.length <= 512 && text.none(Char::isISOControl) }) {
                    "Perfil inválido no backup."
                }
            }
        }
        val present = list()
        val combined = present.toMutableList()
        for (p in incoming) {
            if (combined.none { it.host.equals(p.host, ignoreCase = true) && it.port == p.port &&
                    it.user == p.user && it.basePath == p.basePath }) combined.add(p)
        }
        val array = JSONArray()
        combined.forEach { array.put(encode(it, local = true)) }
        require(prefs.edit().putString(KEY_LIST, array.toString()).commit()) { "Não foi possível salvar o backup." }
        return (combined.size - present.size) to parallel
    }

    private fun pwKey(id: String) = "pw_$id"

    private companion object {
        const val KEY_LIST = "profiles"
    }
}
