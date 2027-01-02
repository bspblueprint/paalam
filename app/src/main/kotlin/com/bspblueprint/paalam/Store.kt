package com.bspblueprint.paalam

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.bspblueprint.paalam.core.FtpSite
import com.bspblueprint.paalam.core.SiteKind
import com.bspblueprint.paalam.core.Sort
import com.bspblueprint.paalam.core.SortBy
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Settings on the phone. Passwords and the token are locked with a key that never leaves the phone's key store. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("paalam", Context.MODE_PRIVATE)

    var showHidden: Boolean
        get() = prefs.getBoolean("hidden", false)
        set(v) = prefs.edit().putBoolean("hidden", v).apply()

    var grid: Boolean
        get() = prefs.getBoolean("grid", false)
        set(v) = prefs.edit().putBoolean("grid", v).apply()

    var sort: Sort
        get() = Sort(runCatching { SortBy.valueOf(prefs.getString("sortBy", "NAME")!!) }.getOrDefault(SortBy.NAME), prefs.getBoolean("sortUp", true))
        set(v) = prefs.edit().putString("sortBy", v.by.name).putBoolean("sortUp", v.ascending).apply()

    /** Null until the person has chosen. */
    var tvFolders: Set<String>?
        get() = prefs.getStringSet("tvFolders", null)?.toSet()
        set(v) = prefs.edit().putStringSet("tvFolders", v).apply()

    var addedFolders: Set<String>
        get() = prefs.getStringSet("addedFolders", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("addedFolders", v).apply()

    var photos: Boolean
        get() = prefs.getBoolean("photos", false)
        set(v) = prefs.edit().putBoolean("photos", v).apply()

    var readOnly: Boolean
        get() = prefs.getBoolean("readOnly", true)
        set(v) = prefs.edit().putBoolean("readOnly", v).apply()

    /** The one folder a PC can reach. Null for all of the internal storage. */
    var ftpFolder: String?
        get() = prefs.getString("ftpFolder", null)
        set(v) = prefs.edit().putString("ftpFolder", v).apply()

    val serverId: String
        get() = prefs.getString("udn", null) ?: ("uuid:" + UUID.randomUUID()).also { prefs.edit().putString("udn", it).apply() }

    var ftpUser: String
        get() = prefs.getString("ftpUser", "paalam")!!
        set(v) = prefs.edit().putString("ftpUser", v).apply()

    var ftpPassword: String
        get() = unlock(prefs.getString("ftpPassword", null)) ?: newPassword().also { ftpPassword = it }
        set(v) = prefs.edit().putString("ftpPassword", lock(v)).apply()

    var token: String
        get() = unlock(prefs.getString("token", null)).orEmpty()
        set(v) = prefs.edit().putString("token", if (v.isEmpty()) null else lock(v)).apply()

    var sites: List<FtpSite>
        get() {
            val array = JSONArray(prefs.getString("sites", "[]"))
            return (0 until array.length()).map {
                val o = array.getJSONObject(it)
                FtpSite(
                    o.optString("name"), o.getString("host"), o.getInt("port"), o.optString("user"), unlock(o.optString("password")).orEmpty(),
                    // Servers saved by older versions are all FTP.
                    runCatching { SiteKind.valueOf(o.optString("kind")) }.getOrDefault(SiteKind.FTP),
                    o.optString("folder"), unlock(o.optString("privateKey")).orEmpty(), o.optString("hostKey"), o.optString("id"),
                )
            }
        }
        set(v) {
            val array = JSONArray()
            v.forEach {
                array.put(
                    JSONObject().put("name", it.name).put("host", it.host).put("port", it.port).put("user", it.user).put("password", lock(it.password))
                        .put("kind", it.kind.name).put("folder", it.folder).put("hostKey", it.hostKey).put("id", it.id)
                        .put("privateKey", if (it.privateKey.isEmpty()) "" else lock(it.privateKey)),
                )
            }
            prefs.edit().putString("sites", array.toString()).apply()
        }

    fun newPassword(): String {
        val letters = "abcdefghjkmnpqrstuvwxyz23456789"
        val random = SecureRandom()
        return (1..10).map { letters[random.nextInt(letters.length)] }.joinToString("")
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("paalam", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder("paalam", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
            generateKey()
        }
    }

    private fun lock(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun unlock(text: String?): String? {
        if (text.isNullOrEmpty()) return null
        return runCatching {
            val bytes = Base64.decode(text, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12)) }
            String(cipher.doFinal(bytes, 12, bytes.size - 12))
        }.getOrNull()
    }
}
