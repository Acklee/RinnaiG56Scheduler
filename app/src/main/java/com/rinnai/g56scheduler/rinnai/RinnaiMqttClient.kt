package com.rinnai.g56scheduler.rinnai

import com.google.gson.Gson
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallback
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.io.Closeable
import java.nio.charset.StandardCharsets
import javax.net.ssl.SSLSocketFactory

/**
 * Direct MQTTS client for Rinnai Cloud (`ssl://mqtt.rinnai.com.cn:8883`).
 *
 * By default, this client omits the optional client-side `JA4` single-login broadcast packet
 * on `rinnai/SR/01/SR/<phone>/sys/` so it does NOT kick out the official 林内智家 app on the phone.
 */
class RinnaiMqttClient(
    private val phone: String,
    private val passwordMd5Upper: String,
    private val deviceMac: String,
    private val sendJa4Broadcast: Boolean = false,
    private val onTelemetryUpdate: (List<MqttIncomingEnl>) -> Unit = {},
    private val onTrace: (String) -> Unit = {}
) : Closeable {

    private val gson = Gson()
    private val sysTime = System.currentTimeMillis()
    private var client: MqttClient? = null

    fun connect() {
        val cleanPhone = phone.trim()
        val clientId = "a:rinnai:SR:01:SR:$cleanPhone:$sysTime"
        val userName = "a:rinnai:SR:01:SR:$cleanPhone"
        val mqttClient = MqttClient(BROKER_URL, clientId, MemoryPersistence())
        mqttClient.timeToWait = 12_000L

        mqttClient.setCallback(object : MqttCallback {
            override fun connectionLost(cause: Throwable?) {
                if (cause != null) {
                    onTrace("MQTT连接断开: ${cause.message}")
                }
            }

            override fun messageArrived(topic: String?, message: MqttMessage?) {
                val payload = message?.payload?.toString(StandardCharsets.UTF_8) ?: return
                onTrace("<- ${topic.orEmpty()} $payload")
                if (!payload.contains("\"enl\"")) return
                try {
                    val incoming = gson.fromJson(payload, MqttIncomingBean::class.java)
                    val enl = incoming?.enl.orEmpty()
                    if (enl.isNotEmpty() && (incoming?.ptn == "J00" || incoming?.ptn == "J03")) {
                        onTelemetryUpdate(enl)
                    }
                } catch (_: Throwable) {
                    // Ignore non-ENL control/system frames
                }
            }

            override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
        })

        val opts = MqttConnectOptions().apply {
            isCleanSession = true
            isAutomaticReconnect = false
            connectionTimeout = 10
            keepAliveInterval = 20
            socketFactory = SSLSocketFactory.getDefault()
            this.userName = userName
            this.password = passwordMd5Upper.toCharArray()
        }

        mqttClient.connect(opts)
        client = mqttClient

        val topics = arrayOf(
            topicOf(deviceMac, "inf"),
            topicOf(deviceMac, "res"),
            topicOf(deviceMac, "sys")
        )
        mqttClient.subscribe(topics, intArrayOf(1, 1, 1))

        if (sendJa4Broadcast) {
            val epochJson = gson.toJson(EpochPayload(ptn = "JA4", epoch = sysTime))
            mqttClient.publish(
                topicOf(cleanPhone, "sys"),
                MqttMessage(epochJson.toByteArray(StandardCharsets.UTF_8)).apply { qos = 1 }
            )
        }
        onTrace("MQTTS 已连接并订阅设备回执 ($deviceMac)")
    }

    fun requestSnapshot(classId: String) {
        val mqttClient = client ?: error("MQTT client not connected")
        val payload = gson.toJson(MqttBean.query(classId))
        val topic = topicOf(deviceMac, "get")
        onTrace("-> $topic $payload")
        mqttClient.publish(topic, MqttMessage(payload.toByteArray(StandardCharsets.UTF_8)).apply { qos = 1 })
    }

    fun sendCommand(authCode: String, classId: String, key: String, value: String) {
        val mqttClient = client ?: error("MQTT client not connected")
        val payload = gson.toJson(MqttBean.command(authCode, classId, key, value))
        val topic = topicOf(deviceMac, "set")
        onTrace("-> $topic $payload")
        mqttClient.publish(topic, MqttMessage(payload.toByteArray(StandardCharsets.UTF_8)).apply { qos = 1 })
    }

    override fun close() {
        val mqttClient = client
        client = null
        if (mqttClient != null) {
            try {
                if (mqttClient.isConnected) {
                    mqttClient.disconnectForcibly(1000, 1000)
                }
            } catch (_: Throwable) {
            }
            try {
                mqttClient.close()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        const val BROKER_URL = "ssl://mqtt.rinnai.com.cn:8883"

        fun topicOf(id: String, type: String): String = "rinnai/SR/01/SR/$id/$type/"
    }
}
