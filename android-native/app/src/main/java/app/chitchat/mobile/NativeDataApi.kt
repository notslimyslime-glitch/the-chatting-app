package app.chitchat.mobile

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.client.call.body
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.*
import java.util.UUID

data class NativePerson(val id:String,val username:String,val displayName:String,val avatarUrl:String?=null,val bannerUrl:String?=null,val bio:String="")
data class NativeFriend(val id:String,val userId:String,val requestedBy:String,val status:String,val person:NativePerson)
data class NativeStory(val id:String,val userId:String,val body:String,val background:String,val createdAt:String,val expiresAt:String,val person:NativePerson)
data class NativeReaction(val emoji:String,val count:Int,val mine:Boolean)
data class NativeReadStatus(val userId:String,val lastReadAt:String?)

class NativeDataApi(context: Context) {
    private val base=BuildConfig.SUPABASE_URL.trimEnd('/')
    private val key=BuildConfig.SUPABASE_PUBLISHABLE_KEY.trim()
    private val json=Json { ignoreUnknownKeys=true; explicitNulls=false }
    private val client=HttpClient(Android) {
        defaultRequest { header("apikey",key) }
        install(ContentNegotiation) { json(json) }
    }

    private suspend fun call(path:String, session:NativeSession, method:HttpMethod=HttpMethod.Get, body:JsonObject?=null, prefer:String?=null):String {
        val response=client.request(base+path) {
            this.method=method
            header("apikey",key)
            header(HttpHeaders.Authorization,"Bearer ${session.accessToken}")
            header(HttpHeaders.Accept,"application/json")
            if(prefer!=null) header("Prefer",prefer)
            if(body!=null){contentType(ContentType.Application.Json);setBody(body)}
        }
        val text=response.bodyAsText()
        if(!response.status.isSuccess()) throw IllegalStateException(errorMessage(text))
        return text
    }
    private fun errorMessage(text:String):String {
        val o=runCatching{Json.parseToJsonElement(text).jsonObject}.getOrNull()
        return o?.get("message")?.jsonPrimitive?.contentOrNull ?: o?.get("msg")?.jsonPrimitive?.contentOrNull ?: o?.get("error")?.jsonPrimitive?.contentOrNull ?: "Request failed. Please try again."
    }
    private fun JsonObject.person()=NativePerson(
        id=this["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        username=this["username"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        displayName=this["display_name"]?.jsonPrimitive?.contentOrNull ?: this["username"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        avatarUrl=this["avatar_url"]?.jsonPrimitive?.contentOrNull,
        bannerUrl=this["banner_url"]?.jsonPrimitive?.contentOrNull,
        bio=this["bio"]?.jsonPrimitive?.contentOrNull.orEmpty()
    )
    private fun encode(value:String)=value.encodeURLQueryComponent()

    suspend fun searchPeople(s:NativeSession,term:String):List<NativePerson>{
        val filter=if(term.isBlank()) "" else "&username=ilike.*${encode(term.trim().removePrefix("@"))}*"
        val rows=Json.parseToJsonElement(call("/rest/v1/profiles?select=id,username,display_name,avatar_url,banner_url,bio&id=neq.${s.userId}$filter&limit=30",s)).jsonArray
        return rows.map{it.jsonObject.person()}
    }
    suspend fun loadFriends(s:NativeSession):List<NativeFriend>{
        val rows=Json.parseToJsonElement(call("/rest/v1/friendships?select=*&or=(user_a.eq.${s.userId},user_b.eq.${s.userId})&order=updated_at.desc",s)).jsonArray
        if(rows.isEmpty()) return emptyList()
        val ids=rows.map{val o=it.jsonObject; if(o["user_a"]?.jsonPrimitive?.content==s.userId)o["user_b"]!!.jsonPrimitive.content else o["user_a"]!!.jsonPrimitive.content}.distinct()
        val people=Json.parseToJsonElement(call("/rest/v1/profiles?select=id,username,display_name,avatar_url,banner_url,bio&id=in.(${ids.joinToString(",")})",s)).jsonArray.associate{it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject.person()}
        return rows.mapNotNull { el ->
            val o=el.jsonObject
            val uid=if(o["user_a"]?.jsonPrimitive?.content==s.userId)o["user_b"]?.jsonPrimitive?.content else o["user_a"]?.jsonPrimitive?.content
            val person=uid?.let{people[it]}?:return@mapNotNull null
            NativeFriend(o["id"]!!.jsonPrimitive.content,uid,o["requested_by"]!!.jsonPrimitive.content,o["status"]!!.jsonPrimitive.content,person)
        }
    }
    suspend fun friendAction(s:NativeSession,personId:String,action:String,friendshipId:String?=null){
        when(action){
            "send"->{
                val pair=listOf(s.userId,personId).sorted()
                call("/rest/v1/friendships",s,HttpMethod.Post,buildJsonObject{put("user_a",pair[0]);put("user_b",pair[1]);put("requested_by",s.userId);put("status","pending")}, "return=minimal")
            }
            "accept"->call("/rest/v1/friendships?id=eq.${friendshipId}&status=eq.pending",s,HttpMethod.Patch,buildJsonObject{put("status","accepted");put("updated_at",java.time.Instant.now().toString())},"return=minimal")
            "cancel","remove","decline"->call("/rest/v1/friendships?id=eq.${friendshipId}",s,HttpMethod.Delete,null,"return=minimal")
        }
    }
    suspend fun createConversation(s:NativeSession,usernames:List<String>,groupName:String?=null):String {
        val clean=usernames.map{it.trim().removePrefix("@").lowercase()}.filter{it.isNotBlank()}.distinct()
        require(clean.isNotEmpty()){"Enter at least one username."}
        require(clean.none{it==s.email.substringBefore("@")}){"You can't add yourself to a chat."}
        val people=Json.parseToJsonElement(call("/rest/v1/profiles?select=id,username,display_name&username=in.(${clean.joinToString(",") { encode(it) }})",s)).jsonArray
        val found=people.map{it.jsonObject}
        val missing=clean.filterNot{name->found.any{it["username"]?.jsonPrimitive?.content==name}}
        require(missing.isEmpty()){"User not found: ${missing.joinToString(", ") { "@$it" }}"}
        if(found.size==1 && groupName.isNullOrBlank()){
            val other=found.first()["id"]!!.jsonPrimitive.content
            val own=Json.parseToJsonElement(call("/rest/v1/conversation_members?select=conversation_id,conversations!inner(type)&user_id=eq.${s.userId}&conversations.type=eq.direct",s)).jsonArray.map{it.jsonObject["conversation_id"]!!.jsonPrimitive.content}
            if(own.isNotEmpty()){
                val existing=Json.parseToJsonElement(call("/rest/v1/conversation_members?select=conversation_id&user_id=eq.$other&conversation_id=in.(${own.joinToString(",")})",s)).jsonArray.firstOrNull()
                if(existing!=null)return existing.jsonObject["conversation_id"]!!.jsonPrimitive.content
            }
        }
        val group=found.size>1 || !groupName.isNullOrBlank()
        val created=Json.parseToJsonElement(call("/rest/v1/conversations",s,HttpMethod.Post,buildJsonObject{
            put("type",if(group)"group" else "direct")
            if(group)put("title",groupName?.take(60)?.ifBlank{"New group"}?:"New group")
            put("created_by",s.userId)
        },"return=representation")).jsonArray.first().jsonObject
        val id=created["id"]!!.jsonPrimitive.content
        val members=buildJsonArray{
            add(buildJsonObject{put("conversation_id",id);put("user_id",s.userId)})
            found.forEach{p->add(buildJsonObject{put("conversation_id",id);put("user_id",p["id"]!!.jsonPrimitive.content)})}
        }
        val response=client.post("$base/rest/v1/conversation_members"){
            header("apikey",key);header(HttpHeaders.Authorization,"Bearer ${s.accessToken}");contentType(ContentType.Application.Json);header("Prefer","return=minimal");setBody(members)
        }
        val text=response.bodyAsText()
        if(!response.status.isSuccess())throw IllegalStateException(errorMessage(text))
        return id
    }
    suspend fun loadMutualFriends(s:NativeSession,targetUserId:String):List<NativePerson>{
        val response=call("/rest/v1/rpc/get_mutual_friends",s,HttpMethod.Post,buildJsonObject{put("target_user",targetUserId)})
        return Json.parseToJsonElement(response).jsonArray.map{it.jsonObject.person()}
    }
    suspend fun saveProfile(s:NativeSession,name:String,bio:String){
        call("/rest/v1/profiles?id=eq.${s.userId}",s,HttpMethod.Patch,buildJsonObject{put("display_name",name.trim().take(40));put("bio",bio.trim().take(160))},"return=minimal")
    }
    suspend fun uploadProfileImage(s:NativeSession,bytes:ByteArray,mime:String,column:String):String{
        val ext=when(mime){"image/png"->"png";"image/webp"->"webp";"image/gif"->"gif";else->"jpg"}
        val path="${s.userId}/$column/${UUID.randomUUID()}.$ext"
        val response=client.post("$base/storage/v1/object/profile-media/$path"){
            header("apikey",key);header(HttpHeaders.Authorization,"Bearer ${s.accessToken}");header("x-upsert","false");contentType(ContentType.parse(mime));setBody(bytes)
        }
        val text=response.bodyAsText()
        if(!response.status.isSuccess())throw IllegalStateException(errorMessage(text))
        val publicUrl="$base/storage/v1/object/public/profile-media/$path"
        call("/rest/v1/profiles?id=eq.${s.userId}",s,HttpMethod.Patch,buildJsonObject{put(column,publicUrl)},"return=minimal")
        return publicUrl
    }
    suspend fun loadStories(s:NativeSession):List<NativeStory>{
        val rows=Json.parseToJsonElement(call("/rest/v1/stories?select=id,user_id,body,background,created_at,expires_at&expires_at=gt.${encode(java.time.Instant.now().toString())}&order=created_at.desc&limit=60",s)).jsonArray
        if(rows.isEmpty())return emptyList()
        val ids=rows.map{it.jsonObject["user_id"]!!.jsonPrimitive.content}.distinct()
        val people=Json.parseToJsonElement(call("/rest/v1/profiles?select=id,username,display_name,avatar_url&id=in.(${ids.joinToString(",")})",s)).jsonArray.associate{it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject.person()}
        return rows.mapNotNull{el->val o=el.jsonObject;val uid=o["user_id"]!!.jsonPrimitive.content;val p=people[uid]?:return@mapNotNull null;NativeStory(o["id"]!!.jsonPrimitive.content,uid,o["body"]!!.jsonPrimitive.content,o["background"]?.jsonPrimitive?.contentOrNull?:"sage",o["created_at"]!!.jsonPrimitive.content,o["expires_at"]!!.jsonPrimitive.content,p)}
    }
    suspend fun createStory(s:NativeSession,body:String,background:String){
        require(body.trim().isNotEmpty()&&body.length<=240){"Story must be 1–240 characters."}
        require(loadStories(s).none { it.userId==s.userId }) { "You already have an active story. Delete it before posting another." }
        call("/rest/v1/stories",s,HttpMethod.Post,buildJsonObject{put("user_id",s.userId);put("body",body.trim());put("background",background)},"return=minimal")
    }
    suspend fun deleteStory(s:NativeSession,id:String){call("/rest/v1/stories?id=eq.$id&user_id=eq.${s.userId}",s,HttpMethod.Delete,null,"return=minimal")}
    suspend fun loadReadStatus(s:NativeSession,conversationId:String):List<NativeReadStatus>{
        val rows=Json.parseToJsonElement(call("/rest/v1/conversation_members?select=user_id,last_read_at&conversation_id=eq.$conversationId",s)).jsonArray
        return rows.map{el->val o=el.jsonObject;NativeReadStatus(o["user_id"]!!.jsonPrimitive.content,o["last_read_at"]?.jsonPrimitive?.contentOrNull)}
    }
    suspend fun loadReactions(s:NativeSession,messageId:String):List<NativeReaction>{
        val rows=Json.parseToJsonElement(call("/rest/v1/message_reactions?select=user_id,emoji&message_id=eq.$messageId",s)).jsonArray
        return rows.groupBy{it.jsonObject["emoji"]!!.jsonPrimitive.content}.map{(emoji,items)->NativeReaction(emoji,items.size,items.any{it.jsonObject["user_id"]?.jsonPrimitive?.content==s.userId})}
    }
    suspend fun toggleReaction(s:NativeSession,messageId:String,emoji:String){
        val filter="/rest/v1/message_reactions?message_id=eq.$messageId&user_id=eq.${s.userId}&emoji=eq.${encode(emoji)}"
        val existing=Json.parseToJsonElement(call(filter,s)).jsonArray.isNotEmpty()
        if(existing)call(filter,s,HttpMethod.Delete,null,"return=minimal")
        else call("/rest/v1/message_reactions",s,HttpMethod.Post,buildJsonObject{put("message_id",messageId);put("user_id",s.userId);put("emoji",emoji)},"return=minimal")
    }
    suspend fun editMessage(s:NativeSession,id:String,text:String){
        require(text.trim().isNotEmpty()){"A message can't be empty."}
        call("/rest/v1/messages?id=eq.$id&sender_id=eq.${s.userId}",s,HttpMethod.Patch,buildJsonObject{put("body",text.trim().take(10000));put("edited_at",java.time.Instant.now().toString())},"return=minimal")
    }
    suspend fun deleteMessage(s:NativeSession,id:String){call("/rest/v1/messages?id=eq.$id&sender_id=eq.${s.userId}",s,HttpMethod.Delete,null,"return=minimal")}
    suspend fun sendSticker(s:NativeSession,conversationId:String,sticker:String):NativeMessage{
        val response=call("/rest/v1/messages",s,HttpMethod.Post,buildJsonObject{put("conversation_id",conversationId);put("sender_id",s.userId);put("body",sticker);put("message_type","sticker")},"return=representation")
        return Json.parseToJsonElement(response).jsonArray.first().jsonObject.toMessage()
    }
    suspend fun sendMedia(s:NativeSession,conversationId:String,bytes:ByteArray,mime:String,kind:String,replyTo:String?=null):NativeMessage{
        require(bytes.size<=25*1024*1024){"Files must be under 25 MB."}
        val ext=if(kind=="video")"mp4" else when(mime){"image/png"->"png";"image/webp"->"webp";"image/gif"->"gif";else->"jpg"}
        val path="$conversationId/${s.userId}/${UUID.randomUUID()}.$ext"
        val upload=client.post("$base/storage/v1/object/chat-uploads/$path"){
            header("apikey",key);header(HttpHeaders.Authorization,"Bearer ${s.accessToken}");contentType(ContentType.parse(mime));setBody(bytes)
        }
        val uploadText=upload.bodyAsText()
        if(!upload.status.isSuccess())throw IllegalStateException(errorMessage(uploadText))
        val inserted=call("/rest/v1/messages",s,HttpMethod.Post,buildJsonObject{
            put("conversation_id",conversationId);put("sender_id",s.userId);put("body","");put("message_type",kind);put("attachment_url",path)
            if(replyTo!=null)put("reply_to_message_id",replyTo)
        },"return=representation")
        return Json.parseToJsonElement(inserted).jsonArray.first().jsonObject.toMessage()
    }
    suspend fun downloadMedia(s:NativeSession,path:String):ByteArray{
        val url=signedMediaUrl(s,path)
        val response=client.get(url)
        if(!response.status.isSuccess())throw IllegalStateException("Couldn't download this attachment.")
        return response.body<ByteArray>()
    }
    suspend fun signedMediaUrl(s:NativeSession,path:String):String{
        val response=call("/storage/v1/object/sign/chat-uploads/$path",s,HttpMethod.Post,buildJsonObject{put("expiresIn",3600)})
        val signed=Json.parseToJsonElement(response).jsonObject["signedURL"]?.jsonPrimitive?.contentOrNull.orEmpty()
        return if(signed.startsWith("http"))signed else "$base/storage/v1$signed"
    }
    suspend fun forwardMessage(s:NativeSession,message:NativeMessage,targetId:String){
        require(message.attachmentUrl==null) { "Forwarding media files isn't supported yet. Text and stickers can be forwarded." }
        call("/rest/v1/messages",s,HttpMethod.Post,buildJsonObject{put("conversation_id",targetId);put("sender_id",s.userId);put("body",message.body);put("message_type",message.messageType);if(message.attachmentUrl!=null)put("attachment_url",message.attachmentUrl)},"return=minimal")
    }
    private fun JsonObject.toMessage()=NativeMessage(
        id=this["id"]!!.jsonPrimitive.content,conversationId=this["conversation_id"]!!.jsonPrimitive.content,
        senderId=this["sender_id"]!!.jsonPrimitive.content,body=this["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        messageType=this["message_type"]?.jsonPrimitive?.contentOrNull?:"text",
        attachmentUrl=this["attachment_url"]?.jsonPrimitive?.contentOrNull,
        createdAt=this["created_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        editedAt=this["edited_at"]?.jsonPrimitive?.contentOrNull,
        replyToMessageId=this["reply_to_message_id"]?.jsonPrimitive?.contentOrNull
    )
}
