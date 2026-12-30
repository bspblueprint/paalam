package com.bspblueprint.paalam

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class Release(val number: Int, val version: String, val url: String, val sha256: String?)

/**
 * Newer versions come from this project's releases on GitHub. Android itself asks before it installs one,
 * and only accepts it when it is signed with the same key as the installed app.
 */
object Updater {
    private fun open(url: String, token: String, accept: String): HttpURLConnection {
        var address = url
        var auth = token
        repeat(5) {
            val c = URL(address).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "Paalam-app")
            c.setRequestProperty("Accept", accept)
            if (auth.isNotEmpty()) c.setRequestProperty("Authorization", "Bearer $auth")
            if (c.responseCode !in 301..308) return c
            val next = c.getHeaderField("Location") ?: throw IOException("GitHub sent no address")
            c.disconnect()
            if (!next.startsWith("https://")) throw IOException("Refusing an address that isn't secure")
            // The token is for GitHub only, never for the file host it forwards to.
            if (URL(next).host != URL(address).host) auth = ""
            address = next
        }
        throw IOException("Too many redirects")
    }

    fun newest(token: String): Release {
        val c = open("https://api.github.com/repos/${BuildConfig.REPO}/releases/latest", token, "application/vnd.github+json")
        try {
            when (c.responseCode) {
                200 -> Unit
                401 -> throw IOException("GitHub didn't accept the token")
                404 -> throw IOException(if (token.isEmpty()) "No release found. A private project needs a token." else "No release found yet")
                else -> throw IOException("GitHub answered ${c.responseCode}")
            }
            val o = JSONObject(c.inputStream.bufferedReader().readText())
            val tag = o.getString("tag_name")
            val files = o.getJSONArray("assets")
            val apk = (0 until files.length()).map { files.getJSONObject(it) }.firstOrNull { it.getString("name").endsWith(".apk") }
                ?: throw IOException("That release has no app file")
            return Release(
                tag.substringAfterLast('.').toIntOrNull() ?: throw IOException("Unknown version $tag"),
                tag.removePrefix("v"), apk.getString("url"),
                apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
            )
        } finally {
            c.disconnect()
        }
    }

    fun download(context: Context, release: Release, token: String): File {
        val file = File(context.cacheDir, "update.apk")
        val hash = MessageDigest.getInstance("SHA-256")
        val c = open(release.url, token, "application/octet-stream")
        try {
            if (c.responseCode != 200) throw IOException("GitHub answered ${c.responseCode}")
            c.inputStream.use { input ->
                file.outputStream().use { out ->
                    val part = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(part)
                        if (n < 0) break
                        out.write(part, 0, n)
                        hash.update(part, 0, n)
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        if (release.sha256 != null && hash.digest().joinToString("") { "%02x".format(it) } != release.sha256) {
            file.delete()
            throw IOException("The download was incomplete")
        }
        val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
        if (info?.packageName != context.packageName) {
            file.delete()
            throw IOException("That file isn't this app")
        }
        return file
    }

    /** False when Android still needs the person to allow installs from this app; the right settings page is opened. */
    fun install(context: Context, file: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(context.packageName) }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("paalam", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(context, id, Intent(context, UpdateReceiver::class.java), flags).intentSender)
        }
        return true
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val model = (context.applicationContext as PaalamApp).model
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> model.updateFailed(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android didn't install it")
        }
    }
}
