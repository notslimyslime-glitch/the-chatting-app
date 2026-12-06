package app.chitchat.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val Ink = Color(0xFF0B0D0F)
private val Panel = Color(0xFF111517)
private val PanelRaised = Color(0xFF1A2021)
private val Sage = Color(0xFF9AB4A8)
private val Muted = Color(0xFF899493)
private val MainText = Color(0xFFEDF2EF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val api = SupabaseApi(applicationContext)
        window.statusBarColor = android.graphics.Color.rgb(11, 13, 15)
        window.navigationBarColor = android.graphics.Color.rgb(9, 11, 10)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Ink,
                    surface = Panel,
                    primary = Sage,
                    onPrimary = Ink,
                    onBackground = MainText,
                    onSurface = MainText,
                    secondary = Muted
                )
            ) {
                NativeChitChatApp(api)
            }
        }
    }
}

@Composable
private fun ChitChatRoot(api: SupabaseApi) {
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<NativeSession?>(null) }
    var profile by remember { mutableStateOf<NativeProfile?>(null) }
    var conversations by remember { mutableStateOf<List<ConversationPreview>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var selectedTab by remember { mutableStateOf("Chats") }
    var selectedConversation by remember { mutableStateOf<ConversationPreview?>(null) }

    LaunchedEffect(Unit) {
        try {
            val restored = api.restoreSession()
            if (restored != null) {
                session = restored
                profile = api.ensureProfile(restored)
                conversations = api.loadConversations(restored)
            }
        } catch (error: Exception) {
            message = error.message ?: "Couldn't restore your account."
            api.clearSession()
        } finally {
            loading = false
        }
    }

    if (loading) {
        Box(
            Modifier.fillMaxSize().background(Ink),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                BrandMark()
                CircularProgressIndicator(color = Sage, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                Text("Getting things ready", color = Muted, fontSize = 13.sp)
            }
        }
        return
    }

    val activeSession = session
    if (activeSession == null) {
        LoginScreen(
            busy = busy,
            message = message,
            onLogin = { username, password ->
                scope.launch {
                    busy = true
                    message = ""
                    try {
                        val signedIn = api.signInOrCreate(username, password)
                        val loadedProfile = api.ensureProfile(signedIn)
                        val loadedChats = api.loadConversations(signedIn)
                        session = signedIn
                        profile = loadedProfile
                        conversations = loadedChats
                    } catch (error: Exception) {
                        message = error.message ?: "Couldn't sign in. Try again."
                    } finally {
                        busy = false
                    }
                }
            }
        )
        return
    }

    if (selectedConversation != null) {
        NativeChatScreen(
            api = api,
            session = activeSession,
            conversation = selectedConversation!!,
            onBack = { selectedConversation = null }
        )
        return
    }

    Scaffold(
        containerColor = Ink,
        bottomBar = {
            NavigationBar(
                containerColor = Panel,
                contentColor = MainText,
                tonalElevation = 0.dp
            ) {
                listOf("Chats", "Search", "Profile").forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = {
                            Text(
                                when (tab) { "Chats" -> "◌"; "Search" -> "⌕"; else -> "◎" },
                                fontSize = 21.sp,
                                color = if (selectedTab == tab) Sage else Muted
                            )
                        },
                        label = { Text(tab, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Sage,
                            selectedTextColor = Sage,
                            indicatorColor = PanelRaised,
                            unselectedIconColor = Muted,
                            unselectedTextColor = Muted
                        )
                    )
                }
            }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().background(Ink).padding(padding)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BrandMark(size = 38)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when (selectedTab) { "Chats" -> "Messages"; "Search" -> "Find people"; else -> "Your profile" },
                        color = MainText,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text("CHIT CHAT", color = Muted, fontSize = 9.sp, letterSpacing = 2.sp)
                }
                if (selectedTab == "Chats") {
                    Text("0.2.0", color = Muted, fontSize = 11.sp)
                }
            }

            when (selectedTab) {
                "Chats" -> {
                    if (conversations.isEmpty()) {
                        EmptyInbox()
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            items(conversations, key = { it.id }) { chat ->
                                ConversationRow(chat) { selectedConversation = chat }
                            }
                        }
                    }
                }
                "Search" -> NativeComingSoon(
                    title = "Find your people",
                    body = "Username search and friend requests are moving into the native app next."
                )
                else -> ProfileScreen(
                    profile = profile,
                    onSignOut = {
                        api.clearSession()
                        session = null
                        profile = null
                        conversations = emptyList()
                        selectedTab = "Chats"
                        message = ""
                    }
                )
            }
        }
    }
}

@Composable
private fun LoginScreen(
    busy: Boolean,
    message: String,
    onLogin: (String, String) -> Unit
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Box(
        Modifier.fillMaxSize().background(Ink).imePadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.Start
        ) {
            BrandMark(size = 58)
            Spacer(Modifier.height(28.dp))
            Text("Welcome to", color = Muted, fontSize = 15.sp)
            Text("Chit Chat", color = MainText, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Your conversations, without the noise.",
                color = Muted,
                fontSize = 14.sp
            )
            Spacer(Modifier.height(30.dp))
            Text("USERNAME", color = Muted, fontSize = 10.sp, letterSpacing = 1.5.sp)
            Spacer(Modifier.height(7.dp))
            OutlinedTextField(
                value = username,
                onValueChange = { username = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("yourname", color = Muted) },
                shape = RoundedCornerShape(13.dp),
                colors = fieldColors(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii)
            )
            Spacer(Modifier.height(15.dp))
            Text("PASSWORD", color = Muted, fontSize = 10.sp, letterSpacing = 1.5.sp)
            Spacer(Modifier.height(7.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("At least 8 characters", color = Muted) },
                visualTransformation = PasswordVisualTransformation(),
                shape = RoundedCornerShape(13.dp),
                colors = fieldColors()
            )
            if (message.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(message, color = Color(0xFFE6A69C), fontSize = 12.sp)
            }
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = { onLogin(username, password) },
                enabled = !busy && username.length >= 3 && password.length >= 8,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Sage, contentColor = Ink)
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(19.dp),
                        color = Ink,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Continue", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
            Spacer(Modifier.height(15.dp))
            Text(
                "New username? Your account is created when you continue.",
                color = Muted,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Sage,
    unfocusedBorderColor = Color(0xFF303A34),
    focusedTextColor = MainText,
    unfocusedTextColor = MainText,
    cursorColor = Sage,
    focusedContainerColor = Panel,
    unfocusedContainerColor = Panel
)

@Composable
private fun BrandMark(size: Int = 48) {
    Box(
        Modifier.size(size.dp).background(PanelRaised, RoundedCornerShape((size / 3).dp)),
        contentAlignment = Alignment.Center
    ) {
        Text("c.", color = Sage, fontSize = (size * .52).sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun ConversationRow(chat: ConversationPreview, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(48.dp).background(PanelRaised, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(if (chat.isGroup) "✣" else chat.title.take(1).uppercase(), color = Sage, fontSize = 17.sp)
        }
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(chat.title, color = MainText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Spacer(Modifier.height(3.dp))
            Text(chat.subtitle, color = Muted, fontSize = 12.sp)
        }
        Text("›", color = Muted, fontSize = 24.sp)
    }
    HorizontalDivider(color = Color(0xFF202723), thickness = .6.dp)
}

@Composable
private fun EmptyInbox() {
    Box(Modifier.fillMaxSize().padding(30.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("✉", color = Sage, fontSize = 38.sp)
            Spacer(Modifier.height(13.dp))
            Text("No conversations yet", color = MainText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text("Your chats will show up here.", color = Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun ProfileScreen(profile: NativeProfile?, onSignOut: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Box(
            Modifier.size(72.dp).background(PanelRaised, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                (profile?.displayName ?: "c").take(1).uppercase(),
                color = Sage,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(profile?.displayName ?: "Chit Chat member", color = MainText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("@${profile?.username.orEmpty()}", color = Muted, fontSize = 13.sp)
        if (!profile?.bio.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(profile?.bio.orEmpty(), color = MainText, fontSize = 14.sp)
        }
        Spacer(Modifier.height(26.dp))
        Text("ACCOUNT", color = Muted, fontSize = 10.sp, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(10.dp))
        Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Username", color = Muted, fontSize = 11.sp)
                Text("@${profile?.username.orEmpty()}", color = MainText, fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(20.dp))
        OutlinedButton(
            onClick = onSignOut,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(13.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MainText)
        ) {
            Text("Sign out")
        }
    }
}

@Composable
private fun NativeComingSoon(title: String, body: String) {
    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("⌕", color = Sage, fontSize = 38.sp)
            Spacer(Modifier.height(12.dp))
            Text(title, color = MainText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(7.dp))
            Text(body, color = Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun NativeChatScreen(
    api: SupabaseApi,
    session: NativeSession,
    conversation: ConversationPreview,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var messages by remember(conversation.id) { mutableStateOf<List<NativeMessage>>(emptyList()) }
    var draft by remember(conversation.id) { mutableStateOf("") }
    var loading by remember(conversation.id) { mutableStateOf(true) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    LaunchedEffect(conversation.id) {
        try {
            messages = api.loadMessages(session, conversation.id)
            api.markConversationRead(session, conversation.id)
        } catch (e: Exception) {
            error = e.message ?: "Couldn't load messages."
        } finally {
            loading = false
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(0)
    }

    Column(
        Modifier.fillMaxSize().background(Ink).imePadding()
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("‹", color = Sage, fontSize = 31.sp, modifier = Modifier.clickable(onClick = onBack))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(conversation.title, color = MainText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(if (conversation.isGroup) "Group conversation" else "Chit Chat", color = Muted, fontSize = 11.sp)
            }
            Text(
                "↻",
                color = Sage,
                fontSize = 21.sp,
                modifier = Modifier.clickable {
                    scope.launch {
                        try {
                            messages = api.loadMessages(session, conversation.id)
                            error = ""
                        } catch (e: Exception) {
                            error = e.message ?: "Refresh failed."
                        }
                    }
                }.padding(8.dp)
            )
        }
        HorizontalDivider(color = Color(0xFF202723), thickness = .7.dp)

        if (loading) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Sage, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            }
        } else if (messages.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("✉", color = Sage, fontSize = 34.sp)
                    Spacer(Modifier.height(10.dp))
                    Text("Say hello", color = MainText, fontWeight = FontWeight.SemiBold)
                    Text("Your conversation starts here.", color = Muted, fontSize = 12.sp)
                }
            }
        } else {
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(messages.asReversed(), key = { it.id }) { item ->
                    val mine = item.senderId == session.userId
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
                    ) {
                        Surface(
                            color = if (mine) Color(0xFF25483A) else PanelRaised,
                            shape = RoundedCornerShape(
                                topStart = 16.dp, topEnd = 16.dp,
                                bottomEnd = if (mine) 5.dp else 16.dp,
                                bottomStart = if (mine) 16.dp else 5.dp
                            ),
                            modifier = Modifier.widthIn(max = 300.dp)
                        ) {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                Text(
                                    when (item.messageType) {
                                        "image" -> "📷 Photo"
                                        "video" -> "▶ Video"
                                        "sticker" -> "Sticker"
                                        else -> item.body
                                    },
                                    color = MainText,
                                    fontSize = 14.sp
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    item.createdAt.replace("T", " ").take(16).takeLast(5),
                                    color = if (mine) Color(0xFFB7D2C4) else Muted,
                                    fontSize = 9.sp,
                                    modifier = Modifier.align(Alignment.End)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (error.isNotBlank()) {
            Text(error, color = Color(0xFFE6A69C), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
        }
        Row(
            Modifier.fillMaxWidth().background(Panel).padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(10000) },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Type a message", color = Muted, fontSize = 13.sp) },
                shape = RoundedCornerShape(24.dp),
                singleLine = false,
                maxLines = 4,
                colors = fieldColors()
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    val text = draft
                    if (text.isNotBlank() && !sending) {
                        scope.launch {
                            sending = true
                            error = ""
                            try {
                                val sent = api.sendTextMessage(session, conversation.id, text)
                                messages = messages + sent
                                draft = ""
                            } catch (e: Exception) {
                                error = e.message ?: "Message couldn't be sent."
                            } finally {
                                sending = false
                            }
                        }
                    }
                },
                enabled = draft.isNotBlank() && !sending,
                modifier = Modifier.size(48.dp),
                contentPadding = PaddingValues(0.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Sage, contentColor = Ink)
            ) {
                if (sending) {
                    CircularProgressIndicator(color = Ink, strokeWidth = 2.dp, modifier = Modifier.size(17.dp))
                } else {
                    Text("↑", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
