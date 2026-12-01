package com.pockettv.launcher.remote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import com.pockettv.launcher.MainActivity
import com.pockettv.launcher.R
import com.pockettv.launcher.model.AppCatalog
import com.pockettv.launcher.util.NetworkUtils
import org.json.JSONArray
import org.json.JSONObject

class RemoteServerService : Service() {

    companion object {
        private const val TAG = "RemoteServerService"
        private const val CHANNEL_ID = "pockettv_remote_channel"
        private const val NOTIFICATION_ID = 1001
        private const val CACHE_TTL_MS = 12_000L
        const val DEFAULT_PORT = 8080

        fun start(context: Context) {
            val intent = Intent(context, RemoteServerService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private var httpServer: RemoteHttpServer? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    @Volatile
    private var cachedStreamingJson: JSONArray? = null

    @Volatile
    private var cachedAllAppsJson: JSONArray? = null

    @Volatile
    private var lastCacheTimeMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        acquireWifiLock()
        startServer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ip = NetworkUtils.getLocalIpv4Address()
        val urlText = if (ip != null) "http://$ip:${RemoteCommandBus.serverPort}" else getString(R.string.no_wifi_hint)
        val notification = buildNotification(urlText)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        unregisterNsd()
        releaseWifiLock()
        httpServer?.stop()
        httpServer = null
        super.onDestroy()
    }

    private fun startServer() {
        if (httpServer != null) return
        try {
            val server = RemoteHttpServer(
                context = applicationContext,
                preferredPort = DEFAULT_PORT,
                statusProvider = ::buildStatusJson,
                onKeyCommand = ::handleKeyCommand,
                onCursorCommand = ::handleCursorCommand,
                onLaunchPackage = ::handleLaunchPackage,
                onCastUrl = ::handleCastUrl
            )
            val port = server.start()
            RemoteCommandBus.serverPort = port
            httpServer = server
            registerNsd(port)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start RemoteHttpServer", e)
        }
    }

    private fun acquireWifiLock() {
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "PocketTV:RemoteServerLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseWifiLock() {
        runCatching {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
            wifiLock = null
        }
    }

    private fun registerNsd(port: Int) {
        runCatching {
            val manager = getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            val info = NsdServiceInfo().apply {
                serviceName = "PocketTV"
                serviceType = "_http._tcp."
                setPort(port)
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) {
                    Log.i(TAG, "NSD registered: ${serviceInfo?.serviceName}")
                }
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
            }
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            nsdManager = manager
            nsdListener = listener
        }
    }

    private fun unregisterNsd() {
        val mgr = nsdManager
        val lst = nsdListener
        nsdManager = null
        nsdListener = null
        if (mgr != null && lst != null) {
            runCatching { mgr.unregisterService(lst) }
        }
    }

    private fun ensureAppCacheFresh() {
        val now = SystemClock.elapsedRealtime()
        if (cachedStreamingJson != null && cachedAllAppsJson != null && (now - lastCacheTimeMs) < CACHE_TTL_MS) {
            return
        }

        // Load metadata ONLY (loadIcons = false) so /api/status responds in <10ms on old phones
        val streamingApps = AppCatalog.loadStreamingCatalog(applicationContext, loadIcons = false)
        val streamingJson = JSONArray()
        for (app in streamingApps) {
            streamingJson.put(
                JSONObject()
                    .put("id", app.id)
                    .put("name", app.name)
                    .put("package", app.activePackage)
                    .put("installed", app.isInstalled)
                    .put("colorStart", String.format("#%06X", 0xFFFFFF and app.colorStart))
                    .put("colorEnd", String.format("#%06X", 0xFFFFFF and app.colorEnd))
            )
        }

        val allApps = AppCatalog.loadAllInstalledApps(applicationContext, loadIcons = false)
        val allJson = JSONArray()
        for (app in allApps) {
            allJson.put(
                JSONObject()
                    .put("name", app.name)
                    .put("package", app.activePackage)
            )
        }

        cachedStreamingJson = streamingJson
        cachedAllAppsJson = allJson
        lastCacheTimeMs = now
    }

    private fun buildStatusJson(): JSONObject {
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val volPercent = (curVol * 100) / maxVol
        val isMuted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            audio.isStreamMute(AudioManager.STREAM_MUSIC)
        } else {
            curVol == 0
        }

        ensureAppCacheFresh()

        val allIps = NetworkUtils.getAllLocalIpv4Addresses()
        val ipsJson = JSONArray()
        allIps.forEach { ipsJson.put(it) }

        return JSONObject()
            .put("ok", true)
            .put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("ip", allIps.firstOrNull() ?: "")
            .put("ips", ipsJson)
            .put("port", RemoteCommandBus.serverPort)
            .put("volume", volPercent)
            .put("muted", isMuted)
            .put("launcherForeground", RemoteCommandBus.isLauncherForeground)
            .put("accessibilityEnabled", RemoteAccessibilityService.isEnabled)
            .put("overlayEnabled", Settings.canDrawOverlays(applicationContext))
            .put("streaming", cachedStreamingJson ?: JSONArray())
            .put("apps", cachedAllAppsJson ?: JSONArray())
    }

    private fun handleCursorCommand(dx: Float, dy: Float, click: Boolean): JSONObject {
        val a11y = RemoteAccessibilityService.instance
        if (a11y == null) {
            return JSONObject()
                .put("ok", false)
                .put("message", "Activa Accesibilidad en PocketTV para usar el puntero dentro de apps")
        }

        val ok = if (click) {
            a11y.clickAtCursor()
        } else {
            a11y.moveCursor(dx, dy)
        }
        return JSONObject().put("ok", ok)
    }

    private fun handleKeyCommand(key: String): JSONObject {
        val normalized = key.lowercase()
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        return when (normalized) {
            "vol_up" -> {
                audio.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_RAISE,
                    AudioManager.FLAG_SHOW_UI
                )
                RemoteCommandBus.emit(RemoteCommand.StatusNotice("Volumen +"))
                JSONObject().put("ok", true).put("action", "vol_up")
            }
            "vol_down" -> {
                audio.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI
                )
                RemoteCommandBus.emit(RemoteCommand.StatusNotice("Volumen -"))
                JSONObject().put("ok", true).put("action", "vol_down")
            }
            "mute" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    audio.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_TOGGLE_MUTE,
                        AudioManager.FLAG_SHOW_UI
                    )
                }
                RemoteCommandBus.emit(RemoteCommand.StatusNotice("Silencio"))
                JSONObject().put("ok", true).put("action", "mute")
            }
            "play_pause" -> {
                sendMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                RemoteCommandBus.emit(RemoteCommand.StatusNotice("Play / Pausa"))
                JSONObject().put("ok", true).put("action", "play_pause")
            }
            "next" -> {
                sendMediaKey(audio, KeyEvent.KEYCODE_MEDIA_NEXT)
                RemoteCommandBus.emit(RemoteCommand.StatusNotice("Siguiente"))
                JSONObject().put("ok", true).put("action", "next")
            }
            "prev" -> {
                sendMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                RemoteCommandBus.emit(RemoteCommand.StatusNotice("Anterior"))
                JSONObject().put("ok", true).put("action", "prev")
            }
            "home" -> {
                val homeIntent = Intent(applicationContext, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                }
                val a11y = RemoteAccessibilityService.instance
                if (a11y != null) {
                    if (!a11y.launchIntent(homeIntent)) {
                        a11y.goHome()
                    }
                } else {
                    runCatching { startActivity(homeIntent) }
                }
                RemoteCommandBus.emit(RemoteCommand.Key("home"))
                JSONObject().put("ok", true).put("action", "home")
            }
            "recents" -> {
                val ok = RemoteAccessibilityService.instance?.openRecents() ?: false
                JSONObject().put("ok", ok).put(
                    "message",
                    if (ok) "Recientes" else "Activa Accesibilidad en PocketTV para usar Recientes"
                )
            }
            "back" -> {
                if (RemoteCommandBus.isLauncherForeground) {
                    RemoteCommandBus.emit(RemoteCommand.Key("back"))
                    JSONObject().put("ok", true).put("action", "back")
                } else {
                    val ok = RemoteAccessibilityService.instance?.goBack() ?: false
                    JSONObject().put("ok", ok).put(
                        "message",
                        if (ok) "Atrás" else "Activa Accesibilidad en PocketTV para usar Atrás dentro de apps"
                    )
                }
            }
            "up", "down", "left", "right" -> {
                if (RemoteCommandBus.isLauncherForeground) {
                    RemoteCommandBus.emit(RemoteCommand.Key(normalized))
                    JSONObject().put("ok", true).put("action", normalized)
                } else {
                    val a11y = RemoteAccessibilityService.instance
                    val ok = a11y?.navigateButton(normalized) ?: false
                    JSONObject().put("ok", ok).put(
                        "message",
                        if (ok) "" else "Activa Accesibilidad en PocketTV para mover botones dentro de apps"
                    )
                }
            }
            "ok" -> {
                if (RemoteCommandBus.isLauncherForeground) {
                    RemoteCommandBus.emit(RemoteCommand.Key("ok"))
                    JSONObject().put("ok", true).put("action", "ok")
                } else {
                    val a11y = RemoteAccessibilityService.instance
                    val ok = a11y?.clickCurrentTarget() ?: false
                    JSONObject().put("ok", ok).put(
                        "message",
                        if (ok) "" else "Activa Accesibilidad en PocketTV para pulsar botones dentro de apps"
                    )
                }
            }
            "scroll_up", "scroll_down", "scroll_left", "scroll_right" -> {
                val a11y = RemoteAccessibilityService.instance
                val ok = a11y?.performSwipe(normalized) ?: false
                JSONObject().put("ok", ok).put(
                    "message",
                    if (ok) "" else "Activa Accesibilidad en PocketTV para desplazar dentro de apps"
                )
            }
            "tab_streaming", "tab_all" -> {
                RemoteCommandBus.emit(RemoteCommand.Key(normalized))
                JSONObject().put("ok", true).put("action", normalized)
            }
            else -> JSONObject().put("ok", false).put("error", "Unknown key: $key")
        }
    }

    private fun handleLaunchPackage(packageName: String): JSONObject {
        if (RemoteCommandBus.isLauncherForeground) {
            RemoteCommandBus.emit(RemoteCommand.LaunchPackage(packageName))
            return JSONObject().put("ok", true).put("package", packageName)
        }

        val pm = packageManager
        val launchIntent = pm.getLaunchIntentForPackage(packageName)
        val targetIntent = launchIntent ?: Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
        )
        targetIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        val a11y = RemoteAccessibilityService.instance
        val launched = if (a11y != null) {
            a11y.launchIntent(targetIntent)
        } else {
            runCatching {
                startActivity(targetIntent)
                true
            }.getOrDefault(false)
        }

        return JSONObject()
            .put("ok", launched)
            .put("package", packageName)
            .put("installed", launchIntent != null)
            .put(
                "message",
                if (launched) "Abriendo app..." else "Vuelve a PocketTV o activa Accesibilidad/Superposición"
            )
    }

    private fun handleCastUrl(rawUrl: String): JSONObject {
        val normalized = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
            rawUrl
        } else {
            "https://$rawUrl"
        }

        if (RemoteCommandBus.isLauncherForeground) {
            RemoteCommandBus.emit(RemoteCommand.OpenUrl(normalized))
            return JSONObject().put("ok", true).put("url", normalized)
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val a11y = RemoteAccessibilityService.instance
        val launched = if (a11y != null) {
            a11y.launchIntent(intent)
        } else {
            runCatching {
                startActivity(intent)
                true
            }.getOrDefault(false)
        }

        return JSONObject().put("ok", launched).put("url", normalized)
    }

    private fun sendMediaKey(audio: AudioManager, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(urlText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tv_remote)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text, urlText))
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }
}
