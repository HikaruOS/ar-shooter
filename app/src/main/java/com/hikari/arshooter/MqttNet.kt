package com.hikari.arshooter

import android.os.Handler
import android.os.Looper
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.util.UUID

/**
 * Игра через интернет без своего сервера: общий брокер MQTT и код комнаты.
 * Все игроки подписываются на один канал, поэтому роутеры и NAT не мешают.
 */
class MqttNet(
    private val onMessage: (JSONObject) -> Unit,
    private val onStatus: (String) -> Unit
) {
    companion object {
        const val BROKER = "tcp://broker.hivemq.com:1883"
        fun topic(code: String): String = "arstrike/v2/" + code.trim()
    }

    private var client: MqttAsyncClient? = null
    private val main = Handler(Looper.getMainLooper())

    @Volatile var running = false
        private set
    var code: String = ""
        private set

    fun connect(roomCode: String): Boolean {
        val clean = roomCode.trim()
        if (clean.isEmpty()) {
            onStatus("Введи код комнаты")
            return false
        }
        return try {
            val id = "arstrike-" + UUID.randomUUID().toString().replace("-", "").take(10)
            val c = MqttAsyncClient(BROKER, id, MemoryPersistence())
            c.setCallback(object : MqttCallbackExtended {
                override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                    if (reconnect) {
                        try { c.subscribe(topic(code), 0) } catch (e: Exception) { }
                    }
                }

                override fun connectionLost(cause: Throwable?) {
                    main.post { onStatus("Связь прервалась, переподключаюсь") }
                }

                override fun messageArrived(topic: String?, message: MqttMessage?) {
                    val payload = message?.payload ?: return
                    try {
                        val obj = JSONObject(String(payload, Charsets.UTF_8))
                        main.post { onMessage(obj) }
                    } catch (e: Exception) {
                        // чужие сообщения в общем канале игнорируем
                    }
                }

                override fun deliveryComplete(token: IMqttDeliveryToken?) { }
            })
            val opts = MqttConnectOptions().apply {
                isAutomaticReconnect = true
                isCleanSession = true
                connectionTimeout = 10
                keepAliveInterval = 20
            }
            c.connect(opts).waitForCompletion(10000)
            c.subscribe(topic(clean), 0)
            client = c
            code = clean
            running = true
            onStatus("Комната " + clean + ": на связи")
            true
        } catch (e: Exception) {
            onStatus("Нет связи с сетью: " + (e.message ?: ""))
            false
        }
    }

    fun publish(o: JSONObject) {
        if (!running) return
        try {
            val c = client ?: return
            val msg = MqttMessage(o.toString().toByteArray(Charsets.UTF_8))
            msg.qos = 0
            c.publish(topic(code), msg)
        } catch (e: Exception) {
            // пропуск кадра сети не критичен
        }
    }

    fun stop() {
        running = false
        try {
            client?.disconnect()
            client?.close()
        } catch (e: Exception) {
            // уже отключены
        }
        client = null
    }
}
