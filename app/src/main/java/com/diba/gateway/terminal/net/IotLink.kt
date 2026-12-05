package com.diba.gateway.terminal.net

import android.util.Log
import com.diba.gateway.terminal.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallback
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttException
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.time.Instant

/**
 * Keeps the terminal connected to Azure IoT Hub over MQTT and hands each cloud-to-device command to [onCommand].
 *
 * Connects with the gateway id as device id and a SAS token signed with the gateway's secret key, first on port 8883
 * and, if that port is blocked, over WebSockets on 443. Tokens last an hour; the link reconnects with a new one before
 * the hub closes it. While connected, the gateway service shows the terminal as Connected and lets admins send commands.
 */
class IotLink(
    private val settings: Settings,
    private val onCommand: (IotHub.Command) -> Unit,
    /** Called when the hub refuses the key, so the configuration (and the key) can be fetched again. */
    private val onKeyRefused: () -> Unit,
    private val log: (title: String, detail: String) -> Unit
) {
    enum class State { OFF, CONNECTING, CONNECTED, RETRYING }

    private val _state = MutableStateFlow(State.OFF)
    val state: StateFlow<State> = _state
    private val _detail = MutableStateFlow("")
    val detail: StateFlow<String> = _detail

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null
    @Volatile private var connectedAt = 0L
    @Volatile private var useWebSockets = false

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) { run() }
    }

    /** Reconnects now, for example after the gateway id or the key changed. */
    fun restart() { wake.trySend(Unit) }

    private suspend fun run() {
        var backoff = 5_000L
        var portFailures = 0
        var announce = true   // log the next successful connect (not every hourly token renewal)
        var renewing = false
        while (currentCoroutineContext().isActive) {
            val host = settings.iotHost; val id = settings.gatewayId.trim(); val key = settings.secretKey
            if (host.isBlank() || id.isBlank() || !IotHub.isUsableKey(key)) {
                _state.value = State.OFF; _detail.value = "Waiting for the gateway configuration"
                announce = true; renewing = false
                withTimeoutOrNull(30_000) { wake.receive() }
                continue
            }
            val where = if (useWebSockets) "$host (port 443)" else host
            if (!renewing) { _state.value = State.CONNECTING; _detail.value = where }
            renewing = false
            var client: MqttClient? = null
            try {
                val lost = Channel<Throwable?>(Channel.CONFLATED)
                val uri = if (useWebSockets) "wss://$host:443/\$iothub/websocket" else "ssl://$host:8883"
                client = MqttClient(uri, id, MemoryPersistence())
                client.setCallback(object : MqttCallback {
                    override fun connectionLost(cause: Throwable?) { lost.trySend(cause) }
                    override fun messageArrived(topic: String, message: MqttMessage) { received(topic, message.payload) }
                    override fun deliveryComplete(token: IMqttDeliveryToken?) {}
                })
                val expires = System.currentTimeMillis() / 1000 + TOKEN_SECONDS
                val opts = MqttConnectOptions().apply {
                    mqttVersion = MqttConnectOptions.MQTT_VERSION_3_1_1
                    userName = IotHub.username(host, id)
                    password = IotHub.sasToken(host, id, key, expires).toCharArray()
                    // commands waiting in the hub's queue for this device are delivered once it subscribes
                    isCleanSession = true
                    keepAliveInterval = 60
                    connectionTimeout = 20
                    isAutomaticReconnect = false
                }
                client.connect(opts)
                client.subscribe(IotHub.c2dTopic(id), 1)
                connectedAt = System.currentTimeMillis()
                if (announce) log("Cloud link connected", where)
                announce = false
                _state.value = State.CONNECTED; _detail.value = where
                backoff = 5_000L; portFailures = 0

                // stay connected until the link drops, a reconnect is asked for, or the token is about to run out
                val renewIn = TOKEN_SECONDS * 1000L - RENEW_BEFORE_MS
                val reason = withTimeoutOrNull(renewIn) {
                    select<String> {
                        lost.onReceive { "lost: ${it?.message ?: "closed"}" }
                        wake.onReceive { "restart" }
                    }
                } ?: "token renewal"
                Log.i("Iot", "reconnecting ($reason)")
                when {
                    reason.startsWith("lost") -> {
                        _state.value = State.RETRYING; _detail.value = "Connection lost, reconnecting"
                        log("Cloud link lost", reason.removePrefix("lost: ")); announce = true
                    }
                    reason == "token renewal" -> renewing = true
                    else -> announce = true
                }
            } catch (e: MqttException) {
                Log.w("Iot", "connect failed: ${e.reasonCode} ${e.message}", e)
                _state.value = State.RETRYING; announce = true
                when (e.reasonCode.toShort()) {
                    MqttException.REASON_CODE_FAILED_AUTHENTICATION, MqttException.REASON_CODE_NOT_AUTHORIZED -> {
                        _detail.value = "The hub refused the key"
                        log("Cloud link refused", "The device key was not accepted, fetching the configuration again")
                        runCatching { onKeyRefused() }
                        backoff = maxOf(backoff, 60_000L)
                    }
                    else -> {
                        _detail.value = e.message ?: "Could not connect"
                        // port 8883 is often blocked on site networks; WebSockets go over 443 like any HTTPS call
                        if (!useWebSockets && ++portFailures >= 2) { useWebSockets = true; log("Cloud link", "Port 8883 unreachable, using port 443") }
                    }
                }
            } catch (t: Throwable) {
                Log.w("Iot", "link: $t")
                _state.value = State.RETRYING; _detail.value = t.message ?: t.javaClass.simpleName; announce = true
            } finally {
                client?.let { c -> runCatching { if (c.isConnected) c.disconnect(2_000) }; runCatching { c.close(true) } }
            }
            if (_state.value == State.RETRYING) {
                withTimeoutOrNull(backoff) { wake.receive() }
                backoff = (backoff * 2).coerceAtMost(300_000L)
            }
        }
    }

    private fun received(topic: String, payload: ByteArray) {
        val props = IotHub.topicProperties(topic)
        val cmd = IotHub.parseCommand(payload)
        if (cmd == null) { Log.i("Iot", "ignored message on $topic"); return }
        // a command whose expiry passed while the terminal was offline is not run
        props["\$.exp"]?.let { exp -> runCatching { Instant.parse(exp) }.getOrNull()?.let {
            if (it.isBefore(Instant.now())) { log("Cloud command expired", cmd.name); return }
        } }
        // door commands waiting in the hub while the terminal was offline arrive right after it connects;
        // opening the door minutes later would surprise whoever sent them, so those are dropped
        if (cmd.name in DOOR_COMMANDS && System.currentTimeMillis() - connectedAt < STALE_DOOR_MS) {
            log("Door command ignored", "It was sent while the terminal was offline")
            return
        }
        runCatching { onCommand(cmd) }.onFailure { Log.w("Iot", "command ${cmd.name}: $it") }
    }

    companion object {
        const val TOKEN_SECONDS = 3600L
        const val RENEW_BEFORE_MS = 5 * 60_000L
        const val STALE_DOOR_MS = 5_000L
        val DOOR_COMMANDS = setOf("open_door", "relay")
    }
}
