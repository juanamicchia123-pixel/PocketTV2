package com.pockettv.launcher.remote

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

sealed class RemoteCommand {
    data class Key(val key: String) : RemoteCommand()
    data class LaunchPackage(val packageName: String) : RemoteCommand()
    data class OpenUrl(val url: String) : RemoteCommand()
    data class StatusNotice(val message: String) : RemoteCommand()
}

object RemoteCommandBus {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(RemoteCommand) -> Unit>()

    @Volatile
    var isLauncherForeground: Boolean = false

    @Volatile
    var serverPort: Int = 8080

    fun register(listener: (RemoteCommand) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun unregister(listener: (RemoteCommand) -> Unit) {
        listeners.remove(listener)
    }

    fun emit(command: RemoteCommand) {
        mainHandler.post {
            for (listener in listeners) {
                listener(command)
            }
        }
    }
}
