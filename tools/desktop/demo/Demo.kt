// Runs both servers on this computer, so that other programs (VLC, curl) can try them.
package com.bspblueprint.paalam.demo

import com.bspblueprint.paalam.core.*
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress

fun main(args: Array<String>) {
    val lan = LanAddress(InetAddress.getByName(args[0]) as Inet4Address, 24, args[1])
    val root = File(args[2])
    val dlna = DlnaServer(lan, "Paalam test", MediaLibrary(listOf(Shared("Movies", File(root, "Movies")))))
    dlna.start()
    val ftp = FtpShare(lan, root, "paalam", "secret123", readOnly = true)
    ftp.start()
    println("READY ${dlna.baseUrl} ${ftp.url}")
    Thread.sleep(args[3].toLong() * 1000)
    ftp.stop()
    dlna.stop()
}
