package app.chitchat.mobile

import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.url
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.send
import io.ktor.http.encodeURLQueryComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

class NativeRealtimeConnection internal constructor(
    private val socket: DefaultClientWebSocketSession,
    private val topic: String,
    private val userId: String
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun sendTyping(username: String) {
        socket.send(Frame.Text(envelope(
            "broadcast",
            buildJsonObject {
                put("event", "typing")
                put("payload", buildJsonObject {
                    put("user_id", userId)
                    put("username", username)
                })
            }
        )))
    }

    suspend fun listen(
        onNewData: suspend () -> Unit,
        onTyping: (String) -> Unit,
        onPresence: (Boolean) -> Unit
    ) {
        val heartbeat = CoroutineScope(Dispatchers.IO).launch {
            var ref = 3
            while (true) {
                delay(25_000)
                socket.send(Frame.Text(buildJsonObject {
                    put("topic", "phoenix")
                    put("event", "heartbeat")
                    put("payload", buildJsonObject {})
                    put("ref", (ref++).toString())
                }.toString()))
            }
        }
        try {
        for (frame in socket.incoming) {
            if (frame !is Frame.Text) continue
            val root = runCatching { json.parseToJsonElement(frame.data.decodeToString()).jsonObject }.getOrNull() ?: continue
            when (root["event"]?.jsonPrimitive?.contentOrNull) {
                "postgres_changes" -> onNewData()
                "broadcast" -> {
                    val payload = root["payload"]?.jsonObject
                    if (payload?.get("event")?.jsonPrimitive?.contentOrNull == "typing") {
                        val data = payload["payload"]?.jsonObject
                        if (data?.get("user_id")?.jsonPrimitive?.contentOrNull != userId) {
                            onTyping(data?.get("username")?.jsonPrimitive?.contentOrNull ?: "Someone")
                        }
                    }
                }
                "presence_state" -> {
                    val state = root["payload"]?.jsonObject
                    onPresence(state?.keys?.any { it != userId } == true)
                }
                "presence_diff" -> {
                    val payload = root["payload"]?.jsonObject
                    val joins = payload?.get("joins")?.jsonObject
                    val leaves = payload?.get("leaves")?.jsonObject
                    if (joins?.keys?.any { it != userId } == true) onPresence(true)
                    if (leaves?.keys?.any { it != userId } == true) onPresence(false)
                }
            }
        }
        } finally { heartbeat.cancel() }
    }

    suspend fun close() {
        runCatching { socket.send(Frame.Text(envelope("presence", buildJsonObject {
            put("event", "untrack")
            put("payload", buildJsonObject { put("user_id", userId) })
        }))) }
        runCatching { socket.close() }
    }

    private fun envelope(event: String, payload: JsonObject): String =
        buildJsonObject {
            put("topic", topic)
            put("event", event)
            put("join_ref", "1")
            put("payload", payload)
            put("ref", "2")
        }.toString()
}

class NativeRealtimeApi {
    private val base = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val key = BuildConfig.SUPABASE_PUBLISHABLE_KEY.trim()
    private val client = HttpClient(Android) { install(WebSockets) }

    suspend fun connect(session: NativeSession, conversationId: String): NativeRealtimeConnection {
        val websocketBase = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        val endpoint = "$websocketBase/realtime/v1/websocket?apikey=${key.encodeURLQueryComponent()}&vsn=1.0.0"
        val socket = client.webSocketSession { url(endpoint) }
        val topic = "realtime:conversation-live-$conversationId"
        val config = buildJsonObject {
            put("broadcast", buildJsonObject { put("ack", false); put("self", false) })
            put("presence", buildJsonObject { put("key", session.userId) })
            put("postgres_changes", buildJsonArray {
                add(buildJsonObject {
                    put("event", "*")
                    put("schema", "public")
                    put("table", "messages")
                    put("filter", "conversation_id=eq.$conversationId")
                })
                add(buildJsonObject {
                    put("event", "*")
                    put("schema", "public")
                    put("table", "message_reactions")
                })
                add(buildJsonObject {
                    put("event", "UPDATE")
                    put("schema", "public")
                    put("table", "conversation_members")
                    put("filter", "conversation_id=eq.$conversationId")
                })
            })
        }
        val join = buildJsonObject {
            put("topic", topic)
            put("event", "phx_join")
            put("payload", buildJsonObject {
                put("config", config)
                put("access_token", session.accessToken)
            })
            put("ref", "1")
        }
        socket.send(Frame.Text(join.toString()))
        val connection = NativeRealtimeConnection(socket, topic, session.userId)
        socket.send(Frame.Text(buildJsonObject {
            put("topic", topic)
            put("event", "presence")
            put("join_ref", "1")
            put("payload", buildJsonObject {
                put("event", "track")
                put("payload", buildJsonObject {
                    put("user_id", session.userId)
                    put("online_at", java.time.Instant.now().toString())
                })
            })
            put("ref", "2")
        }.toString()))
        return connection
    }
}
