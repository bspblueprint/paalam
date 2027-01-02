package com.bspblueprint.paalam

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import com.bspblueprint.paalam.ui.AppScaffold
import com.bspblueprint.paalam.ui.BrowserScreen
import com.bspblueprint.paalam.ui.FtpScreen
import com.bspblueprint.paalam.ui.HomeActions
import com.bspblueprint.paalam.ui.HomeScreen
import com.bspblueprint.paalam.ui.LocalThumbnails
import com.bspblueprint.paalam.ui.PaalamTheme
import com.bspblueprint.paalam.ui.SettingsScreen
import com.bspblueprint.paalam.ui.ShareScreen
import com.bspblueprint.paalam.ui.ShrinkDialog
import com.bspblueprint.paalam.ui.Tab

class MainActivity : ComponentActivity() {
    private val model get() = (application as PaalamApp).model

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PaalamTheme {
                CompositionLocalProvider(LocalThumbnails provides { entry -> Phone.thumbnail(applicationContext, entry) }) { App() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        model.resume()
    }

    override fun onStart() {
        super.onStart()
        model.sharing.visible = true
        model.transfers.opened()
    }

    override fun onStop() {
        model.sharing.visible = false
        super.onStop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        model.resume()
    }

    private fun askForFiles() {
        if (Build.VERSION.SDK_INT >= 30) {
            val mine = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
            runCatching { startActivity(mine) }.onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    @Composable
    private fun App() {
        val m = model
        val files = m.files.state
        val remote = m.remote.state

        val sharing = m.sharing.state.dlnaOn || m.sharing.state.ftpOn
        val working = sharing || m.shrinker.job != null || m.transfers.state.isBusy
        LaunchedEffect(working) {
            if (working && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            }
        }

        BackHandler(enabled = m.tab != Tab.FILES || files != null) {
            when {
                m.tab == Tab.FILES -> m.files.back()
                m.tab == Tab.FTP && remote != null -> m.remote.back()
                else -> m.tab = Tab.FILES
            }
        }

        AppScaffold(
            tab = m.tab,
            onTab = {
                m.tab = it
                if (it == Tab.SHARE) m.sharing.refresh()
            },
            job = m.job,
            onCancelJob = m::cancelJob,
            message = m.message,
            onDismissMessage = { m.message = null },
            shrinking = m.shrinker.job,
            onStopShrinking = m.shrinker::stop,
            transfers = m.transfers.state,
            onTransfers = m.transfers,
        ) { modifier ->
            when (m.tab) {
                Tab.FILES ->
                    if (files == null || !m.home.hasAccess) {
                        val actions = object : HomeActions by m {
                            override fun grantAccess() = askForFiles()
                        }
                        HomeScreen(m.home, actions, modifier)
                    } else {
                        BrowserScreen(files, m.files, modifier)
                    }
                Tab.FTP -> if (remote == null) FtpScreen(m.remote.sites, m.remote, modifier) else BrowserScreen(remote, m.remote, modifier)
                Tab.SHARE -> ShareScreen(m.sharing.state, m.sharing, modifier)
                Tab.SETTINGS -> SettingsScreen(m.settings, m, modifier)
            }
        }
        m.shrinker.ask?.let { ShrinkDialog(it, m.shrinker::dismiss, m.shrinker::start, m.shrinker::choose) }
    }
}
