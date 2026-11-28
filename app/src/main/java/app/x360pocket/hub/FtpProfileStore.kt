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
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** [password] null = manter a senha atual. */
    fun save(profile: FtpProfile, password: String?) {
        val all = list().filter { it.id != profile.id } + profile
        val arr = JSONArray()
        all.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("name", it.name).put("host", it.host)
                    .put("port", it.port).put("user", it.user).put("base", it.basePath),
            )
        }
        val editor = prefs.edit().putString(KEY_LIST, arr.toString())
        if (password != null) editor.putString(pwKey(profile.id), SecretStore.encrypt(password))
        editor.apply()
    }

    fun delete(id: String) {
        val arr = JSONArray()
        list().filter { it.id != id }.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("name", it.name).put("host", it.host)
                    .put("port", it.port).put("user", it.user).put("base", it.basePath),
            )
        }
        prefs.edit().putString(KEY_LIST, arr.toString()).remove(pwKey(id)).apply()
    }

    /** Vazio se não houver senha salva ou se ela não puder ser decifrada. */
    fun password(id: String): String =
        prefs.getString(pwKey(id), null)?.let { SecretStore.decrypt(it) } ?: ""

    private fun pwKey(id: String) = "pw_$id"

    private companion object {
        const val KEY_LIST = "profiles"
    }
}
