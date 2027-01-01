package com.bspblueprint.paalam.core

import org.apache.ftpserver.ConnectionConfigFactory
import org.apache.ftpserver.DataConnectionConfigurationFactory
import org.apache.ftpserver.FtpServer
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.ftplet.Authentication
import org.apache.ftpserver.ftplet.AuthenticationFailedException
import org.apache.ftpserver.ftplet.DefaultFtplet
import org.apache.ftpserver.ftplet.FtpSession
import org.apache.ftpserver.ftplet.FtpletResult
import org.apache.ftpserver.ftplet.User
import org.apache.ftpserver.ftplet.UserManager
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.usermanager.UsernamePasswordAuthentication
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.ConcurrentLoginPermission
import org.apache.ftpserver.usermanager.impl.TransferRatePermission
import org.apache.ftpserver.usermanager.impl.WritePermission
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest

/**
 * A folder of the phone as an FTP server, so a PC on the same Wi-Fi can reach what is in it and nothing above it.
 *
 * Always needs a password, has no anonymous login, listens on one local network only, turns away
 * anyone outside that network, and allows passive transfers only. FTP itself is not encrypted.
 */
class FtpShare(
    private val lan: LanAddress,
    private val root: File,
    private val userName: String,
    private val password: String,
    private val readOnly: Boolean,
    private val port: Int = 2121,
) {
    private var server: FtpServer? = null

    val url: String get() = "ftp://${lan.host}:$port"

    fun start() {
        require(password.length >= 6) { "The FTP password needs at least 6 characters" }
        require(userName.isNotBlank() && !userName.equals("anonymous", ignoreCase = true)) { "Pick a user name" }
        require(root.isDirectory) { "The folder for the PC is gone. Choose another one." }
        val factory = FtpServerFactory()
        factory.userManager = SingleUser()
        factory.connectionConfig = ConnectionConfigFactory().apply {
            isAnonymousLoginEnabled = false
            maxLoginFailures = 3
            loginFailureDelay = 1000
            maxLogins = 8
            maxThreads = 8
        }.createConnectionConfig()
        val listener = ListenerFactory().apply {
            port = this@FtpShare.port
            serverAddress = lan.host
            idleTimeout = 600
            dataConnectionConfiguration = DataConnectionConfigurationFactory().apply {
                isActiveEnabled = false
                passiveAddress = lan.host
                passiveExternalAddress = lan.host
                isPassiveIpCheck = true
            }.createDataConnectionConfiguration()
        }
        factory.addListener("default", listener.createListener())
        factory.ftplets = mutableMapOf<String, org.apache.ftpserver.ftplet.Ftplet>(
            "lan" to object : DefaultFtplet() {
                override fun onConnect(session: FtpSession): FtpletResult {
                    val peer = (session.clientAddress as? InetSocketAddress)?.address
                    return if (peer != null && lan.isLocal(peer)) FtpletResult.DEFAULT else FtpletResult.DISCONNECT
                }
            },
        )
        server = factory.createServer().also { it.start() }
    }

    fun stop() {
        server?.stop()
        server = null
    }

    private fun user(): BaseUser = BaseUser().also {
        it.name = userName
        it.homeDirectory = root.absolutePath
        it.enabled = true
        it.maxIdleTime = 600
        it.authorities = buildList {
            if (!readOnly) add(WritePermission())
            add(ConcurrentLoginPermission(8, 8))
            add(TransferRatePermission(0, 0))
        }
    }

    private inner class SingleUser : UserManager {
        override fun getUserByName(name: String?): User? = if (name == userName) user() else null
        override fun getAllUserNames(): Array<String> = arrayOf(userName)
        override fun delete(name: String?) = Unit
        override fun save(user: User?) = Unit
        override fun doesExist(name: String?): Boolean = name == userName
        override fun getAdminName(): String = ""
        override fun isAdmin(name: String?): Boolean = false

        override fun authenticate(authentication: Authentication?): User {
            val a = authentication as? UsernamePasswordAuthentication ?: throw AuthenticationFailedException("Password needed")
            val nameOk = a.username == userName
            val passOk = MessageDigest.isEqual((a.password ?: "").toByteArray(), password.toByteArray())
            if (!nameOk || !passOk) throw AuthenticationFailedException("Wrong user name or password")
            return user()
        }
    }
}
