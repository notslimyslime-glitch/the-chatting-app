package app.chitchat.mobile

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val NativeInk=Color(0xFF0B0D0F)
private val NativePanel=Color(0xFF111517)
private val NativeRaised=Color(0xFF1A2021)
private val NativeSage=Color(0xFF9AB4A8)
private val NativeMuted=Color(0xFF899493)
private val NativeText=Color(0xFFEDF2EF)

@Composable
fun NativeChitChatApp(api:SupabaseApi) {
    val context= LocalContext.current
    val data= remember { NativeDataApi(context) }
    val realtimeApi= remember { NativeRealtimeApi() }
    val appearancePrefs= remember { context.getSharedPreferences("chitchat-appearance",Context.MODE_PRIVATE) }
    val scope= rememberCoroutineScope()
    var session by remember { mutableStateOf<NativeSession?>(null) }
    var profile by remember { mutableStateOf<NativeProfile?>(null) }
    var chats by remember { mutableStateOf<List<ConversationPreview>>(emptyList()) }
    var friends by remember { mutableStateOf<List<NativeFriend>>(emptyList()) }
    var stories by remember { mutableStateOf<List<NativeStory>>(emptyList()) }
    var tab by remember { mutableStateOf("Chats") }
    var activeChat by remember { mutableStateOf<ConversationPreview?>(null) }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var notice by remember { mutableStateOf("") }
    var selectedStory by remember { mutableStateOf<NativeStory?>(null) }
    var selectedPerson by remember { mutableStateOf<NativePerson?>(null) }
    var createStoryOpen by remember { mutableStateOf(false) }
    var lightTheme by remember { mutableStateOf(appearancePrefs.getBoolean("light",false)) }
    var customTheme by remember { mutableStateOf(appearancePrefs.getBoolean("customTheme",false)) }
    var customBgHex by remember { mutableStateOf(appearancePrefs.getString("customBgHex","#0B0D0F") ?: "#0B0D0F") }
    var accent by remember { mutableStateOf(runCatching { Color(android.graphics.Color.parseColor(appearancePrefs.getString("accentHex","#9AB4A8"))) }.getOrDefault(Color(0xFF9AB4A8))) }
    var density by remember { mutableStateOf(appearancePrefs.getBoolean("dense",false)) }
    var font by remember { mutableStateOf(appearancePrefs.getString("font","System") ?: "System") }
    var bubbleStyle by remember { mutableStateOf(appearancePrefs.getString("bubbleStyle","soft") ?: "soft") }
    var messageSize by remember { mutableStateOf(appearancePrefs.getString("messageSize","normal") ?: "normal") }
    var wallpaperHex by remember { mutableStateOf(appearancePrefs.getString("wallpaperHex","#0B0D0F") ?: "#0B0D0F") }
    var bubbleHex by remember { mutableStateOf(appearancePrefs.getString("bubbleHex","#283B32") ?: "#283B32") }
    var iconStyle by remember { mutableStateOf(appearancePrefs.getString("iconStyle","outline") ?: "outline") }
    var navOrder by remember { mutableStateOf(appearancePrefs.getString("navOrder","default") ?: "default") }
    var reduceMotion by remember { mutableStateOf(appearancePrefs.getBoolean("reduceMotion",false)) }

    fun reload(s:NativeSession) {
        scope.launch {
            try {
                chats=api.loadConversations(s)
                friends=data.loadFriends(s)
                stories=data.loadStories(s)
                profile=api.ensureProfile(s)
            } catch(e:Exception){notice=e.message ?: "Couldn't refresh Chit Chat."}
        }
    }
    LaunchedEffect(Unit) {
        try {
            val restored=api.restoreSession()
            if(restored!=null){session=restored;profile=api.ensureProfile(restored);chats=api.loadConversations(restored);friends=data.loadFriends(restored);stories=data.loadStories(restored)}
        } catch(e:Exception){notice=e.message ?: "Couldn't restore session."}
        finally{loading=false}
    }

    val bg=when{lightTheme->Color(0xFFF4F5F3);customTheme->Color(android.graphics.Color.parseColor(customBgHex));else->NativeInk}
    val panel=if(lightTheme)Color.White else NativePanel
    val raised=if(lightTheme)Color(0xFFE8ECE8) else NativeRaised
    val fg=if(lightTheme)Color(0xFF151A18) else NativeText
    val muted=if(lightTheme)Color(0xFF68746C) else NativeMuted
    val primary=accent
    val mainNav=when(navOrder){"profile-first"->listOf("Profile","Chats","Search");"search-first"->listOf("Search","Chats","Profile");else->listOf("Chats","Search","Profile")}
    val navItems=mainNav+listOf("Friends","Settings")

    MaterialTheme(colorScheme=if(lightTheme) lightColorScheme(background=bg,surface=panel,primary=primary,onPrimary=Color.Black,onBackground=fg,onSurface=fg,secondary=muted) else darkColorScheme(background=bg,surface=panel,primary=primary,onPrimary=Color.Black,onBackground=fg,onSurface=fg,secondary=muted)) {
        if(loading) {
            Box(Modifier.fillMaxSize().background(bg),contentAlignment=Alignment.Center){Column(horizontalAlignment=Alignment.CenterHorizontally){BrandMark();Spacer(Modifier.height(14.dp));CircularProgressIndicator(color=primary,strokeWidth=2.dp);Text("Getting things ready",color=muted,fontSize=12.sp)}}
        } else if(session==null) {
            NativeLogin(busy,notice,fg,muted,panel,primary){u,p->scope.launch{busy=true;notice="";try{val s=api.signInOrCreate(u,p);session=s;profile=api.ensureProfile(s);reload(s)}catch(e:Exception){notice=e.message ?: "Sign in failed."}finally{busy=false}}}
        } else if(activeChat!=null) {
            NativeFullChat(api,data,realtimeApi,session!!,activeChat!!,chats,fg,muted,panel,raised,primary,bubbleStyle,bubbleHex,messageSize,font,Color(android.graphics.Color.parseColor(wallpaperHex)),{activeChat=null;reload(session!!)},{notice=it})
        } else {
            Scaffold(containerColor=bg,bottomBar={
                NavigationBar(containerColor=panel,tonalElevation=0.dp) {
                    navItems.forEach { name->
                        NavigationBarItem(selected=tab==name,onClick={tab=name;if(name=="Friends"||name=="Chats")reload(session!!)},icon={Text(when(name){"Chats"->when(iconStyle){"solid"->"●";"minimal"->"·";else->"◌"};"Search"->when(iconStyle){"solid"->"⌕";"minimal"->"⌕";else->"⌕"};"Friends"->when(iconStyle){"solid"->"♣";"minimal"->"♧";else->"♧"};"Profile"->when(iconStyle){"solid"->"●";"minimal"->"○";else->"◎"};else->"⚙"},fontSize=18.sp,color=if(tab==name)primary else muted)},label={Text(name,fontSize=9.sp,fontWeight=if(tab==name)FontWeight.SemiBold else FontWeight.Normal)},colors=NavigationBarItemDefaults.colors(selectedIconColor=primary,selectedTextColor=primary,indicatorColor=raised,unselectedIconColor=muted,unselectedTextColor=muted))
                    }
                }
            }) { padding->
                Column(Modifier.fillMaxSize().background(bg).padding(padding)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically){
                        BrandMark(34);Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)){Text(when(tab){"Chats"->"Messages";"Search"->"Find people";"Friends"->"Friends & requests";"Profile"->"Your profile";else->"Appearance"},fontSize=18.sp,fontWeight=FontWeight.SemiBold,color=fg);Text("CHIT CHAT",fontSize=8.sp,letterSpacing=1.8.sp,color=muted)}
                        if(tab=="Chats") { Row(verticalAlignment=Alignment.CenterVertically) { TextButton(onClick={tab="Alerts"}){Text("♧ ${friends.count{(it.status=="pending"&&it.requestedBy!=session!!.userId)||(it.status=="accepted"&&it.requestedBy==session!!.userId)}}",color=primary)};TextButton(onClick={reload(session!!);notice="Refreshing..."}){Text("↻",color=primary)} } }
                    }
                    when(tab){
                        "Chats"->NativeInbox(chats,stories,session!!.userId,density,fg,muted,panel,raised,primary,onOpen={activeChat=it},onStory={story->selectedStory=story},onAddStory={createStoryOpen=true},onNewChat={tab="Search"})
                        "Search"->NativeSearch(data,session!!,friends,fg,muted,panel,raised,primary,onAction={person,action,friendId->scope.launch{try{data.friendAction(session!!,person.id,action,friendId);friends=data.loadFriends(session!!);notice=when(action){"send"->"Friend request sent";"accept"->"Request accepted";else->"Updated"} }catch(e:Exception){notice=e.message?: "Action failed."}}},onMessage={person->scope.launch{try{val id=data.createConversation(session!!,listOf(person.username));reload(session!!);activeChat=chats.firstOrNull{it.id==id} ?: api.loadConversations(session!!).firstOrNull{it.id==id};if(activeChat==null)notice="Chat created. Refresh your inbox."}catch(e:Exception){notice=e.message?: "Couldn't start chat."}}},onGroup={names,title->scope.launch{try{data.createConversation(session!!,names,title);reload(session!!);tab="Chats";notice="Group created."}catch(e:Exception){notice=e.message?: "Couldn't create group."}}},onProfile={selectedPerson=it})
                        "Friends"->NativeFriends(friends,session!!.userId,fg,muted,panel,raised,primary,onAction={friend,action->scope.launch{try{data.friendAction(session!!,friend.person.id,action,friend.id);friends=data.loadFriends(session!!);notice="Friends updated."}catch(e:Exception){notice=e.message?: "Action failed."}}},onMessage={person->scope.launch{try{val id=data.createConversation(session!!,listOf(person.username));chats=api.loadConversations(session!!);activeChat=chats.firstOrNull{it.id==id};if(activeChat==null)notice="Chat created. Open it from Messages."}catch(e:Exception){notice=e.message?: "Couldn't open chat."}}})
                        "Alerts"->NativeAlerts(friends,session!!.userId,fg,muted,panel,raised,primary,onAction={friend,action->scope.launch{try{data.friendAction(session!!,friend.person.id,action,friend.id);friends=data.loadFriends(session!!)}catch(e:Exception){notice=e.message?: "Action failed."}}})
                        "Profile"->NativeProfilePage(profile,fg,muted,panel,raised,primary,context,session!!,data,{updated->profile=updated;notice="Profile saved."},{api.clearSession();session=null;profile=null;chats=emptyList();friends=emptyList();stories=emptyList();tab="Chats"})
                        else->NativeSettings(lightTheme,customTheme,customBgHex,accent,density,font,bubbleStyle,bubbleHex,messageSize,wallpaperHex,iconStyle,navOrder,reduceMotion,fg,muted,panel,raised,primary,{lightTheme=it=="light";customTheme=it=="custom";appearancePrefs.edit().putBoolean("light",it=="light").putBoolean("customTheme",it=="custom").apply()},{customBgHex=it;appearancePrefs.edit().putString("customBgHex",it).apply()},{accent=it;val rgb=android.graphics.Color.rgb((it.red*255).toInt(),(it.green*255).toInt(),(it.blue*255).toInt());appearancePrefs.edit().putString("accentHex",String.format(Locale.US,"#%06X",0xFFFFFF and rgb)).apply()},{density=it;appearancePrefs.edit().putBoolean("dense",it).apply()},{font=it;appearancePrefs.edit().putString("font",it).apply()},{bubbleStyle=it;appearancePrefs.edit().putString("bubbleStyle",it).apply()},{bubbleHex=it;appearancePrefs.edit().putString("bubbleHex",it).apply()},{messageSize=it;appearancePrefs.edit().putString("messageSize",it).apply()},{wallpaperHex=it;appearancePrefs.edit().putString("wallpaperHex",it).apply()},{iconStyle=it;appearancePrefs.edit().putString("iconStyle",it).apply()},{navOrder=it;appearancePrefs.edit().putString("navOrder",it).apply()},{reduceMotion=it;appearancePrefs.edit().putBoolean("reduceMotion",it).apply()})
                    }
                    if(notice.isNotBlank())Text(notice,color=primary,fontSize=11.sp,modifier=Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=6.dp).clickable{notice=""})
                }
            }
        }
        if(createStoryOpen && session!=null) NativeStoryCreateDialog(fg,muted,panel,primary,onDismiss={createStoryOpen=false}){body,bgName->scope.launch{try{data.createStory(session!!,body,bgName);reload(session!!);notice="Story posted for 24 hours."}catch(e:Exception){notice=e.message?: "Couldn't post story."}};createStoryOpen=false}
        selectedStory?.let { story -> NativeStoryDialog(story,session!!.userId,fg,muted,panel,raised,primary,onDelete={scope.launch{data.deleteStory(session!!,story.id);selectedStory=null;reload(session!!)}}){selectedStory=null} }
        selectedPerson?.let { person -> NativePersonProfileDialog(person,session!!,friends,data,fg,muted,panel,raised,primary,onDismiss={selectedPerson=null},onAction={action,friendId->scope.launch{try{data.friendAction(session!!,person.id,action,friendId);friends=data.loadFriends(session!!)}catch(e:Exception){notice=e.message?: "Friend action failed."}}},onMessage={scope.launch{try{val id=data.createConversation(session!!,listOf(person.username));chats=api.loadConversations(session!!);activeChat=chats.firstOrNull{it.id==id};selectedPerson=null}catch(e:Exception){notice=e.message?: "Couldn't open chat."}}}) }
    }
}

@Composable
private fun NativeLogin(busy:Boolean,message:String,fg:Color,muted:Color,panel:Color,accent:Color,onLogin:(String,String)->Unit){
    var username by remember{mutableStateOf("")};var password by remember{mutableStateOf("")}
    Box(Modifier.fillMaxSize().background(NativeInk).imePadding(),contentAlignment=Alignment.Center){Column(Modifier.fillMaxWidth().padding(28.dp)){
        BrandMark(58);Spacer(Modifier.height(26.dp));Text("Welcome to",color=muted);Text("Chit Chat",color=fg,fontSize=34.sp,fontWeight=FontWeight.Bold);Text("Your conversations, without the noise.",color=muted,fontSize=13.sp)
        Spacer(Modifier.height(28.dp));Text("USERNAME",color=muted,fontSize=10.sp);OutlinedTextField(username,{username=it.lowercase().filter{c->c.isLetterOrDigit()||c=='_'}.take(24)},modifier=Modifier.fillMaxWidth(),singleLine=true,placeholder={Text("yourname")},colors=nativeFieldColors(fg,muted,panel,accent))
        Spacer(Modifier.height(12.dp));Text("PASSWORD",color=muted,fontSize=10.sp);OutlinedTextField(password,{password=it},modifier=Modifier.fillMaxWidth(),singleLine=true,visualTransformation=PasswordVisualTransformation(),colors=nativeFieldColors(fg,muted,panel,accent))
        if(message.isNotBlank())Text(message,color=Color(0xFFE6A69C),fontSize=12.sp,modifier=Modifier.padding(top=10.dp))
        Spacer(Modifier.height(18.dp));Button(onClick={onLogin(username,password)},enabled=!busy&&username.length>=3&&password.length>=8,modifier=Modifier.fillMaxWidth().height(50.dp),colors=ButtonDefaults.buttonColors(containerColor=accent,contentColor=Color.Black)){if(busy)CircularProgressIndicator(Modifier.size(18.dp),color=Color.Black)else Text("Continue",fontWeight=FontWeight.Bold)}
        Spacer(Modifier.height(12.dp));Text("New here? Your account is created when you continue.",color=muted,fontSize=11.sp)
    }}
}
@Composable private fun nativeFieldColors(fg:Color,muted:Color,panel:Color,accent:Color)=OutlinedTextFieldDefaults.colors(focusedBorderColor=accent,unfocusedBorderColor=Color(0xFF39433D),focusedTextColor=fg,unfocusedTextColor=fg,cursorColor=accent,focusedContainerColor=panel,unfocusedContainerColor=panel,focusedPlaceholderColor=muted,unfocusedPlaceholderColor=muted)
@Composable private fun BrandMark(size:Int=44){Box(Modifier.size(size.dp).background(NativeRaised,RoundedCornerShape((size/3).dp)),contentAlignment=Alignment.Center){Text("c.",color=NativeSage,fontSize=(size*.52).sp,fontWeight=FontWeight.ExtraBold)}}

@Composable
private fun NativeInbox(chats:List<ConversationPreview>,stories:List<NativeStory>,userId:String,dense:Boolean,fg:Color,muted:Color,panel:Color,raised:Color,accent:Color,onOpen:(ConversationPreview)->Unit,onStory:(NativeStory)->Unit,onAddStory:()->Unit,onNewChat:()->Unit){
    val ownStory=stories.firstOrNull{it.userId==userId}
    val avatarSize=if(dense)40.dp else 44.dp
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically){Text("Updates",color=fg,fontWeight=FontWeight.SemiBold,fontSize=13.sp);Spacer(Modifier.weight(1f));TextButton(onClick=onAddStory){Text("+ Add story",color=accent)}}
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).height(if(dense)82.dp else 90.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){Spacer(Modifier.width(3.dp));Column(Modifier.width(64.dp).clickable{if(ownStory!=null)onStory(ownStory)else onAddStory()},horizontalAlignment=Alignment.CenterHorizontally){Box(Modifier.size(52.dp).background(raised,CircleShape),contentAlignment=Alignment.Center){if(ownStory?.person?.avatarUrl!=null)AsyncImage(ownStory.person.avatarUrl,contentDescription=null,modifier=Modifier.fillMaxSize().clip(CircleShape),contentScale=ContentScale.Crop)else Text(if(ownStory==null)"+" else ownStory.person.displayName.take(1).uppercase(),color=accent,fontSize=27.sp)};Text(if(ownStory==null)"Your story" else "Your update",color=muted,fontSize=10.sp)};stories.filter{it.userId!=userId}.distinctBy{it.userId}.take(12).forEach{story->Column(Modifier.width(64.dp).clickable{onStory(story)},horizontalAlignment=Alignment.CenterHorizontally){Box(Modifier.size(52.dp).background(raised,CircleShape),contentAlignment=Alignment.Center){if(story.person.avatarUrl!=null)AsyncImage(story.person.avatarUrl,contentDescription=null,modifier=Modifier.fillMaxSize().clip(CircleShape))else Text(story.person.displayName.take(1).uppercase(),color=accent)};Text(story.person.displayName.take(10),color=muted,fontSize=10.sp,maxLines=1)}}}
    Row(Modifier.fillMaxWidth().padding(horizontal=17.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically){Text("Chats",color=fg,fontWeight=FontWeight.SemiBold,fontSize=13.sp);Spacer(Modifier.weight(1f));TextButton(onClick=onNewChat){Text("+ New chat",color=accent)}}
    if(chats.isEmpty())Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Column(horizontalAlignment=Alignment.CenterHorizontally){Text("✉",fontSize=36.sp,color=accent);Text("No conversations yet",color=fg,fontWeight=FontWeight.SemiBold);Text("Find someone and say hello.",color=muted,fontSize=12.sp)}}
    else LazyColumn(contentPadding=PaddingValues(horizontal=14.dp,vertical=4.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){items(chats,key={it.id}){chat->Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable{onOpen(chat)}.padding(horizontal=10.dp,vertical=if(dense)6.dp else 8.dp),verticalAlignment=Alignment.CenterVertically){Box(Modifier.size(avatarSize).clip(CircleShape).background(raised),contentAlignment=Alignment.Center){if(!chat.avatarUrl.isNullOrBlank())AsyncImage(chat.avatarUrl,contentDescription=null,modifier=Modifier.fillMaxSize().clip(CircleShape))else Text(if(chat.isGroup)"✣" else chat.title.take(1).uppercase(),color=accent,fontSize=17.sp)};Spacer(Modifier.width(12.dp));Column(Modifier.weight(1f)){Text(chat.title,color=fg,fontSize=13.sp,fontWeight=FontWeight.SemiBold);Text(chat.subtitle,color=muted,fontSize=11.sp)};if(chat.unread)Box(Modifier.size(8.dp).background(accent,CircleShape))};HorizontalDivider(color=muted.copy(alpha=.15f))}}
}

@Composable
private fun NativeSearch(data:NativeDataApi,s:NativeSession,friends:List<NativeFriend>,fg:Color,muted:Color,panel:Color,raised:Color,accent:Color,onAction:(NativePerson,String,String?)->Unit,onMessage:(NativePerson)->Unit,onGroup:(List<String>,String)->Unit,onProfile:(NativePerson)->Unit){
    val scope= rememberCoroutineScope();var query by remember{mutableStateOf("")};var people by remember{mutableStateOf<List<NativePerson>>(emptyList())};var error by remember{mutableStateOf("")};var groupDialog by remember{mutableStateOf(false)}
    LaunchedEffect(query){delay(250);try{people=data.searchPeople(s,query);error=""}catch(e:Exception){error=e.message?: "Search failed."}}
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp)){OutlinedTextField(query,{query=it},modifier=Modifier.fillMaxWidth(),singleLine=true,placeholder={Text("Search by username")},leadingIcon={Text("⌕",fontSize=21.sp,color=muted)},colors=nativeFieldColors(fg,muted,panel,accent),shape=RoundedCornerShape(16.dp));Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){Text(if(query.isBlank())"People you might know" else "Search results",color=fg,fontWeight=FontWeight.SemiBold);Spacer(Modifier.weight(1f));TextButton(onClick={groupDialog=true}){Text("Create group",color=accent)}}
        if(error.isNotBlank())Text(error,color=Color(0xFFE6A69C),fontSize=12.sp)
        LazyColumn(verticalArrangement=Arrangement.spacedBy(4.dp)){items(people,key={it.id}){person->val relation=friends.firstOrNull{it.person.id==person.id};Row(Modifier.fillMaxWidth().background(panel,RoundedCornerShape(13.dp)).padding(10.dp),verticalAlignment=Alignment.CenterVertically){Avatar(person.displayName,person.avatarUrl,raised,accent,42);Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f).clickable{onProfile(person)}){Text(person.displayName,color=fg,fontWeight=FontWeight.SemiBold,fontSize=13.sp);Text("@${person.username}",color=muted,fontSize=11.sp)};when{relation?.status=="accepted"->TextButton(onClick={onMessage(person)}){Text("Message",color=accent)};relation?.requestedBy==s.userId->Text("Pending",color=muted,fontSize=11.sp);relation?.status=="pending"->TextButton(onClick={onAction(person,"accept",relation.id)}){Text("Accept",color=accent)};else->TextButton(onClick={onAction(person,"send",null)}){Text("Add",color=accent)}}}}
        }
    }
    if(groupDialog)NativeGroupDialog(fg,muted,panel,accent,{groupDialog=false},onGroup)
}
@Composable
private fun NativePersonProfileDialog(person:NativePerson,session:NativeSession,friends:List<NativeFriend>,data:NativeDataApi,fg:Color,muted:Color,panel:Color,raised:Color,accent:Color,onDismiss:()->Unit,onAction:(String,String?)->Unit,onMessage:()->Unit){
    var mutuals by remember(person.id){mutableStateOf<List<NativePerson>>(emptyList())}
    LaunchedEffect(person.id){mutuals=runCatching{data.loadMutualFriends(session,person.id)}.getOrDefault(emptyList())}
    val relation=friends.firstOrNull{it.person.id==person.id}
    AlertDialog(onDismissRequest=onDismiss,containerColor=panel,title={Text("Profile",color=fg)},text={Column(Modifier.fillMaxWidth().heightIn(max=440.dp),horizontalAlignment=Alignment.CenterHorizontally){
        Box(Modifier.fillMaxWidth().height(100.dp).clip(RoundedCornerShape(12.dp)).background(raised),contentAlignment=Alignment.Center){if(!person.bannerUrl.isNullOrBlank())AsyncImage(person.bannerUrl,contentDescription=null,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Crop) else Text("CHIT CHAT",color=muted,fontSize=10.sp,letterSpacing=2.sp)}
        Spacer(Modifier.height(10.dp));Avatar(person.displayName,person.avatarUrl,raised,accent,72);Spacer(Modifier.height(8.dp));Text(person.displayName,color=fg,fontWeight=FontWeight.Bold,fontSize=20.sp);Text("@${person.username}",color=muted,fontSize=12.sp)
        if(person.bio.isNotBlank())Text(person.bio,color=fg,fontSize=13.sp,modifier=Modifier.padding(top=10.dp))
        Text("${mutuals.size} mutual friends",color=accent,fontSize=11.sp,modifier=Modifier.padding(top=12.dp))
        mutuals.take(5).forEach{Text("@${it.username}",color=muted,fontSize=11.sp)}
    }},confirmButton={when{relation?.status=="accepted"->TextButton(onClick=onMessage){Text("Message",color=accent)};relation?.requestedBy==session.userId->TextButton(onClick={},enabled=false){Text("Request sent",color=muted)};relation?.status=="pending"->TextButton(onClick={onAction("accept",relation.id);onDismiss()}){Text("Accept request",color=accent)};else->TextButton(onClick={onAction("send",null);onDismiss()}){Text("Add friend",color=accent)}}},dismissButton={TextButton(onClick=onDismiss){Text("Close",color=muted)}})
}

@Composable private fun NativeGroupDialog(fg:Color,muted:Color,panel:Color,accent:Color,onDismiss:()->Unit,onCreate:(List<String>,String)->Unit){var names by remember{mutableStateOf("")};var title by remember{mutableStateOf("")};AlertDialog(onDismissRequest=onDismiss,containerColor=panel,title={Text("New group",color=fg)},text={Column{Text("Usernames, separated by commas",color=muted,fontSize=12.sp);OutlinedTextField(names,{names=it},placeholder={Text("alex, sam")});Spacer(Modifier.height(8.dp));OutlinedTextField(title,{title=it},placeholder={Text("Group name")})}},confirmButton={TextButton(onClick={onCreate(names.split(",").map{it.trim()},title);onDismiss()}){Text("Create",color=accent)}},dismissButton={TextButton(onClick=onDismiss){Text("Cancel",color=muted)}})}

@Composable
private fun NativeAlerts(friends:List<NativeFriend>,userId:String,fg:Color,muted:Color,panel:Color,raised:Color,accent:Color,onAction:(NativeFriend,String)->Unit){
    val incoming=friends.filter{it.status=="pending"&&it.requestedBy!=userId}
    val accepted=friends.filter{it.status=="accepted"&&it.requestedBy==userId}
    val outgoing=friends.filter{it.status=="pending"&&it.requestedBy==userId}
    val items=incoming+accepted+outgoing
    if(items.isEmpty())Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text("You're all caught up.",color=muted,fontSize=13.sp)}
    else LazyColumn(Modifier.fillMaxSize().padding(horizontal=15.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){items(items,key={it.id}){friend->Row(Modifier.fillMaxWidth().background(panel,RoundedCornerShape(13.dp)).padding(12.dp),verticalAlignment=Alignment.CenterVertically){Avatar(friend.person.displayName,friend.person.avatarUrl,raised,accent,42);Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)){Text(friend.person.displayName,color=fg,fontWeight=FontWeight.SemiBold,fontSize=13.sp);Text(when{friend.status=="accepted"->"Accepted your friend request";friend.requestedBy==userId->"Your request is waiting";else->"Sent you a friend request"},color=muted,fontSize=11.sp)};if(friend.status=="pending"&&friend.requestedBy!=userId){TextButton(onClick={onAction(friend,"accept")}){Text("Accept",color=accent)};TextButton(onClick={onAction(friend,"decline")}){Text("Decline",color=muted)}}else if(friend.status=="pending")Text("Pending",color=muted,fontSize=11.sp)}}}
}

@Composable
private fun NativeFriends(friends:List<NativeFriend>,userId:String,fg:Color,muted:Color,panel:Color,raised:Color,accent:Color,onAction:(NativeFriend,String)->Unit,onMessage:(NativePerson)->Unit){
    var filter by remember{mutableStateOf("All")};val visible=friends.filter{when(filter){"Friends"->it.status=="accepted";"Incoming"->it.status=="pending"&&it.requestedBy!=userId;"Sent"->it.status=="pending"&&it.requestedBy==userId;else->true}}
    Column(Modifier.fillMaxSize().padding(horizontal=15.dp)){Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){listOf("All","Friends","Incoming","Sent").forEach{label->FilterChip(selected=filter==label,onClick={filter=label},label={Text(label,fontSize=11.sp)},colors=FilterChipDefaults.filterChipColors(selectedContainerColor=raised,selectedLabelColor=accent))}}
        if(visible.isEmpty())Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text("Nothing here yet.",color=muted,fontSize=13.sp)}
        else LazyColumn(verticalArrangement=Arrangement.spacedBy(6.dp)){items(visible,key={it.id}){friend->Row(Modifier.fillMaxWidth().background(panel,RoundedCornerShape(13.dp)).padding(10.dp),verticalAlignment=Alignment.CenterVertically){Avatar(friend.person.displayName,friend.person.avatarUrl,raised,accent,42);Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)){Text(friend.person.displayName,color=fg,fontWeight=FontWeight.SemiBold,fontSize=13.sp);Text("@${friend.person.username}",color=muted,fontSize=11.sp)};when{friend.status=="accepted"->TextButton(onClick={onMessage(friend.person)}){Text("Message",color=accent)};friend.requestedBy!=userId->TextButton(onClick={onAction(friend,"accept")}){Text("Accept",color=accent)};else->Text("Pending",color=muted,fontSize=11.sp)};if(friend.status=="accepted"||friend.requestedBy==userId)TextButton(onClick={onAction(friend,"remove")}){Text("×",color=muted)}}}}
    }
}

@Composable private fun Avatar(name:String,url:String?,bg:Color,accent:Color,size:Int){Box(Modifier.size(size.dp).clip(CircleShape).background(bg),contentAlignment=Alignment.Center){if(!url.isNullOrBlank())AsyncImage(url,contentDescription=null,modifier=Modifier.fillMaxSize().clip(CircleShape))else Text(name.take(1).uppercase(),color=accent,fontWeight=FontWeight.Bold)}}

@Composable
private fun NativeProfilePage(profile:NativeProfile?,fg:Color,muted:Color,panel:Color,raised:Color,accent:Color,context:Context,s:NativeSession,data:NativeDataApi,onSaved:(NativeProfile)->Unit,onSignOut:()->Unit){
    val scope= rememberCoroutineScope()
    var editing by remember{mutableStateOf(false)}
    var name by remember(profile){mutableStateOf(profile?.displayName.orEmpty())}
    var bio by remember(profile){mutableStateOf(profile?.bio.orEmpty())}
    var saving by remember{mutableStateOf(false)}
    var showExitPrompt by remember{mutableStateOf(false)}
    var avatar by remember{mutableStateOf(profile?.avatarUrl)}
    var banner by remember{mutableStateOf(profile?.bannerUrl)}
    var avatarBytes by remember{mutableStateOf<ByteArray?>(null)}
    var bannerBytes by remember{mutableStateOf<ByteArray?>(null)}
    var error by remember{mutableStateOf("")}

    val avatarPicker=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()){uri->
        if(uri!=null)try{avatarBytes=cropProfileImage(context,uri,1f);avatar=uri.toString();error=""}catch(e:Exception){error=e.message?:"Couldn't prepare profile photo."}
    }
    val bannerPicker=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()){uri->
        if(uri!=null)try{bannerBytes=cropProfileImage(context,uri,3f);banner=uri.toString();error=""}catch(e:Exception){error=e.message?:"Couldn't prepare banner photo."}
    }
    suspend fun saveChanges(){
        var avatarUrl=profile?.avatarUrl
        var bannerUrl=profile?.bannerUrl
        if(avatarBytes!=null)avatarUrl=data.uploadProfileImage(s,avatarBytes!!,"image/jpeg","avatar_url")
        if(bannerBytes!=null)bannerUrl=data.uploadProfileImage(s,bannerBytes!!,"image/jpeg","banner_url")
        data.saveProfile(s,name,bio,avatarUrl,bannerUrl)
        avatarBytes=null;bannerBytes=null;avatar=avatarUrl;banner=bannerUrl
        onSaved(NativeProfile(s.userId,profile?.username.orEmpty(),name,bio,avatarUrl,bannerUrl))
    }
    fun discardChanges(){
        name=profile?.displayName.orEmpty();bio=profile?.bio.orEmpty()
        avatar=profile?.avatarUrl;banner=profile?.bannerUrl
        avatarBytes=null;bannerBytes=null;editing=false;showExitPrompt=false
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal=18.dp),contentPadding=PaddingValues(bottom=22.dp)){
        item{Box(Modifier.fillMaxWidth().height(126.dp).clip(RoundedCornerShape(17.dp)).background(raised).clickable(enabled=editing){bannerPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))},contentAlignment=Alignment.Center){if(!banner.isNullOrBlank())AsyncImage(banner,contentDescription=null,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Crop);if(editing)Text("Change banner",color=Color.White,fontSize=11.sp)}}
        item{Row(Modifier.fillMaxWidth().padding(top=12.dp),verticalAlignment=Alignment.CenterVertically){Box(Modifier.size(82.dp).clip(CircleShape).background(raised).clickable(enabled=editing){avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))},contentAlignment=Alignment.Center){if(!avatar.isNullOrBlank())AsyncImage(avatar,contentDescription=null,modifier=Modifier.fillMaxSize().clip(CircleShape),contentScale=ContentScale.Crop)else Text(profile?.displayName?.take(1)?.uppercase()?: "C",color=accent,fontSize=27.sp)};Spacer(Modifier.width(14.dp));Column(Modifier.weight(1f)){Text(profile?.displayName?: "Chit Chat member",color=fg,fontSize=21.sp,fontWeight=FontWeight.Bold);Text("@${profile?.username.orEmpty()}",color=muted,fontSize=12.sp)};TextButton(onClick={if(editing&&(name!=(profile?.displayName.orEmpty())||bio!=(profile?.bio.orEmpty())||avatarBytes!=null||bannerBytes!=null))showExitPrompt=true else if(editing)discardChanges() else editing=true}){Text(if(editing)"Close" else "Edit",color=accent)}}}
        if(editing)item{Column(Modifier.fillMaxWidth().background(panel,RoundedCornerShape(14.dp)).padding(13.dp)){OutlinedTextField(name,{name=it.take(40)},modifier=Modifier.fillMaxWidth(),label={Text("Display name")});Spacer(Modifier.height(8.dp));OutlinedTextField(bio,{bio=it.take(160)},modifier=Modifier.fillMaxWidth(),label={Text("Bio")},minLines=3);Text("Profile photo is cropped square. Banner is cropped 3:1.",color=muted,fontSize=10.sp,modifier=Modifier.padding(top=8.dp));if(error.isNotBlank())Text(error,color=Color(0xFFE6A69C),fontSize=11.sp);Button(onClick={scope.launch{saving=true;try{saveChanges();editing=false;error=""}catch(e:Exception){error=e.message?: "Save failed."}finally{saving=false}}},enabled=!saving&&name.isNotBlank(),modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=accent,contentColor=Color.Black)){Text(if(saving)"Saving..." else "Save changes")}}}
        item{Spacer(Modifier.height(18.dp));Text("ACCOUNT",color=muted,fontSize=10.sp,letterSpacing=1.5.sp);Spacer(Modifier.height(8.dp));Surface(color=panel,shape=RoundedCornerShape(13.dp),modifier=Modifier.fillMaxWidth()){Column(Modifier.padding(14.dp)){Text("Username",color=muted,fontSize=11.sp);Text("@${profile?.username.orEmpty()}",color=fg,fontSize=14.sp)}};Spacer(Modifier.height(16.dp));Text("ABOUT",color=muted,fontSize=10.sp,letterSpacing=1.5.sp);Text(profile?.bio?.ifBlank{"No bio yet."}?: "No bio yet.",color=fg,fontSize=13.sp,modifier=Modifier.padding(vertical=9.dp));OutlinedButton(onClick=onSignOut,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.outlinedButtonColors(contentColor=fg)){Text("Sign out")}}
    }
    if(showExitPrompt)AlertDialog(onDismissRequest={showExitPrompt=false},containerColor=panel,title={Text("Save profile changes?",color=fg)},text={Text("Your edits have not been saved yet.",color=muted)},confirmButton={Row{TextButton(onClick={scope.launch{saving=true;try{saveChanges();editing=false;showExitPrompt=false;error=""}catch(e:Exception){error=e.message?: "Save failed."}finally{saving=false}}}){Text("Save and exit",color=accent)};TextButton(onClick={discardChanges()}){Text("Exit without saving",color=muted)}}},dismissButton={TextButton(onClick={showExitPrompt=false}){Text("Keep editing",color=muted)}})
}

private fun cropProfileImage(context:Context,uri:Uri,aspect:Float):ByteArray{
    val source=context.contentResolver.openInputStream(uri)?.use{it.readBytes()}?:throw IllegalStateException("Can't read selected photo.")
    val bitmap=android.graphics.BitmapFactory.decodeByteArray(source,0,source.size)?:throw IllegalStateException("That photo couldn't be opened.")
    val sourceRatio=bitmap.width.toFloat()/bitmap.height.toFloat()
    val cropWidth:Int
    val cropHeight:Int
    if(sourceRatio>aspect){cropHeight=bitmap.height;cropWidth=(bitmap.height*aspect).toInt()}else{cropWidth=bitmap.width;cropHeight=(bitmap.width/aspect).toInt()}
    val x=(bitmap.width-cropWidth)/2
    val y=(bitmap.height-cropHeight)/2
    val cropped=android.graphics.Bitmap.createBitmap(bitmap,x,y,cropWidth,cropHeight)
    val targetWidth=if(aspect==1f)800 else 1200
    val targetHeight=if(aspect==1f)800 else 400
    val scaled=android.graphics.Bitmap.createScaledBitmap(cropped,targetWidth,targetHeight,true)
    val output=java.io.ByteArrayOutputStream()
    scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG,90,output)
    if(cropped!==bitmap)cropped.recycle()
    if(scaled!==cropped)scaled.recycle()
    bitmap.recycle()
    return output.toByteArray()
}

@Composable
private fun NativeSettings(light:Boolean,customTheme:Boolean,customBgHex:String,accent:Color,dense:Boolean,font:String,bubbleStyle:String,bubbleHex:String,messageSize:String,wallpaperHex:String,iconStyle:String,navOrder:String,reduceMotion:Boolean,fg:Color,muted:Color,panel:Color,raised:Color,primary:Color,onTheme:(String)->Unit,onCustomBg:(String)->Unit,onAccent:(Color)->Unit,onDensity:(Boolean)->Unit,onFont:(String)->Unit,onBubbleStyle:(String)->Unit,onBubbleColor:(String)->Unit,onMessageSize:(String)->Unit,onWallpaper:(String)->Unit,onIconStyle:(String)->Unit,onNavOrder:(String)->Unit,onReduceMotion:(Boolean)->Unit){
    val context=LocalContext.current
    val prefs=remember{context.getSharedPreferences("chitchat-appearance",Context.MODE_PRIVATE)}
    Column(Modifier.fillMaxSize().padding(horizontal=18.dp).verticalScroll(rememberScrollState())){
        Text("THEME & COLOUR",color=muted,fontSize=10.sp,letterSpacing=1.5.sp)
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp),modifier=Modifier.padding(vertical=10.dp)){listOf("dark","light","custom").forEach{v->FilterChip(selected=if(v=="light")light else if(v=="custom")customTheme else !light&&!customTheme,onClick={onTheme(v)},label={Text(v.replaceFirstChar{it.uppercase()},fontSize=10.sp)})}}
        if(customTheme){Text("CUSTOM BACKGROUND",color=muted,fontSize=10.sp);Row(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.padding(vertical=8.dp)){listOf("#0B0D0F","#111517","#1A2021","#172321","#202B2B").forEach{hex->Box(Modifier.size(32.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(hex))).clickable{onCustomBg(hex)},contentAlignment=Alignment.Center){if(customBgHex==hex)Text("✓",color=Color.White)}}}}
        Text("ACCENT COLOUR",color=muted,fontSize=10.sp,letterSpacing=1.5.sp,modifier=Modifier.padding(top=12.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(12.dp),modifier=Modifier.padding(vertical=10.dp)){listOf(Color(0xFF9AB4A8),Color(0xFFC8D9CE),Color(0xFF9BB7E0),Color(0xFFE2A7B5),Color(0xFFD8B47D),Color(0xFFB5A0E8)).forEach{color->Box(Modifier.size(32.dp).clip(CircleShape).background(color).clickable{onAccent(color)},contentAlignment=Alignment.Center){if(color==accent)Text("✓",color=Color.Black)}}}
        HorizontalDivider(color=muted.copy(alpha=.2f))
        Text("CHAT WALLPAPER",color=muted,fontSize=10.sp,letterSpacing=1.5.sp,modifier=Modifier.padding(top=14.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.padding(vertical=9.dp)){listOf("#0B0D0F","#111517","#1A2021","#172321","#34252A").forEach{hex->Box(Modifier.size(34.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(hex))).clickable{onWallpaper(hex)},contentAlignment=Alignment.Center){if(wallpaperHex==hex)Text("✓",color=Color.White)}}}
        Text("MESSAGE BUBBLES",color=muted,fontSize=10.sp,letterSpacing=1.5.sp,modifier=Modifier.padding(top=12.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){listOf("soft","crisp","pill").forEach{v->FilterChip(selected=bubbleStyle==v,onClick={onBubbleStyle(v)},label={Text(v.replaceFirstChar{it.uppercase()},fontSize=10.sp)})}}
        Text("SENT BUBBLE COLOUR",color=muted,fontSize=10.sp,modifier=Modifier.padding(top=10.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.padding(vertical=8.dp)){listOf("#283B32","#29483B","#354D69","#67445B","#65513A").forEach{hex->Box(Modifier.size(34.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(hex))).clickable{onBubbleColor(hex)},contentAlignment=Alignment.Center){if(bubbleHex==hex)Text("✓",color=Color.White)}}}
        Text("MESSAGE TEXT SIZE",color=muted,fontSize=10.sp,modifier=Modifier.padding(top=8.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){listOf("small","normal","large").forEach{v->FilterChip(selected=messageSize==v,onClick={onMessageSize(v)},label={Text(v.replaceFirstChar{it.uppercase()},fontSize=10.sp)})}}
        HorizontalDivider(color=muted.copy(alpha=.2f))
        Text("TYPE & ICONS",color=muted,fontSize=10.sp,letterSpacing=1.5.sp,modifier=Modifier.padding(top=14.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){listOf("System","Rounded","Serif","Mono").forEach{v->FilterChip(selected=font==v,onClick={onFont(v)},label={Text(v,fontSize=10.sp)})}}
        Text("APP ICON STYLE",color=muted,fontSize=10.sp,modifier=Modifier.padding(top=10.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){listOf("outline","solid","minimal").forEach{v->FilterChip(selected=iconStyle==v,onClick={onIconStyle(v)},label={Text(v.replaceFirstChar{it.uppercase()},fontSize=10.sp)})}}
        Text("NAVIGATION ORDER",color=muted,fontSize=10.sp,modifier=Modifier.padding(top=10.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){listOf("default","profile-first","search-first").forEach{v->FilterChip(selected=navOrder==v,onClick={onNavOrder(v)},label={Text(when(v){"profile-first"->"Profile first";"search-first"->"Search first";else->"Chats first"},fontSize=10.sp)})}}
        HorizontalDivider(color=muted.copy(alpha=.2f))
        Text("MORE",color=muted,fontSize=10.sp,letterSpacing=1.5.sp,modifier=Modifier.padding(top=14.dp))
        Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("Compact layout",color=fg,fontWeight=FontWeight.SemiBold,fontSize=13.sp);Text("Fit more chats on screen",color=muted,fontSize=11.sp)};Switch(dense,onDensity)}
        Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("Reduce animations",color=fg,fontWeight=FontWeight.SemiBold,fontSize=13.sp);Text("Keep motion subtle",color=muted,fontSize=11.sp)};Switch(reduceMotion,onReduceMotion)}
        OutlinedButton(onClick={onTheme("dark");onCustomBg("#0B0D0F");onAccent(Color(0xFF9AB4A8));onDensity(false);onFont("System");onBubbleStyle("soft");onBubbleColor("#283B32");onMessageSize("normal");onWallpaper("#0B0D0F");onIconStyle("outline");onNavOrder("default");onReduceMotion(false);prefs.edit().clear().apply();context.getSharedPreferences("chitchat-chat-wallpapers",Context.MODE_PRIVATE).edit().clear().apply()},modifier=Modifier.fillMaxWidth().padding(top=12.dp)){Text("Reset settings to default",color=fg)}
    }
}

@Composable
private fun NativeStoryCreateDialog(fg:Color,muted:Color,panel:Color,accent:Color,onDismiss:()->Unit,onCreate:(String,String)->Unit){
    var body by remember{mutableStateOf("")};var bg by remember{mutableStateOf("sage")}
    AlertDialog(onDismissRequest=onDismiss,containerColor=panel,title={Text("Your story",color=fg)},text={Column{OutlinedTextField(body,{body=it.take(240)},modifier=Modifier.fillMaxWidth(),placeholder={Text("Share a short update")},minLines=3);Row(horizontalArrangement=Arrangement.spacedBy(5.dp),modifier=Modifier.padding(top=10.dp)){listOf("sage","moss","clay","ocean","plum").forEach{FilterChip(selected=bg==it,onClick={bg=it},label={Text(it,fontSize=9.sp)})}};Text("Stories disappear after 24 hours.",color=muted,fontSize=11.sp)}},confirmButton={TextButton(onClick={onCreate(body,bg)}){Text("Post",color=accent)}},dismissButton={TextButton(onClick=onDismiss){Text("Cancel",color=muted)}})
}
@Composable private fun NativeStoryDialog(story:NativeStory,userId:String,fg:Color,muted:Color,panel:Color,raised:Color,accent:Color,onDelete:()->Unit,onDismiss:()->Unit){var show by remember{mutableStateOf(true)};val storyColor=when(story.background){"moss"->Color(0xFF536C57);"clay"->Color(0xFF9A6858);"ocean"->Color(0xFF496D83);"plum"->Color(0xFF70556F);else->Color(0xFF718D7B)};if(show)AlertDialog(onDismissRequest={show=false;onDismiss()},containerColor=panel,title={Text(story.person.displayName,color=fg)},text={Column(Modifier.fillMaxWidth().background(storyColor,RoundedCornerShape(16.dp)).padding(22.dp)){Text(story.body,color=Color.White,fontSize=21.sp,fontWeight=FontWeight.SemiBold);Text("Disappears after 24 hours",color=Color.White.copy(alpha=.8f),fontSize=10.sp,modifier=Modifier.padding(top=20.dp))}},confirmButton={if(story.userId==userId)TextButton(onClick={onDelete();show=false}){Text("Delete",color=accent)}},dismissButton={TextButton(onClick={show=false;onDismiss()}){Text("Close",color=muted)}})}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NativeFullChat(api:SupabaseApi,data:NativeDataApi,realtimeApi:NativeRealtimeApi,s:NativeSession,chat:ConversationPreview,chats:List<ConversationPreview>,fg:Color,muted:Color,panel:Color,raised:Color,accent:Color,bubbleStyle:String,bubbleHex:String,messageSize:String,font:String,wallpaperColor:Color,onBack:()->Unit,onNotice:(String)->Unit){
    val scope= rememberCoroutineScope();val context=LocalContext.current;val listState= androidx.compose.foundation.lazy.rememberLazyListState();val chatWallpaperPrefs=remember{context.getSharedPreferences("chitchat-chat-wallpapers",Context.MODE_PRIVATE)};var chatWallpaperHex by remember(chat.id){mutableStateOf(chatWallpaperPrefs.getString(chat.id,null))};var showWallpaperPicker by remember{mutableStateOf(false)};val activeWallpaper=chatWallpaperHex?.let{runCatching{Color(android.graphics.Color.parseColor(it))}.getOrNull()}?:wallpaperColor
    var messages by remember(chat.id){mutableStateOf(loadCachedNativeMessages(context,chat.id))};var draft by remember{mutableStateOf("")};var reply by remember{mutableStateOf<NativeMessage?>(null)};var sending by remember{mutableStateOf(false)};var error by remember{mutableStateOf("")};var actionMessage by remember{mutableStateOf<NativeMessage?>(null)};var editText by remember{mutableStateOf("")};var editingMessage by remember{mutableStateOf<NativeMessage?>(null)};var forwardSource by remember{mutableStateOf<NativeMessage?>(null)};var showForward by remember{mutableStateOf(false)};val hiddenPrefs=remember{context.getSharedPreferences("chitchat-hidden-messages",Context.MODE_PRIVATE)};var hiddenIds by remember(chat.id){mutableStateOf(hiddenPrefs.getStringSet(chat.id,null)?.toSet()?:emptySet())};val clipboard=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager;var mediaViewer by remember{mutableStateOf<Triple<String,String,String?>?>(null)};var searchVisible by remember{mutableStateOf(false)};var searchText by remember{mutableStateOf("")};var showStickers by remember{mutableStateOf(false)};var typingName by remember{mutableStateOf("")};var onlineNow by remember{mutableStateOf(false)};var realtimeConnection by remember{mutableStateOf<NativeRealtimeConnection?>(null)};var reactions by remember{mutableStateOf<Map<String,List<NativeReaction>>>(emptyMap())};var readStatuses by remember{mutableStateOf<List<NativeReadStatus>>(emptyList())}
    suspend fun refresh(markRead:Boolean=true){messages=api.loadMessages(s,chat.id);saveCachedNativeMessages(context,chat.id,messages);if(markRead)api.markConversationRead(s,chat.id);readStatuses=data.loadReadStatus(s,chat.id);reactions=messages.associate{it.id to runCatching{data.loadReactions(s,it.id)}.getOrDefault(emptyList())}}
    suspend fun openMedia(message:NativeMessage){val path=message.attachmentUrl?:return;val ext=path.substringAfterLast('.',if(message.messageType=="video")"mp4" else "jpg");val file=File(context.filesDir,"chitchat-media/${message.id}.$ext");if(!file.exists()){val bytes=data.downloadMedia(s,path);file.parentFile?.mkdirs();file.writeBytes(bytes)};mediaViewer=Triple(file.toURI().toString(),message.messageType,path)}
    LaunchedEffect(chat.id){try{refresh()}catch(e:Exception){error=e.message?: "Couldn't load messages."}}
    LaunchedEffect(chat.id){while(true){delay(4000);runCatching{refresh()}}}
    LaunchedEffect(chat.id){val connection=runCatching{realtimeApi.connect(s,chat.id)}.getOrNull()?:return@LaunchedEffect;realtimeConnection=connection;try{connection.listen(onNewData={refresh(false)},onTyping={typingName=it},onPresence={onlineNow=it})}catch(_:Exception){}finally{connection.close();realtimeConnection=null;onlineNow=false}}
    LaunchedEffect(typingName){if(typingName.isNotBlank()){delay(2300);typingName=""}}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()){uri:Uri?->if(uri!=null)scope.launch{sending=true;try{val mime=context.contentResolver.getType(uri)?: "image/jpeg";val kind=if(mime.startsWith("video/"))"video" else "image";val bytes=context.contentResolver.openInputStream(uri)?.use{it.readBytes()}?:throw IllegalStateException("Cannot read selected media");val sent=data.sendMedia(s,chat.id,bytes,mime,kind,reply?.id);messages=api.loadMessages(s,chat.id);saveCachedNativeMessages(context,chat.id,messages);reply=null}catch(e:Exception){error=e.message?: "Upload failed."}finally{sending=false}}}
    val messageFontSize=when(messageSize){"small"->12.sp;"large"->17.sp;else->14.sp}
    val bubbleRadius=when(bubbleStyle){"crisp"->8.dp;"pill"->26.dp;else->16.dp}
    val chatFont=when(font){"Rounded"->FontFamily.SansSerif;"Serif"->FontFamily.Serif;"Mono"->FontFamily.Monospace;else->FontFamily.Default}
    Column(Modifier.fillMaxSize().background(activeWallpaper).imePadding()){
        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically){Text("‹",color=accent,fontSize=30.sp,modifier=Modifier.clickable(onClick=onBack));Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)){Text(chat.title,color=fg,fontWeight=FontWeight.SemiBold,fontSize=15.sp);Text(when{typingName.isNotBlank()->"$typingName is typing…";onlineNow->"● Online now";chat.isGroup->"Group conversation";else->"Direct message"},color=if(onlineNow)Color(0xFF8BC6A0) else muted,fontSize=10.sp)};Text("◈",color=accent,fontSize=18.sp,modifier=Modifier.clickable{showWallpaperPicker=true}.padding(7.dp));Text("⌕",color=accent,fontSize=20.sp,modifier=Modifier.clickable{searchVisible=!searchVisible;if(!searchVisible)searchText=""}.padding(8.dp));Text("↻",color=accent,modifier=Modifier.clickable{scope.launch{runCatching{refresh()}.onFailure{error=it.message?: "Refresh failed"}}}.padding(8.dp))}
        HorizontalDivider(color=muted.copy(alpha=.18f))
        if(searchVisible)OutlinedTextField(searchText,{searchText=it},modifier=Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=6.dp),singleLine=true,placeholder={Text("Search messages")},colors=nativeFieldColors(fg,muted,panel,accent))
        if(error.isNotBlank())Text(error,color=Color(0xFFE6A69C),fontSize=11.sp,modifier=Modifier.padding(horizontal=12.dp,vertical=3.dp))
        if(messages.isEmpty())Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){Text("Say hello. Your conversation starts here.",color=muted,fontSize=13.sp)}
        else LazyColumn(state=listState,reverseLayout=true,modifier=Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(horizontal=12.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){items(messages.filterNot{it.id in hiddenIds}.filter{searchText.isBlank()||it.body.contains(searchText,true)}.asReversed(),key={it.id}){m->val mine=m.senderId==s.userId;Row(Modifier.fillMaxWidth(),horizontalArrangement=if(mine)Arrangement.End else Arrangement.Start){Column(Modifier.widthIn(max=310.dp).pointerInput(m.id){var drag=0f;detectHorizontalDragGestures(onHorizontalDrag={change,amount->drag+=amount;if(drag>72f){reply=m;drag=0f;change.consume()}},onDragEnd={drag=0f})}.clip(RoundedCornerShape(bubbleRadius)).background(if(mine)Color(android.graphics.Color.parseColor(bubbleHex)) else raised).combinedClickable(onClick={if(m.attachmentUrl!=null)scope.launch{runCatching{openMedia(m)}.onFailure{error=it.message?: "Media unavailable"}}},onLongClick={actionMessage=m}).padding(horizontal=12.dp,vertical=9.dp)){
            if(m.replyToPreview(reply,messages).isNotBlank())Text(m.replyToPreview(reply,messages),color=muted,fontSize=10.sp)
            when(m.messageType){"image","video"->Text(if(m.messageType=="image")"▧ Photo" else "▶ Video",color=fg,fontSize=14.sp,modifier=Modifier.clickable{scope.launch{runCatching{openMedia(m)}.onFailure{error=it.message?: "Media unavailable"}}});"sticker"->Text(m.body,color=fg,fontSize=28.sp);else->Text(m.body,color=fg,fontSize=messageFontSize,fontFamily=chatFont)}
            val others=readStatuses.filter{it.userId!=s.userId};val read=mine&&others.isNotEmpty()&&others.all{it.lastReadAt!=null&&it.lastReadAt>=m.createdAt};Text((if(m.editedAt!=null)"Edited · " else "")+m.createdAt.take(16).takeLast(5)+(if(mine&&read)" ✓✓" else if(mine)" ✓" else ""),color=muted,fontSize=9.sp,modifier=Modifier.align(Alignment.End))
            val rr=reactions[m.id].orEmpty();if(rr.isNotEmpty())Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){rr.forEach{r->Text("${r.emoji} ${r.count}",color=if(r.mine)accent else muted,fontSize=10.sp,modifier=Modifier.clickable{scope.launch{data.toggleReaction(s,m.id,r.emoji);refresh()}})}}
        }}}}
        if(reply!=null)Row(Modifier.fillMaxWidth().background(raised).padding(horizontal=12.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically){Text("Replying: ${reply!!.body.take(60).ifBlank{"Attachment"}}",color=muted,fontSize=10.sp,modifier=Modifier.weight(1f));Text("×",color=accent,modifier=Modifier.clickable{reply=null})}
        Row(Modifier.fillMaxWidth().background(panel).padding(horizontal=8.dp,vertical=8.dp),verticalAlignment=Alignment.Bottom){TextButton(onClick={picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))}){Text("+",color=accent,fontSize=22.sp)};TextButton(onClick={showStickers=true}){Text("☺",color=accent,fontSize=19.sp)};OutlinedTextField(draft,{draft=it.take(10000);realtimeConnection?.let{connection->scope.launch{runCatching{connection.sendTyping(s.email.substringBefore("@"))}}}},modifier=Modifier.weight(1f),placeholder={Text("Message")},maxLines=4,shape=RoundedCornerShape(22.dp),colors=nativeFieldColors(fg,muted,panel,accent));TextButton(onClick={scope.launch{if(!sending&&draft.isNotBlank()){sending=true;try{api.sendTextMessage(s,chat.id,draft,reply?.id);draft="";reply=null;refresh()}catch(e:Exception){error=e.message?: "Send failed."}finally{sending=false}}}}){Text(if(sending)"…" else "↑",color=accent,fontSize=21.sp)}}
    }
    if(actionMessage!=null)AlertDialog(onDismissRequest={actionMessage=null},containerColor=panel,title={Text("Message actions",color=fg)},text={Column{Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("👍","❤️","😂","🔥","😮","🙏").forEach{emoji->Text(emoji,modifier=Modifier.clickable{scope.launch{data.toggleReaction(s,actionMessage!!.id,emoji);refresh();actionMessage=null}})}};TextButton(onClick={reply=actionMessage;actionMessage=null}){Text("Reply",color=accent)};if(actionMessage!!.senderId==s.userId&&actionMessage!!.messageType=="text")TextButton(onClick={editingMessage=actionMessage;editText=actionMessage!!.body;actionMessage=null}){Text("Edit",color=accent)}
        TextButton(onClick={clipboard.setPrimaryClip(ClipData.newPlainText("Chit Chat message",actionMessage!!.body.ifBlank{"Attachment"}));actionMessage=null}){Text("Copy",color=accent)}
        TextButton(onClick={hiddenIds=hiddenIds+actionMessage!!.id;hiddenPrefs.edit().putStringSet(chat.id,hiddenIds).apply();actionMessage=null}){Text("Delete for me",color=accent)};if(actionMessage!!.senderId==s.userId)TextButton(onClick={scope.launch{runCatching{data.deleteMessage(s,actionMessage!!.id);refresh()}.onFailure{error=it.message?: "Delete failed"};actionMessage=null}}){Text("Delete for everyone",color=accent)};TextButton(onClick={forwardSource=actionMessage;showForward=true;actionMessage=null}){Text("Forward",color=accent)}}},confirmButton={TextButton(onClick={actionMessage=null}){Text("Close",color=muted)}})
    if(editingMessage!=null) {
        AlertDialog(onDismissRequest={editText="";editingMessage=null},containerColor=panel,title={Text("Edit message",color=fg)},text={OutlinedTextField(editText,{editText=it},modifier=Modifier.fillMaxWidth())},confirmButton={TextButton(onClick={scope.launch{runCatching{data.editMessage(s,editingMessage!!.id,editText);refresh()}.onFailure{error=it.message?: "Edit failed"};editText="";editingMessage=null}}){Text("Save",color=accent)}},dismissButton={TextButton(onClick={editText="";editingMessage=null}){Text("Cancel",color=muted)}})
    }
    if(showForward)AlertDialog(onDismissRequest={showForward=false},containerColor=panel,title={Text("Forward to",color=fg)},text={Column{chats.filter{it.id!=chat.id}.forEach{target->TextButton(onClick={scope.launch{runCatching{data.forwardMessage(s,forwardSource ?: throw Exception("Select a message first."),target.id)}.onFailure{error=it.message?: "Forward failed"};showForward=false;forwardSource=null}}){Text(target.title,color=accent)}}}},confirmButton={TextButton(onClick={showForward=false}){Text("Cancel",color=muted)}})
    if(showStickers)AlertDialog(onDismissRequest={showStickers=false},containerColor=panel,title={Text("Emoji & stickers",color=fg)},text={Column{listOf("😀","😂","🥹","😍","😭","😎","🤔","🫶","❤️","🔥","🎉","🙏","🐸✨","🦊","🌈","🍓💫","🐻","🎀","⭐","🦋").chunked(5).forEach{row->Row(horizontalArrangement=Arrangement.SpaceAround,modifier=Modifier.fillMaxWidth()){row.forEach{item->Text(item,fontSize=22.sp,modifier=Modifier.clickable{scope.launch{if(item.contains("✨")||item.contains("💫")||item=="🦊"||item=="🐻"||item=="🎀"||item=="⭐"||item=="🦋")data.sendSticker(s,chat.id,item) else draft+=item;showStickers=false;refresh()}}.padding(5.dp))}}}}},confirmButton={TextButton(onClick={showStickers=false}){Text("Close",color=accent)}})
    if(showWallpaperPicker)AlertDialog(onDismissRequest={showWallpaperPicker=false},containerColor=panel,title={Text("Chat wallpaper",color=fg)},text={Column{Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("#0B0D0F","#111517","#1A2021","#172321","#34252A").forEach{hex->Box(Modifier.size(36.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(hex))).clickable{chatWallpaperHex=hex;chatWallpaperPrefs.edit().putString(chat.id,hex).apply();showWallpaperPicker=false},contentAlignment=Alignment.Center){if(chatWallpaperHex==hex)Text("✓",color=Color.White)}}}}},confirmButton={TextButton(onClick={chatWallpaperHex=null;chatWallpaperPrefs.edit().remove(chat.id).apply();showWallpaperPicker=false}){Text("Use global",color=accent)}},dismissButton={TextButton(onClick={showWallpaperPicker=false}){Text("Close",color=muted)}})
    if(mediaViewer!=null)Dialog(onDismissRequest={mediaViewer=null}){Column(Modifier.fillMaxWidth().background(Color.Black,RoundedCornerShape(12.dp)).padding(8.dp),horizontalAlignment=Alignment.End){TextButton(onClick={mediaViewer=null}){Text("Close",color=Color.White)};if(mediaViewer!!.second=="video")androidx.compose.ui.viewinterop.AndroidView(factory={ctx->android.widget.VideoView(ctx).apply{setVideoURI(Uri.parse(mediaViewer!!.first));setOnPreparedListener{it.isLooping=true;it.start()}}},modifier=Modifier.fillMaxWidth().height(520.dp))else AsyncImage(mediaViewer!!.first,contentDescription="Shared media",modifier=Modifier.fillMaxWidth().heightIn(max=560.dp));TextButton(onClick={scope.launch{try{val path=mediaViewer!!.third?:throw Exception("Media path is missing.");val bytes=File(Uri.parse(mediaViewer!!.first).path!!).readBytes();if(Build.VERSION.SDK_INT<29)throw Exception("Gallery saving requires Android 10 or newer.");val video=mediaViewer!!.second=="video";val collection=if(video)MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI;val values=ContentValues().apply{put(MediaStore.MediaColumns.DISPLAY_NAME,"ChitChat-${System.currentTimeMillis()}.${if(video)"mp4" else "jpg"}");put(MediaStore.MediaColumns.MIME_TYPE,if(video)"video/mp4" else "image/jpeg");put(MediaStore.MediaColumns.RELATIVE_PATH,if(video)Environment.DIRECTORY_MOVIES+"/ChitChat" else Environment.DIRECTORY_PICTURES+"/ChitChat")};val uri=context.contentResolver.insert(collection,values)?:throw Exception("Couldn't create gallery file.");context.contentResolver.openOutputStream(uri)?.use{it.write(bytes)}?:throw Exception("Couldn't write gallery file.");error="Saved to your ChitChat gallery."}catch(e:Exception){error=e.message?: "Couldn't save media."}}}){Text("Save to gallery",color=Color.White)}}}
}
private fun NativeMessage.replyToPreview(reply:NativeMessage?,all:List<NativeMessage>):String { val target=replyToMessageId?.let{id->all.firstOrNull{it.id==id}} ?: return ""; return "↪ "+target.body.ifBlank{"Attachment"}.take(58) }

private fun loadCachedNativeMessages(context:Context,chatId:String):List<NativeMessage>{
    val raw=context.getSharedPreferences("chitchat-message-cache",Context.MODE_PRIVATE).getString(chatId,null)?:return emptyList()
    return runCatching{Json.parseToJsonElement(raw).jsonArray.map{e->val o=e.jsonObject;NativeMessage(
        id=o["id"]!!.jsonPrimitive.content,conversationId=o["conversationId"]!!.jsonPrimitive.content,
        senderId=o["senderId"]!!.jsonPrimitive.content,body=o["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        messageType=o["messageType"]?.jsonPrimitive?.contentOrNull?:"text",attachmentUrl=o["attachmentUrl"]?.jsonPrimitive?.contentOrNull,
        createdAt=o["createdAt"]?.jsonPrimitive?.contentOrNull.orEmpty(),editedAt=o["editedAt"]?.jsonPrimitive?.contentOrNull,
        replyToMessageId=o["replyToMessageId"]?.jsonPrimitive?.contentOrNull
    )}}.getOrDefault(emptyList())
}
private fun saveCachedNativeMessages(context:Context,chatId:String,messages:List<NativeMessage>){
    val payload=buildJsonArray{messages.takeLast(200).forEach{m->add(buildJsonObject{
        put("id",m.id);put("conversationId",m.conversationId);put("senderId",m.senderId);put("body",m.body)
        put("messageType",m.messageType);if(m.attachmentUrl!=null)put("attachmentUrl",m.attachmentUrl)
        put("createdAt",m.createdAt);if(m.editedAt!=null)put("editedAt",m.editedAt)
        if(m.replyToMessageId!=null)put("replyToMessageId",m.replyToMessageId)
    })}}
    context.getSharedPreferences("chitchat-message-cache",Context.MODE_PRIVATE).edit().putString(chatId,payload.toString()).apply()
}
