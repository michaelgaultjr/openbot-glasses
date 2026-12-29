package com.thegaultfamily.openbotglasses

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal object Live {
    val state = MutableStateFlow("Stopped")
    val photos = MutableStateFlow<Map<String, String>>(emptyMap())
    val receipts = MutableStateFlow<Map<String, String>>(emptyMap())
}

class LinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val servers = mutableListOf<AgentServer>()
    private lateinit var store: Store
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        val channel = NotificationChannel("servers", "Local servers", NotificationManager.IMPORTANCE_LOW)
        channel.setSound(null, null)
        channel.setShowBadge(false)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val open = PendingIntent.getActivity(this, 0, Intent(this, LinkActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, "servers")
            .setContentTitle("OpenBot Link").setContentText("Local agent servers running")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentIntent(open)
            .setOnlyAlertOnce(true).setLocalOnly(true).setOngoing(true).build())
        if (!store.enabled) { stopSelf(); return }
        Live.receipts.value = emptyMap()
        Live.photos.value = emptyMap()
        var binding = 0
        try {
            val config = store.load()
            for (agent in config.active()) {
                val bridge = if (agent.windowMs > 0) ReplyBridge(config.bridgeUrl, config.bridgeKey) else null
                val client = OpenBotClient(config.url, config.key, bridge, agent.windowMs, agent.leadMs)
                val report: (String) -> Unit = { state -> Live.receipts.update { it + (agent.id to state) } }
                val photo: (String) -> Unit = { state ->
                    val stamp = java.time.LocalTime.now().withNano(0).toString()
                    Live.photos.update { it + (agent.id to "$stamp · $state") }
                }
                val quick = if (agent.quick) QuickAssistant(agent, config.assistant, report, photo) else null
                val server = AgentServer(agent, report, quick, photo, client::deliver)
                servers.add(server)
                binding = agent.port
                server.bind()
                binding = 0
            }
            servers.forEach { server ->
                scope.launch {
                    try { server.serve() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { fail("Server stopped. Restart Link.") }
                }
            }
            Live.state.value = "Running on this phone · " + servers.size + if (servers.size == 1) " agent" else " agents"
        } catch (_: Exception) {
            fail(if (binding > 0) "Port $binding is busy. Stop the other server." else "Check your connection settings.")
        }
    }

    private fun fail(reason: String) {
        store.enabled = false
        Live.state.value = reason
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY
    override fun onDestroy() {
        scope.cancel()
        servers.forEach { it.close() }
        super.onDestroy()
    }
}
