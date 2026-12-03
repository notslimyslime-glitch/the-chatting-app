import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const SUPABASE_URL = "https://kwaysvwqssqjlvcpamhh.supabase.co";
const SUPABASE_KEY = "sb_publishable_XU18u2E5oTIsIMXACIPvIQ_Fbwx_6cK";
const supabase = createClient(SUPABASE_URL, SUPABASE_KEY);

const $ = (id) => document.getElementById(id);
let currentUser = null;
let currentProfile = null;
let activeConversation = null;
let messageChannel = null;
let conversations = [];
let profilesById = {};
let picker = null;
let typingClearTimer = null;
let typingStopTimer = null;

function notice(message) {
  const el = $("toast");
  if (!el) return;
  el.textContent = message;
  el.classList.add("show");
  window.setTimeout(() => el.classList.remove("show"), 2600);
}
window.toast = notice;
function escapeHtml(value = "") {
  return String(value).replace(/[&<>"']/g, c => ({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));
}
function initials(name = "?") {
  return name.trim().split(/\s+/).slice(0,2).map(x => x[0] || "").join("").toUpperCase() || "?";
}
function showAuth() {
  $("authGate").hidden = false;
  $("appRoot").classList.add("auth-locked");
}
function hideAuth() {
  $("authGate").hidden = true;
  $("appRoot").classList.remove("auth-locked");
}
function setAuthMessage(message, bad = false) {
  $("authMessage").textContent = message;
  $("authMessage").style.color = bad ? "#e5a49b" : "#9ab4a8";
}
async function ensureProfile() {
  const username = (currentUser.user_metadata?.username || currentUser.email?.split("@")[0] || "member")
    .toLowerCase().replace(/[^a-z0-9_]/g, "").slice(0,24) || "member";
  const { data: existing, error: readError } = await supabase.from("profiles").select("*").eq("id", currentUser.id).maybeSingle();
  if (readError) throw readError;
  if (existing) {
    currentProfile = existing;
    return;
  }
  let candidate = username;
  const { data: taken } = await supabase.from("profiles").select("username").eq("username", candidate).maybeSingle();
  if (taken) candidate = username.slice(0,18) + "_" + currentUser.id.slice(0,5);
  const { data, error } = await supabase.from("profiles").insert({
    id: currentUser.id, username: candidate,
    display_name: currentUser.user_metadata?.display_name || candidate
  }).select().single();
  if (error) throw error;
  currentProfile = data;
}
function renderProfile() {
  const label = currentProfile?.display_name || currentProfile?.username || "You";
  document.querySelectorAll(".profile strong").forEach(el => el.textContent = label);
  const small = document.querySelector(".profile small");
  if (small) small.textContent = "@" + (currentProfile?.username || "");
  const avatar = document.querySelector(".profile .avatar");
  if (avatar) avatar.textContent = initials(label);
}
async function loadConversations() {
  const { data, error } = await supabase.from("conversation_members")
    .select("conversation_id, joined_at, last_read_at, conversations!inner(id,type,title,created_at)")
    .eq("user_id", currentUser.id).order("joined_at", { ascending: false });
  if (error) throw error;
  conversations = data || [];
  const ids = conversations.map(x => x.conversation_id);
  const { data: memberships, error: membersError } = ids.length
    ? await supabase.from("conversation_members").select("conversation_id,user_id,last_read_at").in("conversation_id", ids)
    : { data: [], error: null };
  if (membersError) throw membersError;
  const otherIds = [...new Set((memberships || []).map(x => x.user_id).filter(id => id !== currentUser.id))];
  profilesById = {};
  if (otherIds.length) {
    const { data: profiles, error: profileError } = await supabase.from("profiles").select("id,username,display_name,avatar_url").in("id", otherIds);
    if (profileError) throw profileError;
    for (const p of profiles || []) profilesById[p.id] = p;
  }
  for (const row of conversations) {
    row.members = (memberships || []).filter(m => m.conversation_id === row.conversation_id);
    const other = row.members.find(m => m.user_id !== currentUser.id);
    row.otherProfile = other ? profilesById[other.user_id] : null;
    row.label = row.conversations.type === "group"
      ? row.conversations.title || "Group chat"
      : row.otherProfile?.display_name || row.otherProfile?.username || "New conversation";
  }
  renderConversationList();
  if (activeConversation && !ids.includes(activeConversation)) activeConversation = null;
  if (!activeConversation && conversations.length) await openConversation(conversations[0].conversation_id);
  if (!conversations.length) renderEmptyState();
}
function renderConversationList() {
  const list = $("chatlist");
  list.innerHTML = "";
  for (const row of conversations) {
    const p = row.otherProfile;
    const name = row.label;
    const el = document.createElement("div");
    el.className = "chatrow" + (row.conversation_id === activeConversation ? " selected" : "");
    el.dataset.name = name.toLowerCase();
    el.innerHTML = '<div class="avatar purple">' + escapeHtml(initials(name)) + '</div>' +
      '<div class="chatmeta"><strong>' + escapeHtml(name) + '</strong><span>' +
      escapeHtml(row.conversations.type === "group" ? "Group conversation" : (p ? "@" + p.username : "Start chatting")) +
      '</span></div><span class="time"> </span>';
    el.addEventListener("click", () => openConversation(row.conversation_id));
    list.appendChild(el);
  }
}
function renderEmptyState() {
  $("activeName").textContent = "Your messages";
  $("activeStatus").textContent = "Find someone and start a conversation";
  $("activeAvatar").textContent = "c.";
  $("messages").innerHTML = '<div class="empty"><div class="big">✉️</div><strong>No conversations yet</strong><p>Use the + button to find someone by username.</p></div>';
  $("detailName").textContent = "No conversation selected";
  $("detailStatus").textContent = "Start a new chat";
}
async function openConversation(id) {
  activeConversation = id;
  $("appRoot").classList.add("show-chat");
  const row = conversations.find(x => x.conversation_id === id);
  if (!row) return;
  renderConversationList();
  $("activeName").textContent = row.label;
  $("activeAvatar").textContent = initials(row.label);
  $("activeStatus").textContent = row.conversations.type === "group" ? "Group conversation" : "Chit Chat";
  $("detailName").textContent = row.label;
  $("detailStatus").textContent = row.conversations.type === "group" ? "Group" : (row.otherProfile?.username ? "@" + row.otherProfile.username : "Private conversation");
  const detailAvatar = document.querySelector(".details-person .avatar");
  if (detailAvatar) detailAvatar.textContent = initials(row.label);
  await markConversationRead(id);
  await loadMessages(id);
  subscribeToMessages(id);
  if (window.matchMedia("(max-width:760px)").matches) $("messages").scrollTop = $("messages").scrollHeight;
}
async function renderMessage(message) {
  const mine = message.sender_id === currentUser.id;
  const sender = profilesById[message.sender_id] || (mine ? currentProfile : null);
  const name = sender?.display_name || sender?.username || (mine ? "You" : "Member");
  const box = document.createElement("div");
  box.className = "msg" + (mine ? " mine" : "");
  box.dataset.messageId = message.id;
  box.dataset.createdAt = message.created_at;
  box.dataset.senderId = message.sender_id;
  const avatar = document.createElement("div");
  avatar.className = "avatar" + (mine ? "" : " purple");
  avatar.textContent = initials(name);
  const bubble = document.createElement("div");
  bubble.className = "bubble";
  if (message.message_type === "sticker") {
    const sticker = document.createElement("div");
    sticker.className = "sticker";
    sticker.textContent = message.body;
    bubble.appendChild(sticker);
  } else if (["image","video"].includes(message.message_type) && message.attachment_url) {
    const { data, error } = await supabase.storage.from("chat-uploads").createSignedUrl(message.attachment_url, 3600);
    if (!error && data?.signedUrl) {
      const media = document.createElement(message.message_type === "image" ? "img" : "video");
      media.src = data.signedUrl;
      media.alt = "Shared media";
      if (message.message_type === "video") media.controls = true;
      bubble.appendChild(media);
    } else {
      bubble.append(document.createTextNode("Attachment unavailable"));
    }
    if (message.body) {
      const caption = document.createElement("div");
      caption.textContent = message.body;
      bubble.appendChild(caption);
    }
  } else {
    bubble.append(document.createTextNode(message.body || ""));
  }
  const stamp = document.createElement("span");
  stamp.className = "stamp";
  const row = conversations.find(x => x.conversation_id === activeConversation);
  const otherMembers = (row?.members || []).filter(member => member.user_id !== currentUser.id);
  const allRead = mine && otherMembers.length > 0 && otherMembers.every(member =>
    member.last_read_at && new Date(member.last_read_at) >= new Date(message.created_at)
  );
  stamp.textContent = new Date(message.created_at).toLocaleTimeString([], {hour:"2-digit",minute:"2-digit"}) + (mine ? (allRead ? " ✓✓" : " ✓") : "");
  bubble.appendChild(stamp);
  box.append(avatar, bubble);
  return box;
}
async function loadMessages(id) {
  const { data, error } = await supabase.from("messages").select("*")
    .eq("conversation_id", id).order("created_at", { ascending: true }).limit(150);
  if (error) throw error;
  const box = $("messages");
  box.innerHTML = '<div class="day">YOUR CONVERSATION</div>';
  for (const message of data || []) {
    const node = await renderMessage(message);
    node.dataset.messageId = message.id;
    box.appendChild(node);
  }
  box.scrollTop = box.scrollHeight;
}
async function markConversationRead(id) {
  const readAt = new Date().toISOString();
  const { error } = await supabase.from("conversation_members").update({last_read_at:readAt})
    .eq("conversation_id", id).eq("user_id", currentUser.id);
  if (error) console.warn("Read receipt update failed:", error.message);
  const row = conversations.find(x => x.conversation_id === id);
  const mine = row?.members?.find(m => m.user_id === currentUser.id);
  if (mine) mine.last_read_at = readAt;
}
function showTyping(username) {
  let el = $("typingIndicator");
  if (!el) {
    el = document.createElement("div");
    el.id = "typingIndicator";
    el.className = "typing";
    $("messages").appendChild(el);
  }
  el.textContent = username + " is typing…";
  clearTimeout(typingClearTimer);
  typingClearTimer = setTimeout(() => el.remove(), 2200);
}
function refreshReadTicks(id) {
  const row = conversations.find(x => x.conversation_id === id);
  const others = (row?.members || []).filter(member => member.user_id !== currentUser.id);
  document.querySelectorAll(".msg.mine").forEach(node => {
    const allRead = others.length > 0 && others.every(member =>
      member.last_read_at && new Date(member.last_read_at) >= new Date(node.dataset.createdAt)
    );
    const stamp = node.querySelector(".stamp");
    if (stamp) {
      const time = new Date(node.dataset.createdAt).toLocaleTimeString([], {hour:"2-digit",minute:"2-digit"});
      stamp.textContent = time + (allRead ? " ✓✓" : " ✓");
    }
  });
}
function subscribeToMessages(id) {
  if (messageChannel) supabase.removeChannel(messageChannel);
  messageChannel = supabase.channel("conversation-live-" + id, {config:{presence:{key:currentUser.id}}})
    .on("presence", {event:"sync"}, () => {
      const state = messageChannel.presenceState();
      const onlineIds = Object.keys(state).filter(key => key !== currentUser.id);
      const row = conversations.find(x => x.conversation_id === id);
      if (activeConversation === id && row?.conversations.type !== "group") {
        const online = row?.members?.some(m => onlineIds.includes(m.user_id));
        $("activeStatus").textContent = online ? "● Online now" : "Offline";
      }
    })
    .on("broadcast", {event:"typing"}, ({payload}) => {
      if (payload?.user_id !== currentUser.id && activeConversation === id) showTyping(payload?.username || "Someone");
    })
    .on("postgres_changes", {event:"UPDATE",schema:"public",table:"conversation_members",filter:"conversation_id=eq." + id}, async () => {
      const {data,error} = await supabase.from("conversation_members").select("conversation_id,user_id,last_read_at").eq("conversation_id",id);
      if (error) return console.warn("Could not refresh read receipts:",error.message);
      const row = conversations.find(x => x.conversation_id === id);
      if (row) row.members = data || [];
      refreshReadTicks(id);
    })
    .on("postgres_changes", {event:"INSERT",schema:"public",table:"messages",filter:"conversation_id=eq." + id}, async payload => {
      const msg = payload.new;
      if (msg.sender_id !== currentUser.id) {
        const { data } = await supabase.from("profiles").select("id,username,display_name").eq("id", msg.sender_id).maybeSingle();
        if (data) profilesById[data.id] = data;
      }
      if (activeConversation === id) {
        await markConversationRead(id);
        const box = $("messages");
        if (!box.querySelector('[data-message-id="' + msg.id + '"]')) {
          const node = await renderMessage(msg);
          node.dataset.messageId = msg.id;
          box.appendChild(node);
          box.scrollTop = box.scrollHeight;
        }
      }
      loadConversations().catch(console.error);
    }).subscribe(async status => {
      if (status === "SUBSCRIBED") {
        await messageChannel.track({user_id:currentUser.id,username:currentProfile.username,online_at:new Date().toISOString()});
      }
    });
}
async function sendMessage(body, type = "text", attachmentUrl = null) {
  if (!activeConversation || (!body.trim() && !attachmentUrl)) return;
  const { error } = await supabase.from("messages").insert({
    conversation_id: activeConversation, sender_id: currentUser.id,
    body: body.trim(), message_type: type, attachment_url: attachmentUrl
  });
  if (error) throw error;
}
async function uploadMedia(file, kind) {
  if (!activeConversation) return notice("Open a conversation first.");
  const allowed = kind === "image"
    ? ["image/jpeg","image/png","image/webp","image/gif"]
    : ["video/mp4","video/webm"];
  if (!allowed.includes(file.type)) return notice("That file type isn't supported.");
  if (file.size > 25 * 1024 * 1024) return notice("Files must be under 25 MB.");
  const path = activeConversation + "/" + currentUser.id + "/" + crypto.randomUUID();
  notice("Uploading...");
  const { error: uploadError } = await supabase.storage.from("chat-uploads").upload(path, file, {
    contentType: file.type, upsert: false
  });
  if (uploadError) throw uploadError;
  try {
    await sendMessage(file.name, kind, path);
  } catch (e) {
    await supabase.storage.from("chat-uploads").remove([path]);
    throw e;
  }
}
async function startConversation() {
  const entry = prompt("Enter username(s), separated by commas, to start a chat or group:");
  if (!entry) return;
  const usernames = [...new Set(entry.split(",").map(x => x.trim().replace(/^@/, "").toLowerCase()).filter(Boolean))];
  if (!usernames.length) return;
  if (usernames.includes(currentProfile.username)) return notice("You can't add yourself to a chat.");
  const { data: people, error } = await supabase.from("profiles").select("id,username,display_name").in("username", usernames);
  if (error) throw error;
  const found = people || [];
  const missing = usernames.filter(name => !found.some(person => person.username === name));
  if (missing.length) return notice("User not found: @" + missing.join(", @"));
  if (found.length > 1) {
    const title = prompt("Give your group a name:", "New group");
    if (!title?.trim()) return;
    const { data: group, error: groupError } = await supabase.from("conversations")
      .insert({type:"group",title:title.trim().slice(0,60),created_by:currentUser.id}).select().single();
    if (groupError) throw groupError;
    const { error: memberError } = await supabase.from("conversation_members").insert([
      {conversation_id:group.id,user_id:currentUser.id},
      ...found.map(person => ({conversation_id:group.id,user_id:person.id}))
    ]);
    if (memberError) throw memberError;
    await loadConversations();
    await openConversation(group.id);
    notice("Group created!");
    return;
  }
  const person = found[0];
  const clean = person.username;
  const { data: mine, error: mineError } = await supabase.from("conversation_members").select("conversation_id").eq("user_id", currentUser.id);
  if (mineError) throw mineError;
  const mineIds = (mine || []).map(x => x.conversation_id);
  if (mineIds.length) {
    const { data: theirs, error: theirError } = await supabase.from("conversation_members")
      .select("conversation_id").eq("user_id", person.id).in("conversation_id", mineIds);
    if (theirError) throw theirError;
    if (theirs?.length) {
      const existing = conversations.find(x => x.conversation_id === theirs[0].conversation_id);
      if (existing) return openConversation(existing.conversation_id);
    }
  }
  const { data: conversation, error: createError } = await supabase.from("conversations")
    .insert({type:"direct",created_by:currentUser.id}).select().single();
  if (createError) throw createError;
  const { error: joinError } = await supabase.from("conversation_members").insert([
    {conversation_id:conversation.id,user_id:currentUser.id},
    {conversation_id:conversation.id,user_id:person.id}
  ]);
  if (joinError) throw joinError;
  await loadConversations();
  await openConversation(conversation.id);
}
function closePicker() {
  if (picker) picker.remove();
  picker = null;
}
function openPicker(kind) {
  closePicker();
  const tray = document.createElement("div");
  tray.className = "chat-picker";
  const title = document.createElement("div");
  title.className = "picker-title";
  title.textContent = kind === "emoji" ? "Emoji" : "Stickers";
  tray.appendChild(title);
  const items = kind === "emoji"
    ? ["😀","😃","😄","😁","😆","🥹","😂","🤣","😊","😍","🥰","😘","😎","🤔","🙄","😭","😤","🤯","🤗","🫶","❤️","🧡","💛","💚","💙","💜","✨","🔥","🎉","🙌","👍","🙏","💀","🐸","🐻","🦊","🐱","🌈","🍓","🍕"]
    : ["🐸✨","🥹💖","🦊","🌈","🍓💫","🐻","😎","💀","🫶","🌻","🐱","🎀","⭐","🍄","🦋","🍉"];
  const grid = document.createElement("div");
  grid.className = "picker-grid";
  for (const item of items) {
    const b = document.createElement("button");
    b.type = "button";
    b.textContent = item;
    b.addEventListener("click", async () => {
      try {
        if (kind === "emoji") {
          const input = $("messageInput");
          input.value += item;
          input.focus();
        } else {
          await sendMessage(item, "sticker");
        }
        closePicker();
      } catch (e) { notice(e.message || "Could not send."); }
    });
    grid.appendChild(b);
  }
  tray.appendChild(grid);
  $("composerwrap").appendChild(tray);
  picker = tray;
}
async function boot() {
  $("authGate").hidden = false;
  $("appRoot").classList.add("auth-locked");
  $("authForm").addEventListener("submit", async event => {
    event.preventDefault();
    const mode = $("authMode").value;
    const username = $("authUsername").value.trim().toLowerCase();
    const password = $("authPassword").value;
    if (!/^[a-z0-9_]{3,24}$/.test(username)) return setAuthMessage("Use 3–24 characters: lowercase letters, numbers, or underscores.", true);
    const email = username + "@users.chitchat.invalid";
    $("authSubmit").disabled = true;
    setAuthMessage(mode === "signup" ? "Creating your account..." : "Signing you in...");
    try {
      if (mode === "signup") {
        const {data,error} = await supabase.auth.signUp({email,password,options:{data:{username,display_name:username}}});
        if (error) throw error;
        if (!data.session) {
          setAuthMessage("Account created, but instant sign-in is disabled. The project owner must turn off email confirmations in Supabase Auth settings.");
          return;
        }
      } else {
        const {error} = await supabase.auth.signInWithPassword({email,password});
        if (error) throw error;
      }
      await startApp();
    } catch (e) { setAuthMessage(e.message || "Authentication failed.", true); }
    finally { $("authSubmit").disabled = false; }
  });
  $("authModeToggle").addEventListener("click", () => {
    const signup = $("authMode").value !== "signup";
    $("authMode").value = signup ? "signup" : "login";
    $("authSubmit").textContent = signup ? "Create account" : "Sign in";
    $("authModeToggle").textContent = signup ? "Already have an account? Sign in" : "New here? Create an account";
    setAuthMessage("");
  });
  $("newChatButton").addEventListener("click", () => startConversation().catch(e => notice(e.message || "Could not start chat.")));
  $("mobileBackButton")?.addEventListener("click", () => $("appRoot").classList.remove("show-chat"));
  $("messageInput").addEventListener("input", () => {
    if (!messageChannel) return;
    messageChannel.send({type:"broadcast",event:"typing",payload:{user_id:currentUser.id,username:currentProfile?.username,is_typing:true}});
    clearTimeout(typingStopTimer);
    typingStopTimer = setTimeout(() => messageChannel?.send({type:"broadcast",event:"typing",payload:{user_id:currentUser.id,username:currentProfile?.username,is_typing:false}}), 900);
  });
  $("sendform").addEventListener("submit", async e => {
    e.preventDefault();
    const input = $("messageInput");
    const value = input.value.trim();
    if (!value) return;
    input.value = "";
    try { await sendMessage(value); }
    catch (err) { input.value = value; notice(err.message || "Message could not be sent."); }
  });
  $("emojiButton").addEventListener("click", () => openPicker("emoji"));
  $("stickerButton").addEventListener("click", () => openPicker("sticker"));
  $("search").addEventListener("input", e => {
    const term = e.target.value.toLowerCase();
    document.querySelectorAll(".chatrow").forEach(row => row.style.display = row.dataset.name.includes(term) ? "flex" : "none");
  });
  $("authSignOut").addEventListener("click", async () => { await supabase.auth.signOut(); location.reload(); });
  $("photo").addEventListener("change", async e => {
    const file = e.target.files?.[0];
    if (file) try { await uploadMedia(file, "image"); } catch (err) { notice(err.message || "Upload failed."); }
    e.target.value = "";
  });
  $("video").addEventListener("change", async e => {
    const file = e.target.files?.[0];
    if (file) try { await uploadMedia(file, "video"); } catch (err) { notice(err.message || "Upload failed."); }
    e.target.value = "";
  });
  const {data:{session}} = await supabase.auth.getSession();
  if (session) await startApp();
  supabase.auth.onAuthStateChange((event, session) => {
    if (event === "SIGNED_OUT") { currentUser = null; showAuth(); }
  });
}
async function startApp() {
  const {data:{user},error} = await supabase.auth.getUser();
  if (error || !user) return showAuth();
  currentUser = user;
  try {
    await ensureProfile();
    renderProfile();
    hideAuth();
    await loadConversations();
  } catch (e) {
    showAuth();
    setAuthMessage("Account connected, but profile setup failed: " + (e.message || "unknown error"), true);
  }
}
boot().catch(e => setAuthMessage("Could not connect to Chit Chat: " + (e.message || "unknown error"), true));
