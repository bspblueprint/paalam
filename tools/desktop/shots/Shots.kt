// Draws the app's screens to PNG files on a plain computer, with made-up content.
package com.bspblueprint.paalam.shots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import com.bspblueprint.paalam.core.*
import com.bspblueprint.paalam.ui.*
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

private fun day(d: Int) = 1_798_000_000_000L - d * 86_400_000L
private fun folder(n: String, c: Int, d: Int) = Entry("/s/$n", n, true, 0, day(d), c)
private fun file(n: String, s: Long, d: Int) = Entry("/s/$n", n, false, s, day(d))

private val files = listOf(
    folder("Camera", 248, 1), folder("Courses", 6, 4), folder("Movies", 14, 9),
    file("Board bring-up notes.pdf", 2_400_000, 2), file("Family trip.mp4", 734_000_000, 3),
    file("kernel-logs.zip", 18_600_000, 5), file("Morning raga.mp3", 9_100_000, 12),
    file("Paalam-1.0.apk", 12_800_000, 0), file("Temple visit.jpg", 3_300_000, 20),
)

private fun shot(out: File, name: String, dark: Boolean, tab: Tab, job: JobState? = null, content: @Composable (Modifier) -> Unit) {
    val scene = ImageComposeScene(1080, 2280, Density(2.75f)) {
        PaalamTheme(dark) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                AppScaffold(tab, {}, job, {}, null, {}, content = content)
            }
        }
    }
    try {
        scene.render(0)
        val image = scene.render(1_000_000_000)
        File(out, "$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    } finally {
        scene.close()
    }
}

fun main(args: Array<String>) {
    val out = File(args[0]).apply { mkdirs() }
    val gb = 1_000_000_000L
    val home = HomeState(
        volumes = listOf(Volume("Internal storage", "/s", 128 * gb, 43 * gb)),
        categories = listOf(
            Category(Kind.IMAGE, "Images", 4210, 11 * gb), Category(Kind.VIDEO, "Videos", 386, 34 * gb), Category(Kind.AUDIO, "Audio", 912, 5 * gb),
            Category(Kind.DOCUMENT, "Docs", 204, gb), Category(Kind.ARCHIVE, "Archives", 31, 2 * gb), Category(Kind.APK, "APKs", 17, 600_000_000),
        ),
        sharing = "Sharing to TV is on",
    )
    val browser = BrowserState("Download", listOf(Crumb("Internal storage", "/s"), Crumb("Download", "/s/d")), files)
    val share = ShareState(
        reach = listOf(Reach("Wi-Fi", "192.168.1.23", "http://192.168.1.23:8895/tv.m3u", "ftp://192.168.1.23:2121", "http://192.168.1.23:8895")), dlnaOn = true,
        folders = listOf(TvFolder("Movies", "a", true), TvFolder("Camera", "b", true), TvFolder("Download", "c", false), TvFolder("Music", "d", false)),
        ftpOn = true, ftpFolder = "Camera", ftpPassword = "k7m2p9qx",
    )
    for (dark in listOf(false, true)) {
        val s = if (dark) "-dark" else ""
        shot(out, "1-home$s", dark, Tab.FILES) { HomeScreen(home, object : HomeActions {}, it) }
        shot(out, "2-files$s", dark, Tab.FILES) { BrowserScreen(browser, object : BrowserActions {}, it) }
        shot(out, "3-share$s", dark, Tab.SHARE) { ShareScreen(share, object : ShareActions {}, it) }
    }
    shot(out, "4-select", false, Tab.FILES, JobState("Copying 2 items", "Family trip.mp4", 410_000_000, 752_600_000)) {
        BrowserScreen(browser.copy(selected = setOf("/s/Family trip.mp4", "/s/kernel-logs.zip")), object : BrowserActions {}, it)
    }
    shot(out, "5-ftp", false, Tab.FTP) {
        FtpScreen(FtpState(listOf(FtpSite("NAS", "192.168.1.10", 445, "karuna", kind = SiteKind.SMB, folder = "media"), FtpSite("Build PC", "192.168.1.20", 22, "dev", kind = SiteKind.SFTP), FtpSite("Router USB drive", "192.168.1.1"))), object : FtpActions {}, it)
    }
    shot(out, "6-grid", true, Tab.FILES) { BrowserScreen(browser.copy(grid = true, clipboard = "2 items to copy"), object : BrowserActions {}, it) }
}
