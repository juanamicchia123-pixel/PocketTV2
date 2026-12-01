package com.pockettv.launcher

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.GridLayoutManager
import com.pockettv.launcher.databinding.ActivityMainBinding
import com.pockettv.launcher.model.AppCatalog
import com.pockettv.launcher.model.StreamingApp
import com.pockettv.launcher.remote.RemoteAccessibilityService
import com.pockettv.launcher.remote.RemoteCommand
import com.pockettv.launcher.remote.RemoteCommandBus
import com.pockettv.launcher.remote.RemoteServerService
import com.pockettv.launcher.ui.AppCardAdapter
import com.pockettv.launcher.ui.RemoteDialogFragment
import com.pockettv.launcher.ui.TvGridSpacingDecoration
import com.pockettv.launcher.util.NetworkUtils

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: AppCardAdapter

    private var currentTab: Tab = Tab.STREAMING

    private enum class Tab { STREAMING, ALL_APPS }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            RemoteServerService.start(this)
        }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) {
                val pct = (level * 100) / scale
                binding.tvBattery.text = "$pct%"
            }
        }
    }

    private val remoteListener: (RemoteCommand) -> Unit = { command ->
        handleRemoteCommand(command)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        enableImmersiveTvMode()
        setupGrid()
        setupSidebar()
        ensureRemoteServiceRunning()
        selectTab(Tab.STREAMING)
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveTvMode()
        RemoteCommandBus.isLauncherForeground = true
        RemoteCommandBus.register(remoteListener)

        ContextCompat.registerReceiver(
            this,
            batteryReceiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        refreshNetworkAndStatus()
        loadCurrentTabApps()
    }

    override fun onPause() {
        RemoteCommandBus.isLauncherForeground = false
        RemoteCommandBus.unregister(remoteListener)
        runCatching { unregisterReceiver(batteryReceiver) }
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveTvMode()
    }

    private fun enableImmersiveTvMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, binding.root)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun ensureRemoteServiceRunning() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        RemoteServerService.start(this)
    }

    private fun setupGrid() {
        val spacingPx = (12 * resources.displayMetrics.density).toInt()
        val spanCount = if (resources.configuration.screenWidthDp >= 820) 4 else 3

        adapter = AppCardAdapter(
            onAppClick = { app -> launchAppOrPlayStore(app) },
            onAppFocused = { app ->
                binding.tvFocusedHint.text = if (app.isInstalled) {
                    "${app.name} · Presiona OK para abrir"
                } else {
                    "${app.name} · No instalada · Presiona OK para instalar desde Play Store"
                }
            }
        )

        binding.rvApps.layoutManager = GridLayoutManager(this, spanCount)
        binding.rvApps.addItemDecoration(TvGridSpacingDecoration(spacingPx))
        binding.rvApps.adapter = adapter
    }

    private fun setupSidebar() {
        binding.navStreaming.setOnClickListener { selectTab(Tab.STREAMING) }
        binding.navAllApps.setOnClickListener { selectTab(Tab.ALL_APPS) }
        binding.navRemote.setOnClickListener { showRemoteDialog() }
        binding.remoteUrlPill.setOnClickListener { showRemoteDialog() }
        binding.navAccessibility.setOnClickListener {
            Toast.makeText(
                this,
                "Activa 'PocketTV Control Remoto' para mover botones y puntero dentro de las apps",
                Toast.LENGTH_LONG
            ).show()
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        binding.navSettings.setOnClickListener {
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
    }

    private fun selectTab(tab: Tab) {
        currentTab = tab
        binding.navStreaming.isSelected = tab == Tab.STREAMING
        binding.navAllApps.isSelected = tab == Tab.ALL_APPS
        binding.tvSectionTitle.text = if (tab == Tab.STREAMING) {
            getString(R.string.subtitle_streaming)
        } else {
            getString(R.string.tab_all_apps)
        }
        loadCurrentTabApps()

        binding.rvApps.post {
            binding.rvApps.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
        }
    }

    private fun loadCurrentTabApps() {
        val apps = when (currentTab) {
            Tab.STREAMING -> AppCatalog.loadStreamingCatalog(this)
            Tab.ALL_APPS -> AppCatalog.loadAllInstalledApps(this)
        }
        adapter.submitList(apps)
    }

    private fun refreshNetworkAndStatus() {
        val a11yOn = RemoteAccessibilityService.isEnabled
        binding.navAccessibility.text = if (a11yOn) "Accesib.: ACTIVA" else "Accesib.: Activar"
        binding.navAccessibility.setTextColor(
            ContextCompat.getColor(
                this,
                if (a11yOn) R.color.tv_status_online else R.color.tv_status_warn
            )
        )

        val ip = NetworkUtils.getLocalIpv4Address()
        if (ip != null) {
            val url = "http://$ip:${RemoteCommandBus.serverPort}"
            binding.tvRemoteUrl.text = url
            binding.ivWifiStatus.setColorFilter(ContextCompat.getColor(this, R.color.tv_status_online))
            binding.tvSidebarStatus.text = if (a11yOn) {
                "Activo · Control total"
            } else {
                "Activo en red Wi-Fi"
            }
        } else {
            binding.tvRemoteUrl.text = getString(R.string.no_wifi_hint)
            binding.ivWifiStatus.setColorFilter(ContextCompat.getColor(this, R.color.tv_status_warn))
            binding.tvSidebarStatus.text = "Sin Wi-Fi"
        }
    }

    private fun showRemoteDialog() {
        if (supportFragmentManager.findFragmentByTag("remote_qr") == null) {
            RemoteDialogFragment().show(supportFragmentManager, "remote_qr")
        }
    }

    private fun launchAppOrPlayStore(app: StreamingApp) {
        launchByPackage(app.activePackage, app.name)
    }

    private fun launchByPackage(packageName: String, displayName: String? = null) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launchIntent)
        } else {
            val label = displayName ?: packageName
            Toast.makeText(this, "Abriendo Play Store para $label...", Toast.LENGTH_SHORT).show()
            val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
            )
            runCatching { startActivity(marketIntent) }
                .onFailure { runCatching { startActivity(webIntent) } }
        }
    }

    private fun openExternalUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            startActivity(intent)
        }.onFailure {
            Toast.makeText(this, "No se pudo abrir el enlace", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleRemoteCommand(command: RemoteCommand) {
        when (command) {
            is RemoteCommand.StatusNotice -> {
                binding.tvLastRemoteAction.text = "Remoto: ${command.message}"
            }
            is RemoteCommand.LaunchPackage -> {
                binding.tvLastRemoteAction.text = "Abriendo app..."
                launchByPackage(command.packageName)
            }
            is RemoteCommand.OpenUrl -> {
                binding.tvLastRemoteAction.text = "Abriendo enlace..."
                openExternalUrl(command.url)
            }
            is RemoteCommand.Key -> {
                binding.tvLastRemoteAction.text = "Remoto: ${command.key.uppercase()}"
                when (command.key) {
                    "tab_streaming" -> selectTab(Tab.STREAMING)
                    "tab_all" -> selectTab(Tab.ALL_APPS)
                    "home" -> {
                        (supportFragmentManager.findFragmentByTag("remote_qr") as? RemoteDialogFragment)?.dismiss()
                        selectTab(Tab.STREAMING)
                    }
                    "back" -> {
                        val dialog = supportFragmentManager.findFragmentByTag("remote_qr") as? RemoteDialogFragment
                        if (dialog != null) {
                            dialog.dismiss()
                        } else if (currentTab != Tab.STREAMING) {
                            selectTab(Tab.STREAMING)
                        }
                    }
                    "up" -> moveFocus(View.FOCUS_UP, KeyEvent.KEYCODE_DPAD_UP)
                    "down" -> moveFocus(View.FOCUS_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)
                    "left" -> moveFocus(View.FOCUS_LEFT, KeyEvent.KEYCODE_DPAD_LEFT)
                    "right" -> moveFocus(View.FOCUS_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT)
                    "ok" -> {
                        val dialog = supportFragmentManager.findFragmentByTag("remote_qr") as? RemoteDialogFragment
                        val focused = dialog?.dialog?.currentFocus ?: currentFocus
                        if (focused != null) {
                            focused.performClick()
                        } else {
                            binding.rvApps.findViewHolderForAdapterPosition(0)?.itemView?.let {
                                it.requestFocus()
                                it.performClick()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun moveFocus(direction: Int, keyCode: Int) {
        val dialog = supportFragmentManager.findFragmentByTag("remote_qr") as? RemoteDialogFragment
        if (dialog?.dialog != null) {
            dialog.dialog?.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            dialog.dialog?.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            return
        }

        val focused = currentFocus
        if (focused == null) {
            binding.rvApps.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
            return
        }

        val next = focused.focusSearch(direction)
        if (next != null) {
            next.requestFocus()
        } else {
            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }
}
