package app.chitchat.mobile

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.*
import java.util.Locale

data class NativeSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val userId: String,
    val email: String
)

data class NativeProfile(
    val id: String,
    val username: String,
    val displayName: String,
    val bio: String = "",
    val avatarUrl: String? = null,
    val bannerUrl: String? = null
)

data class ConversationPreview(
    val id: String,
    val title: String,
    val subtitle: String,
    val isGroup: Boolean,
    val unread: Boolean,
    val avatarUrl: String? = null,
    val lastMessageAt: String? = null
)

data class NativeMessage(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val body: String,
    val messageType: String,
    val attachmentUrl: String?,
    val createdAt: String,
    val editedAt: String?,
    val replyToMessageId: String? = null
)

class SupabaseApi(context: Context) {
    private val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val publishableKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY.trim().also {
        require(it.isNotEmpty()) { "Supabase publishable key is missing from this build." }
    }
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val client = HttpClient(Android) {
        // Supabase requires the project publishable key on every request.
        // Set it centrally so auth, REST and storage calls cannot accidentally omit it.
        defaultRequest {
            header("apikey", publishableKey.trim())
        }
        install(ContentNegotiation) { json(json) }
    }
    private val preferences = EncryptedSharedPreferences.create(
        context,
        "chitchat_secure_session",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun savedSession(): NativeSession? {
        val token = preferences.getString("access_token", null) ?: return null
        val refresh = preferences.getString("refresh_token", null) ?: return null
        val userId = preferences.getString("user_id", null) ?: return null
        return NativeSession(
            accessToken = token,
            refreshToken = refresh,
            expiresAt = preferences.getLong("expires_at", 0L),
            userId = userId,
            email = preferences.getString("email", "").orEmpty()
        )
    }

    private fun saveSession(session: NativeSession) {
        preferences.edit()
            .putString("access_token", session.accessToken)
            .putString("refresh_token", session.refreshToken)
            .putString("user_id", session.userId)
            .putString("email", session.email)
            .putLong("expires_at", session.expiresAt)
            .apply()
    }

    fun clearSession() {
        preferences.edit().clear().apply()
    }

    suspend fun restoreSession(): NativeSession? {
        val current = savedSession() ?: return null
        if (current.expiresAt > System.currentTimeMillis() / 1000L + 90L) return current
        return try {
            val response = client.post("$baseUrl/auth/v1/token?grant_type=refresh_token") {
                header("apikey", publishableKey)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("refresh_token", current.refreshToken) })
            }
            val body = response.bodyAsText()
            if (!response.status.isSuccess()) {
                clearSession()
                null
            } else {
                parseSession(Json.parseToJsonElement(body).jsonObject).also(::saveSession)
            }
        } catch (_: Exception) {
            current
        }
    }

    suspend fun signInOrCreate(usernameInput: String, password: String): NativeSession {
        val username = usernameInput.trim().lowercase(Locale.ROOT)
        require(username.matches(Regex("[a-z0-9_]{3,24}"))) {
            "Use 3 to 24 letters, numbers or underscores for your username."
        }
        require(password.length >= 8) { "Password must be at least 8 characters." }
        val email = "$username@users.chitchat.invalid"

        val login = client.post("$baseUrl/auth/v1/token?grant_type=password") {
            header("apikey", publishableKey)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("email", email)
                put("password", password)
            })
        }
        val loginText = login.bodyAsText()
        if (login.status.isSuccess()) {
            return parseSession(Json.parseToJsonElement(loginText).jsonObject).also(::saveSession)
        }

        val signup = client.post("$baseUrl/auth/v1/signup") {
            header("apikey", publishableKey)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("email", email)
                put("password", password)
                putJsonObject("data") {
                    put("username", username)
                    put("display_name", username)
                }
            })
        }
        val signupText = signup.bodyAsText()
        if (!signup.status.isSuccess()) {
            val message = errorMessage(signupText)
            throw IllegalStateException(
                if (message.contains("already", ignoreCase = true) || message.contains("registered", ignoreCase = true))
                    "That username already has an account. Check the password and try again."
                else message
            )
        }
        val signupJson = Json.parseToJsonElement(signupText).jsonObject
        if (signupJson["access_token"] == null) {
            throw IllegalStateException("Account created. This project requires email confirmation before sign-in.")
        }
        return parseSession(signupJson).also(::saveSession)
    }

    suspend fun ensureProfile(session: NativeSession): NativeProfile {
        val existingText = request(
            HttpMethod.Get,
            "/rest/v1/profiles?select=id,username,display_name,bio,avatar_url,banner_url&id=eq.${session.userId}",
            session
        )
        val existing = Json.parseToJsonElement(existingText).jsonArray.firstOrNull()?.jsonObject
        if (existing != null) return existing.toProfile()

        val metadataName = session.email.substringBefore('@').removeSuffix(".invalid")
        var candidate = metadataName.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() || it == '_' }.take(24)
        if (candidate.length < 3) candidate = "member"
        val takenText = request(
            HttpMethod.Get,
            "/rest/v1/profiles?select=username&username=eq.$candidate",
            session
        )
        if (Json.parseToJsonElement(takenText).jsonArray.isNotEmpty()) {
            candidate = candidate.take(18) + "_" + session.userId.take(5)
        }
        val createdText = request(
            HttpMethod.Post,
            "/rest/v1/profiles",
            session,
            buildJsonObject {
                put("id", session.userId)
                put("username", candidate)
                put("display_name", candidate)
            },
            prefer = "return=representation"
        )
        return Json.parseToJsonElement(createdText).jsonArray.first().jsonObject.toProfile()
    }

    suspend fun loadConversations(session: NativeSession): List<ConversationPreview> {
        val rowsText = request(
            HttpMethod.Get,
            "/rest/v1/conversation_members?select=conversation_id,last_read_at,conversations(id,type,title,created_at)&user_id=eq.${session.userId}&order=joined_at.desc",
            session
        )
        val rows = Json.parseToJsonElement(rowsText).jsonArray
        if (rows.isEmpty()) return emptyList()
        val ids = rows.mapNotNull { it.jsonObject["conversation_id"]?.jsonPrimitive?.content }.distinct()
        if (ids.isEmpty()) return emptyList()
        val filter = ids.joinToString(",")
        val members = Json.parseToJsonElement(request(
            HttpMethod.Get,
            "/rest/v1/conversation_members?select=conversation_id,user_id,last_read_at&conversation_id=in.($filter)",
            session
        )).jsonArray
        val otherIds = members.mapNotNull { it.jsonObject["user_id"]?.jsonPrimitive?.content }
            .filter { it != session.userId }.distinct()
        val profileMap = if (otherIds.isEmpty()) emptyMap() else {
            Json.parseToJsonElement(request(
                HttpMethod.Get,
                "/rest/v1/profiles?select=id,username,display_name,avatar_url&id=in.(${otherIds.joinToString(",")})",
                session
            )).jsonArray.associate { element ->
                val p = element.jsonObject
                p["id"]!!.jsonPrimitive.content to p
            }
        }
        val recent = Json.parseToJsonElement(request(
            HttpMethod.Get,
            "/rest/v1/messages?select=id,conversation_id,sender_id,body,message_type,created_at&conversation_id=in.($filter)&order=created_at.desc&limit=500",
            session
        )).jsonArray
        val latest = mutableMapOf<String, JsonObject>()
        recent.forEach { element ->
            val m = element.jsonObject
            val id = m["conversation_id"]?.jsonPrimitive?.content ?: return@forEach
            if (!latest.containsKey(id)) latest[id] = m
        }
        return rows.mapNotNull { element ->
            val row = element.jsonObject
            val conversationId = row["conversation_id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val conversation = row["conversations"]?.jsonObject ?: return@mapNotNull null
            val group = conversation["type"]?.jsonPrimitive?.content == "group"
            val otherId = members.firstOrNull { member ->
                member.jsonObject["conversation_id"]?.jsonPrimitive?.content == conversationId &&
                    member.jsonObject["user_id"]?.jsonPrimitive?.content != session.userId
            }?.jsonObject?.get("user_id")?.jsonPrimitive?.content
            val person = otherId?.let { profileMap[it] }
            val title = if (group) conversation["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "Group chat"
                else person?.get("display_name")?.jsonPrimitive?.contentOrNull
                    ?: person?.get("username")?.jsonPrimitive?.contentOrNull ?: "Conversation"
            val last = latest[conversationId]
            val lastSender = last?.get("sender_id")?.jsonPrimitive?.contentOrNull
            val lastAt = last?.get("created_at")?.jsonPrimitive?.contentOrNull
            val readAt = row["last_read_at"]?.jsonPrimitive?.contentOrNull
            val unread = last != null && lastSender != session.userId && (readAt == null || (lastAt ?: "") > readAt)
            val type = last?.get("message_type")?.jsonPrimitive?.contentOrNull
            var preview = when(type) {
                "image" -> "Photo"
                "video" -> "Video"
                "sticker" -> "Sticker"
                else -> last?.get("body")?.jsonPrimitive?.contentOrNull ?: "Start a conversation"
            }.replace("\\s+".toRegex(), " ").take(90)
            if (lastSender == session.userId) preview = "You: $preview"
            ConversationPreview(
                id = conversationId,
                title = title,
                subtitle = preview,
                isGroup = group,
                unread = unread,
                avatarUrl = person?.get("avatar_url")?.jsonPrimitive?.contentOrNull,
                lastMessageAt = lastAt
            )
        }
    }

    suspend fun loadMessages(session: NativeSession, conversationId: String): List<NativeMessage> {
        val response = request(
            HttpMethod.Get,
            "/rest/v1/messages?select=id,conversation_id,sender_id,body,message_type,attachment_url,created_at,edited_at,reply_to_message_id&conversation_id=eq.$conversationId&order=created_at.asc&limit=200",
            session
        )
        return Json.parseToJsonElement(response).jsonArray.map { element ->
            val row = element.jsonObject
            NativeMessage(
                id = row["id"]!!.jsonPrimitive.content,
                conversationId = row["conversation_id"]!!.jsonPrimitive.content,
                senderId = row["sender_id"]!!.jsonPrimitive.content,
                body = row["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                messageType = row["message_type"]?.jsonPrimitive?.contentOrNull ?: "text",
                attachmentUrl = row["attachment_url"]?.jsonPrimitive?.contentOrNull,
                createdAt = row["created_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                editedAt = row["edited_at"]?.jsonPrimitive?.contentOrNull,
                replyToMessageId = row["reply_to_message_id"]?.jsonPrimitive?.contentOrNull
            )
        }
    }

    suspend fun sendTextMessage(
        session: NativeSession,
        conversationId: String,
        text: String,
        replyToMessageId: String? = null
    ): NativeMessage {
        val clean = text.trim()
        require(clean.isNotEmpty()) { "Write a message first." }
        require(clean.length <= 10000) { "That message is too long." }
        val response = request(
            HttpMethod.Post,
            "/rest/v1/messages",
            session,
            buildJsonObject {
                put("conversation_id", conversationId)
                put("sender_id", session.userId)
                put("body", clean)
                put("message_type", "text")
                if (replyToMessageId != null) put("reply_to_message_id", replyToMessageId)
            },
            prefer = "return=representation"
        )
        return Json.parseToJsonElement(response).jsonArray.first().jsonObject.let { row ->
            NativeMessage(
                id = row["id"]!!.jsonPrimitive.content,
                conversationId = row["conversation_id"]!!.jsonPrimitive.content,
                senderId = row["sender_id"]!!.jsonPrimitive.content,
                body = row["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                messageType = row["message_type"]?.jsonPrimitive?.contentOrNull ?: "text",
                attachmentUrl = row["attachment_url"]?.jsonPrimitive?.contentOrNull,
                createdAt = row["created_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                editedAt = row["edited_at"]?.jsonPrimitive?.contentOrNull,
                replyToMessageId = row["reply_to_message_id"]?.jsonPrimitive?.contentOrNull
            )
        }
    }

    suspend fun markConversationRead(session: NativeSession, conversationId: String) {
        request(
            HttpMethod.Patch,
            "/rest/v1/conversation_members?conversation_id=eq.$conversationId&user_id=eq.${session.userId}",
            session,
            buildJsonObject { put("last_read_at", java.time.Instant.now().toString()) },
            prefer = "return=minimal"
        )
    }

    private suspend fun request(
        method: HttpMethod,
        path: String,
        session: NativeSession,
        body: JsonObject? = null,
        prefer: String? = null
    ): String {
        val response = client.request("$baseUrl$path") {
            this.method = method
            header("apikey", publishableKey)
            header(HttpHeaders.Authorization, "Bearer ${session.accessToken}")
            header(HttpHeaders.Accept, "application/json")
            if (prefer != null) header("Prefer", prefer)
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) throw IllegalStateException(errorMessage(text))
        return text
    }

    private fun parseSession(obj: JsonObject): NativeSession {
        val user = obj["user"]?.jsonObject ?: throw IllegalStateException("Supabase did not return a user.")
        val access = obj["access_token"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("Supabase did not return an access token.")
        val refresh = obj["refresh_token"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("Supabase did not return a refresh token.")
        val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
        return NativeSession(
            accessToken = access,
            refreshToken = refresh,
            expiresAt = System.currentTimeMillis() / 1000L + expiresIn,
            userId = user["id"]?.jsonPrimitive?.content ?: throw IllegalStateException("Missing account ID."),
            email = user["email"]?.jsonPrimitive?.contentOrNull.orEmpty()
        )
    }

    private fun errorMessage(text: String): String {
        val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
        return obj?.get("msg")?.jsonPrimitive?.contentOrNull
            ?: obj?.get("message")?.jsonPrimitive?.contentOrNull
            ?: obj?.get("error_description")?.jsonPrimitive?.contentOrNull
            ?: obj?.get("error")?.jsonPrimitive?.contentOrNull
            ?: "Something went wrong. Please try again."
    }

    private fun JsonObject.toProfile() = NativeProfile(
        id = this["id"]?.jsonPrimitive?.content.orEmpty(),
        username = this["username"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        displayName = this["display_name"]?.jsonPrimitive?.contentOrNull
            ?: this["username"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        bio = this["bio"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        avatarUrl = this["avatar_url"]?.jsonPrimitive?.contentOrNull,
        bannerUrl = this["banner_url"]?.jsonPrimitive?.contentOrNull
    )
}
