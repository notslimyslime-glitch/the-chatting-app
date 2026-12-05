import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { Capacitor } from "@capacitor/core";
import { Media } from "@capacitor-community/media";
import { initLocalStore, cacheMessages, getCachedMessages, getNewestCachedMessageTime, getCachedMedia, cacheMediaFile } from "./native-store.js";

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
let messagesById = {};
let reactionsByMessage = {};
let replyTarget = null;
let activeStories = [];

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
  const loader = $("appLoading");
  if (loader) loader.hidden = true;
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
  if (avatar) avatar.innerHTML = currentProfile?.avatar_url
    ? '<img src="' + escapeHtml(currentProfile.avatar_url) + '" alt="">'
    : escapeHtml(initials(label));
  const sidebarAvatar = $("sidebarProfileAvatar");
  if (sidebarAvatar) sidebarAvatar.innerHTML = currentProfile?.avatar_url
    ? '<img src="' + escapeHtml(currentProfile.avatar_url) + '" alt="">'
    : escapeHtml(initials(label));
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
  const { data: recentMessages, error: recentError } = ids.length
    ? await supabase.from("messages").select("id,conversation_id,sender_id,body,message_type,created_at").in("conversation_id", ids).order("created_at", { ascending: false }).limit(500)
    : { data: [], error: null };
  if (recentError) throw recentError;
  const latestByConversation = new Map();
  for (const message of recentMessages || []) {
    if (!latestByConversation.has(message.conversation_id)) latestByConversation.set(message.conversation_id, message);
  }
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
    row.lastMessage = latestByConversation.get(row.conversation_id) || null;
    row.hasUnread = !!row.lastMessage &&
      row.lastMessage.sender_id !== currentUser.id &&
      (!row.last_read_at || new Date(row.lastMessage.created_at) > new Date(row.last_read_at));
  }
  renderConversationList();
  if (activeConversation && !ids.includes(activeConversation)) activeConversation = null;
  if (!activeConversation && conversations.length && !window.matchMedia("(max-width:760px)").matches) await openConversation(conversations[0].conversation_id);
  if (!conversations.length) renderEmptyState();
}
function formatChatTime(value) {
  if (!value) return "";
  const date = new Date(value);
  const now = new Date();
  if (date.toDateString() === now.toDateString()) return date.toLocaleTimeString([], {hour:"2-digit",minute:"2-digit"});
  const yesterday = new Date(now); yesterday.setDate(now.getDate()-1);
  if (date.toDateString() === yesterday.toDateString()) return "Yesterday";
  if ((now-date) < 6*24*60*60*1000) return date.toLocaleDateString([], {weekday:"short"});
  return date.toLocaleDateString([], {month:"short",day:"numeric"});
}
function renderConversationList() {
  const list = $("chatlist");
  if (!list) return;
  list.innerHTML = "";
  if (!conversations.length) {
    list.innerHTML = '<div class="chat-loading">No conversations yet. Tap + to start one.</div>';
    return;
  }
  for (const row of conversations) {
    const person = row.otherProfile;
    const name = row.label;
    const last = row.lastMessage;
    let preview = !last ? "Start a conversation" :
      last.message_type === "image" ? "Photo" :
      last.message_type === "video" ? "Video" :
      last.message_type === "sticker" ? "Sticker" :
      (last.body || "Message").replace(/\s+/g," ").slice(0,90);
    if (last && last.sender_id === currentUser.id) preview = "You: " + preview;
    const avatar = person?.avatar_url
      ? '<div class="avatar"><img src="' + escapeHtml(person.avatar_url) + '" alt=""></div>'
      : '<div class="avatar">' + escapeHtml(initials(name)) + '</div>';
    const el = document.createElement("button");
    el.type = "button";
    el.className = "chatrow" + (row.conversation_id === activeConversation ? " selected" : "") + (row.hasUnread ? " has-unread" : "");
    el.dataset.name = name.toLowerCase();
    el.dataset.conversationId = row.conversation_id;
    el.innerHTML = avatar +
      '<div class="chatmeta"><strong>' + escapeHtml(name) + '</strong><span>' +
      escapeHtml(preview) + '</span></div><div class="chat-row-meta"><time>' +
      escapeHtml(formatChatTime(last?.created_at)) + '</time>' +
      (row.hasUnread ? '<i class="unread-dot" aria-label="Unread message"></i>' : '') + '</div>';
    el.addEventListener("click", () => openConversation(row.conversation_id));
    list.appendChild(el);
  }
}
function renderEmptyState() {
  $("activeName").textContent = "Your messages";
  $("activeStatus").textContent = "Find someone and start a conversation";
  $("activeAvatar").textContent = "c.";
  $("messages").innerHTML = '<div class="empty"><div class="big">✉️</div><strong>No conversations yet</strong><p>Open Search to find someone by username.</p></div>';
}
async function openConversation(id) {
  activeConversation = id;
  $("appRoot").classList.add("show-chat");
  const row = conversations.find(x => x.conversation_id === id);
  if (!row) return;
  renderConversationList();
  $("activeName").textContent = row.label;
  const directProfileId = row.conversations.type === "direct" ? row.otherProfile?.id : null;
  const headerPerson = row.conversations.type === "direct" ? row.otherProfile : null;
  $("activeAvatar").innerHTML = headerPerson?.avatar_url
    ? '<img src="' + escapeHtml(headerPerson.avatar_url) + '" alt="">'
    : escapeHtml(initials(row.label));
  $("activeName").dataset.profileUserId = directProfileId || "";
  $("activeAvatar").dataset.profileUserId = directProfileId || "";
  $("activeStatus").textContent = row.conversations.type === "group" ? "Group conversation" : (row.otherProfile?.username ? "@" + row.otherProfile.username : "Private conversation");
  await markConversationRead(id);
  await loadMessages(id);
  subscribeToMessages(id);
  if (window.matchMedia("(max-width:760px)").matches) $("messages").scrollTop = $("messages").scrollHeight;
}
function showReplyTarget(message) {
  replyTarget = message;
  const sender = profilesById[message.sender_id]?.display_name || profilesById[message.sender_id]?.username || "Message";
  const preview = (message.body || "Attachment").replace(/\s+/g," ").slice(0,54);
  $("replyPreviewText").textContent = sender + ": " + preview + " …";
  $("replyPreview").hidden = false;
  $("messageInput").focus();
}
function clearReplyTarget() {
  replyTarget = null;
  $("replyPreview").hidden = true;
  $("replyPreviewText").textContent = "";
}
async function refreshReactions(messageId) {
  const {data,error} = await supabase.from("message_reactions").select("message_id,user_id,emoji").eq("message_id",messageId);
  if (error) return console.warn("Reaction refresh failed:",error.message);
  reactionsByMessage[messageId] = data || [];
  const node = document.querySelector('[data-message-id="' + messageId + '"]');
  if (node) renderReactionList(node,messageId);
}
function renderReactionList(node,messageId) {
  let list = node.querySelector(".reaction-list");
  if (!list) {
    list = document.createElement("div");
    list.className = "reaction-list";
    node.querySelector(".bubble")?.appendChild(list);
  }
  list.innerHTML = "";
  const grouped = new Map();
  for (const row of reactionsByMessage[messageId] || []) {
    const item = grouped.get(row.emoji) || {count:0,mine:false};
    item.count++;
    if (row.user_id === currentUser.id) item.mine = true;
    grouped.set(row.emoji,item);
  }
  for (const [emoji,item] of grouped) {
    const button = document.createElement("button");
    button.type = "button";
    button.className = "reaction-chip" + (item.mine ? " mine" : "");
    button.textContent = emoji + " " + item.count;
    button.addEventListener("click",() => toggleReaction(messageId,emoji));
    list.appendChild(button);
  }
  if (!grouped.size) list.remove();
}
async function toggleReaction(messageId,emoji) {
  const existing = (reactionsByMessage[messageId] || []).find(row => row.user_id === currentUser.id && row.emoji === emoji);
  const result = existing
    ? await supabase.from("message_reactions").delete().eq("message_id",messageId).eq("user_id",currentUser.id).eq("emoji",emoji)
    : await supabase.from("message_reactions").insert({message_id:messageId,user_id:currentUser.id,emoji});
  if (result.error) return notice(result.error.message || "Reaction failed.");
  await refreshReactions(messageId);
}
async function editMessage(message) {
  const next = prompt("Edit your message:",message.body || "");
  if (next === null || next.trim() === message.body) return;
  if (!next.trim()) return notice("A message can't be empty.");
  const {error} = await supabase.from("messages").update({body:next.trim(),edited_at:new Date().toISOString()}).eq("id",message.id).eq("sender_id",currentUser.id);
  if (error) return notice(error.message || "Couldn't edit message.");
  await loadMessages(activeConversation);
}
async function deleteMessage(message) {
  if (!confirm("Delete this message for everyone?")) return;
  const {error} = await supabase.from("messages").delete().eq("id",message.id).eq("sender_id",currentUser.id);
  if (error) return notice(error.message || "Couldn't delete message.");
  await loadMessages(activeConversation);
}
function hiddenMessageIds(){try{return new Set(JSON.parse(localStorage.getItem("chitchat:hidden:"+currentUser.id+":"+activeConversation)||"[]"));}catch{return new Set();}}
function hideMessageForMe(m){const ids=hiddenMessageIds();ids.add(m.id);localStorage.setItem("chitchat:hidden:"+currentUser.id+":"+activeConversation,JSON.stringify([...ids]));document.querySelector('[data-message-id="'+m.id+'"]')?.remove();closeMessageMenu();}
async function copyMessage(m){try{await navigator.clipboard.writeText(m.body||"Attachment");notice("Message copied");}catch{notice("Clipboard unavailable");}}
async function forwardMessage(m){if(m.attachment_url)return notice("Forwarding media files is coming next. Text and stickers can be forwarded.");const choices=conversations.filter(x=>x.conversation_id!==activeConversation);if(!choices.length)return notice("Start another chat first.");const n=Number(prompt("Forward to which chat?\\n"+choices.map((x,i)=>(i+1)+". "+x.label).join("\\n")));if(!Number.isInteger(n)||n<1||n>choices.length)return;const {error}=await supabase.from("messages").insert({conversation_id:choices[n-1].conversation_id,sender_id:currentUser.id,body:m.body||"",message_type:m.message_type||"text",attachment_url:m.attachment_url||null,reply_to_message_id:null});if(error)return notice(error.message);notice("Forwarded");}
function closeMessageMenu(){document.querySelector(".message-context-menu")?.remove();}
function openMessageMenu(m,anchor){closeMessageMenu();const menu=document.createElement("div");menu.className="message-context-menu";const actions=[...["👍","❤️","😂","🔥","😮","🙏"].map(e=>({label:e,run:()=>toggleReaction(m.id,e)})),{label:"Reply",run:()=>showReplyTarget(m)},{label:"Copy",run:()=>copyMessage(m)},{label:"Forward",run:()=>forwardMessage(m)}];if(m.sender_id===currentUser.id&&m.message_type==="text")actions.push({label:"Edit",run:()=>editMessage(m)});actions.push({label:"Delete for me",run:()=>hideMessageForMe(m)});if(m.sender_id===currentUser.id)actions.push({label:"Delete for everyone",run:()=>deleteMessage(m)});actions.forEach(x=>{const btn=document.createElement("button");btn.type="button";btn.textContent=x.label;btn.onclick=async()=>{closeMessageMenu();await x.run();};menu.appendChild(btn);});document.body.appendChild(menu);const r=anchor.getBoundingClientRect();menu.style.left=Math.max(12,Math.min(r.left,innerWidth-242))+"px";menu.style.top=Math.max(12,Math.min(r.top-12,innerHeight-menu.offsetHeight-12))+"px";setTimeout(()=>document.addEventListener("pointerdown",function dismiss(e){if(!menu.contains(e.target)){closeMessageMenu();document.removeEventListener("pointerdown",dismiss);}} ,{once:true}),0);}
function installMessageGestures(box,m){let timer=null,x=0,y=0,held=false;box.oncontextmenu=e=>{e.preventDefault();openMessageMenu(m,box);};box.addEventListener("pointerdown",e=>{if(e.pointerType==="mouse")return;x=e.clientX;y=e.clientY;held=false;timer=setTimeout(()=>{held=true;openMessageMenu(m,box);},480);});box.addEventListener("pointermove",e=>{if(timer&&(Math.abs(e.clientX-x)>12||Math.abs(e.clientY-y)>18)){clearTimeout(timer);timer=null;}});box.addEventListener("pointerup",e=>{if(timer){clearTimeout(timer);timer=null;}if(held){e.preventDefault();return;}if(e.clientX-x>64&&Math.abs(e.clientY-y)<48)showReplyTarget(m);});box.addEventListener("pointercancel",()=>{clearTimeout(timer);timer=null;});}
function jumpToMessage(id){const node=document.querySelector('[data-message-id="'+id+'"]');if(!node)return notice("Original message isn't loaded.");node.scrollIntoView({behavior:"smooth",block:"center"});node.classList.remove("message-highlight");void node.offsetWidth;node.classList.add("message-highlight");setTimeout(()=>node.classList.remove("message-highlight"),1500);}
function openMediaViewer(source){
  const isVideo=source.tagName==="VIDEO";
  const overlay=document.createElement("div");overlay.className="media-viewer";overlay.setAttribute("role","dialog");overlay.setAttribute("aria-modal","true");
  const close=document.createElement("button");close.className="media-viewer-close";close.type="button";close.setAttribute("aria-label","Close");close.textContent="×";
  const save=document.createElement("button");save.className="media-viewer-save";save.type="button";save.textContent="Save";save.setAttribute("aria-label","Save to gallery");
  save.addEventListener("click",async()=>{
    let path=source.currentSrc||source.src;
    if(!path)return notice("Media is not ready to save.");
    save.disabled=true;save.textContent="Saving…";
    try{
      const albumsResult=await Media.getAlbums();
      let album=(albumsResult.albums||[]).find(item=>item.name==="ChitChat");
      if(!album){await Media.createAlbum({name:"ChitChat"});const refreshed=await Media.getAlbums();album=(refreshed.albums||[]).find(item=>item.name==="ChitChat");}
      if(!album)throw new Error("Could not create the ChitChat gallery album.");
      let nativePath=source.dataset.nativeFileUri||null;
      if(!nativePath&&source.dataset.messageId){const cached=await cacheMediaFile(source.dataset.messageId,path,isVideo?"video/mp4":"image/jpeg");if(cached){nativePath=cached.uri;source.dataset.nativeFileUri=cached.uri;}}
      const options={path:nativePath||path,albumIdentifier:album.identifier,fileName:"ChitChat-"+Date.now()};
      if(isVideo)await Media.saveVideo(options);else await Media.savePhoto(options);
      notice("Saved to your ChitChat gallery!");
      save.textContent="Saved ✓";
    }catch(error){console.warn("Gallery save failed:",error);notice(error.message||"Could not save media.");save.disabled=false;save.textContent="Save";}
  });
  const media=document.createElement(isVideo?"video":"img");media.className="media-viewer-content";media.src=source.currentSrc||source.src;media.alt=source.alt||"Shared media";
  if(isVideo){media.controls=true;media.autoplay=true;media.playsInline=true;media.muted=source.muted;}
  const dismiss=()=>{if(isVideo)media.pause();if(document.fullscreenElement)document.exitFullscreen().catch(()=>{});overlay.remove();document.removeEventListener("keydown",onKey);};
  const onKey=e=>{if(e.key==="Escape")dismiss();};
  close.addEventListener("click",dismiss);overlay.addEventListener("click",e=>{if(e.target===overlay)dismiss();});
  if(Capacitor.isNativePlatform())overlay.append(save);
  overlay.append(close,media);document.body.appendChild(overlay);document.addEventListener("keydown",onKey);
  if(Capacitor.isNativePlatform()&&source.dataset.messageId&&!source.dataset.nativeFileUri){cacheMediaFile(source.dataset.messageId,source.currentSrc||source.src,isVideo?"video/mp4":"image/jpeg").then(cached=>{if(cached)source.dataset.nativeFileUri=cached.uri;}).catch(error=>console.warn("Offline media cache failed:",error));}
  if(isVideo){media.play().catch(()=>{});if(overlay.requestFullscreen)overlay.requestFullscreen().catch(()=>{});}
}
async function renderMessage(message){if(hiddenMessageIds().has(message.id))return null;const mine=message.sender_id===currentUser.id,sender=profilesById[message.sender_id]||(mine?currentProfile:null),name=sender?.display_name||sender?.username||(mine?"You":"Member"),box=document.createElement("div");box.className="msg"+(mine?" mine":"")+([ "image","video" ].includes(message.message_type)?" has-media":"");box.dataset.messageId=message.id;box.dataset.createdAt=message.created_at;box.dataset.senderId=message.sender_id;const avatar=document.createElement("div");avatar.className="avatar"+(mine?"":" purple");avatar.innerHTML=sender?.avatar_url?'<img src="'+escapeHtml(sender.avatar_url)+'" alt="">':escapeHtml(initials(name));const bubble=document.createElement("div");bubble.className="bubble";if(message.reply_to_message_id){const original=messagesById[message.reply_to_message_id],q=document.createElement("button");q.type="button";q.className="reply-quote";q.textContent=original?((profilesById[original.sender_id]?.display_name||profilesById[original.sender_id]?.username||"Message")+": "+(original.body||"Attachment").replace(/\\s+/g," ").slice(0,48)+" …"):"Original message …";q.onclick=()=>jumpToMessage(message.reply_to_message_id);bubble.appendChild(q);}if(message.message_type==="sticker"){const st=document.createElement("div");st.className="sticker";st.textContent=message.body;bubble.appendChild(st);}else if(["image","video"].includes(message.message_type)&&(message.attachment_url||message.localPreviewUrl)){let mediaUrl=message.localPreviewUrl||null;let cachedMedia=null;if(!mediaUrl&&Capacitor.isNativePlatform()){try{cachedMedia=await getCachedMedia(message.id);if(cachedMedia)mediaUrl=cachedMedia.webviewUrl;}catch(cacheError){console.warn("Local media lookup failed:",cacheError);}}if(!mediaUrl){const {data,error}=await supabase.storage.from("chat-uploads").createSignedUrl(message.attachment_url,3600);if(!error&&data?.signedUrl)mediaUrl=data.signedUrl;}if(mediaUrl){const media=document.createElement(message.message_type==="image"?"img":"video");media.src=mediaUrl;media.alt="Shared media";media.className="chat-media";media.dataset.messageId=message.id;if(cachedMedia)media.dataset.nativeFileUri=cachedMedia.uri;if(message.message_type==="video"){media.controls=true;media.playsInline=true;media.preload="metadata";}media.addEventListener("click",()=>openMediaViewer(media));bubble.appendChild(media);}else bubble.append("Attachment unavailable");if(message.body){const cap=document.createElement("div");cap.textContent=message.body;bubble.appendChild(cap);}}else bubble.append(document.createTextNode(message.body||""));const stamp=document.createElement("span");stamp.className="stamp";const row=conversations.find(x=>x.conversation_id===activeConversation),others=(row?.members||[]).filter(x=>x.user_id!==currentUser.id),read=mine&&others.length&&others.every(x=>x.last_read_at&&new Date(x.last_read_at)>=new Date(message.created_at));stamp.textContent=new Date(message.created_at).toLocaleTimeString([],{hour:"2-digit",minute:"2-digit"});if(mine&&message.sending){const state=document.createElement("span");state.className="message-sending-label";state.textContent=" · Sending";const clock=document.createElement("span");clock.className="message-sending-clock";clock.setAttribute("aria-label","Sending");clock.innerHTML='<svg viewBox="0 0 16 16" aria-hidden="true"><circle cx="8" cy="8" r="6.1"></circle><path d="M8 4.5V8l2.3 1.4"></path></svg>';stamp.append(state,clock);box.classList.add("sending");}else{stamp.append(document.createTextNode((mine?(read?" ✓✓":" ✓"):"")+(message.edited_at?" · edited":"")));}bubble.appendChild(stamp);box.append(avatar,bubble);renderReactionList(box,message.id);installMessageGestures(box,message);return box;}
async function loadMessages(id) {
  const box = $("messages");
  let cached = [];
  try { cached = await getCachedMessages(id, 150); } catch (e) { console.warn("Local chat cache unavailable:", e); }
  const renderRows = async rows => {
    messagesById = Object.fromEntries(rows.map(message => [message.id,message]));
    reactionsByMessage = {};
    const messageIds = rows.map(message => message.id);
    if (messageIds.length) {
      const {data:reactionRows,error:reactionError} = await supabase.from("message_reactions").select("message_id,user_id,emoji").in("message_id",messageIds);
      if (reactionError) console.warn("Could not load reactions:",reactionError.message);
      for (const reaction of reactionRows || []) (reactionsByMessage[reaction.message_id] ||= []).push(reaction);
    }
    box.innerHTML = '<div class="day">YOUR CONVERSATION</div>';
    applyChatWallpaper(id);
    for (const message of rows) {
      const node = await renderMessage(message);
      if (!node) continue;
      node.dataset.messageId = message.id;
      box.appendChild(node);
    }
    box.scrollTop = box.scrollHeight;
  };
  if (cached.length) await renderRows(cached);
  try {
    const newest = await getNewestCachedMessageTime(id);
    let query = supabase.from("messages").select("*").eq("conversation_id", id);
    if (newest) {
      query = query.gt("created_at", newest).order("created_at", {ascending:true}).limit(500);
    } else {
      query = query.order("created_at", {ascending:false}).limit(150);
    }
    const {data,error} = await query;
    if (error) throw error;
    const remoteRows = newest ? (data || []) : (data || []).reverse();
    if (remoteRows.length) await cacheMessages(remoteRows);
    const merged = new Map(cached.map(message => [message.id,message]));
    for (const message of remoteRows) merged.set(message.id,message);
    const rows = [...merged.values()].sort((a,b)=>new Date(a.created_at)-new Date(b.created_at)).slice(-150);
    await renderRows(rows);
  } catch (error) {
    if (!cached.length) throw error;
    console.warn("Showing locally saved messages while sync is unavailable:", error.message);
  }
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
    .on("postgres_changes", {event:"*",schema:"public",table:"message_reactions"}, async payload => {
      const changedId = payload.new?.message_id || payload.old?.message_id;
      if (changedId && messagesById[changedId] && activeConversation===id) await refreshReactions(changedId);
    })
    .on("postgres_changes", {event:"INSERT",schema:"public",table:"messages",filter:"conversation_id=eq." + id}, async payload => {
      const msg = payload.new;
      if (msg.sender_id !== currentUser.id) {
        const { data } = await supabase.from("profiles").select("id,username,display_name").eq("id", msg.sender_id).maybeSingle();
        if (data) profilesById[data.id] = data;
      }
      if (activeConversation === id) {
        messagesById[msg.id] = msg;
        cacheMessages([msg]).catch(error => console.warn("Could not cache incoming message:", error));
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
async function sendMessage(body, type = "text", attachmentUrl = null, pendingNode = null, pendingMessage = null) {
  if ((!activeConversation && !pendingMessage?.conversation_id) || (!body.trim() && !attachmentUrl)) return;
  const conversationId = pendingMessage?.conversation_id || activeConversation;
  const tempId = pendingMessage?.id || ("sending-" + crypto.randomUUID());
  const optimistic = pendingMessage || {
    id: tempId, conversation_id: conversationId, sender_id: currentUser.id,
    body: body.trim(), message_type: type, attachment_url: attachmentUrl,
    reply_to_message_id: replyTarget?.id || null, created_at: new Date().toISOString(),
    sending: true
  };
  optimistic.attachment_url = attachmentUrl;
  const box = $("messages");
  const optimisticNode = pendingNode || (conversationId === activeConversation ? await renderMessage(optimistic) : null);
  if (optimisticNode && box && !optimisticNode.isConnected) { optimisticNode.dataset.messageId = tempId; box.appendChild(optimisticNode); box.scrollTop = box.scrollHeight; }
  try {
    const { data, error } = await supabase.from("messages").insert({
      conversation_id: conversationId, sender_id: currentUser.id,
      body: body.trim(), message_type: type, attachment_url: attachmentUrl,
      reply_to_message_id: optimistic.reply_to_message_id
    }).select("*").single();
    if (error) throw error;
    clearReplyTarget();
    if (conversationId === activeConversation) {
      const currentBox = $("messages");
      const serverNode = currentBox?.querySelector('[data-message-id="' + data.id + '"]');
      if (serverNode) {
        optimisticNode?.remove();
        if (optimistic.localPreviewUrl) URL.revokeObjectURL(optimistic.localPreviewUrl);
      } else if (optimisticNode) {
        optimisticNode.dataset.messageId = data.id;
        optimisticNode.dataset.createdAt = data.created_at;
        optimisticNode.classList.remove("sending");
        const localMedia = optimisticNode.querySelector(".chat-media");
        if (localMedia && optimistic.localPreviewUrl) {
          const {data:mediaData,error:mediaError}=await supabase.storage.from("chat-uploads").createSignedUrl(attachmentUrl,3600);
          if (!mediaError && mediaData?.signedUrl) localMedia.src=mediaData.signedUrl;
          URL.revokeObjectURL(optimistic.localPreviewUrl);
        }
        const stamp = optimisticNode.querySelector(".stamp");
        if (stamp) {
          const row = conversations.find(x => x.conversation_id === conversationId);
          const others = (row?.members || []).filter(x => x.user_id !== currentUser.id);
          const read = others.length && others.every(x => x.last_read_at && new Date(x.last_read_at) >= new Date(data.created_at));
          stamp.textContent = new Date(data.created_at).toLocaleTimeString([],{hour:"2-digit",minute:"2-digit"}) + (read ? " ✓✓" : " ✓");
        }
      }
      messagesById[data.id] = data;
      cacheMessages([data]).catch(error => console.warn("Could not cache sent message:", error));
    } else if (optimistic.localPreviewUrl) {
      URL.revokeObjectURL(optimistic.localPreviewUrl);
    }
  } catch (error) {
    optimisticNode?.remove();
    if (optimistic.localPreviewUrl) URL.revokeObjectURL(optimistic.localPreviewUrl);
    throw error;
  }
}
async function uploadMedia(file, kind) {
  if (!activeConversation) return notice("Open a conversation first.");
  const allowed = kind === "image"
    ? ["image/jpeg","image/png","image/webp","image/gif"]
    : ["video/mp4","video/webm"];
  if (!allowed.includes(file.type)) return notice("That file type isn't supported.");
  if (file.size > 25 * 1024 * 1024) return notice("Files must be under 25 MB.");
  const conversationId=activeConversation;
  const path = conversationId + "/" + currentUser.id + "/" + crypto.randomUUID();
  const previewUrl=URL.createObjectURL(file);
  const optimistic={id:"sending-"+crypto.randomUUID(),conversation_id:conversationId,sender_id:currentUser.id,body:"",message_type:kind,attachment_url:null,localPreviewUrl:previewUrl,reply_to_message_id:replyTarget?.id||null,created_at:new Date().toISOString(),sending:true};
  const optimisticNode=await renderMessage(optimistic);
  if(conversationId===activeConversation&&optimisticNode){optimisticNode.dataset.messageId=optimistic.id;$("messages").appendChild(optimisticNode);$("messages").scrollTop=$("messages").scrollHeight;}
  notice("Uploading media...");
  try {
    const { error: uploadError } = await supabase.storage.from("chat-uploads").upload(path, file, {contentType:file.type,upsert:false});
    if(uploadError) throw uploadError;
    await sendMessage("",kind,path,optimisticNode,optimistic);
  } catch (e) {
    optimisticNode?.remove();URL.revokeObjectURL(previewUrl);
    await supabase.storage.from("chat-uploads").remove([path]);
    throw e;
  }
}
async function startConversation(prefilledUsername = null) {
  const entry = prefilledUsername || prompt("Enter username(s), separated by commas, to start a chat or group:");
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
  const mineIds = conversations
    .filter(row => row.conversations.type === "direct")
    .map(row => row.conversation_id);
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

async function loadStories() {
  const rail = $("storyRail");
  if (!rail || !currentUser) return;
  const {data,error} = await supabase.from("stories")
    .select("id,user_id,body,background,created_at,expires_at")
    .gt("expires_at",new Date().toISOString()).order("created_at",{ascending:false}).limit(60);
  if (error) { rail.innerHTML='<div class="story-loading">Could not load updates.</div>'; console.warn("Updates unavailable:",error.message); return; }
  activeStories=data||[];
  const ids=[...new Set(activeStories.map(item=>item.user_id))];
  const {data:people}=ids.length?await supabase.from("profiles").select("id,username,display_name,avatar_url").in("id",ids):{data:[]};
  const byId=Object.fromEntries((people||[]).map(person=>[person.id,person]));
  rail.innerHTML="";
  const ownStory=activeStories.find(item=>item.user_id===currentUser.id);
  if(!ownStory){
    const add=document.createElement("button");add.className="story-add";add.type="button";
    add.innerHTML='<span class="story-ring add-ring">+</span><small>Your story</small>';
    add.addEventListener("click",createStory);rail.appendChild(add);
  }
  const grouped=new Map();
  for(const story of activeStories)if(!grouped.has(story.user_id))grouped.set(story.user_id,story);
  for(const [userId,story] of grouped){
    const person=byId[userId]||{},name=person.display_name||person.username||"Member";
    const button=document.createElement("button");button.className="story-item";button.type="button";
    const ring=document.createElement("span");ring.className="story-ring";
    if(person.avatar_url){const photo=document.createElement("img");photo.src=person.avatar_url;photo.alt="";photo.style.cssText="width:100%;height:100%;object-fit:cover;border-radius:50%";ring.appendChild(photo);}
    else ring.textContent=initials(name);
    const label=document.createElement("small");label.textContent=userId===currentUser.id?"You":name.split(" ")[0];
    button.append(ring,label);button.addEventListener("click",()=>viewStory(story,byId));rail.appendChild(button);
  }
}
async function createStory() {
  if(activeStories.some(item=>item.user_id===currentUser.id)){notice("You already have an active story. Delete it before adding another.");return;}
  const body=prompt("Share a short update (up to 240 characters):");
  if(!body?.trim())return;
  const backgrounds=["sage","moss","clay","ocean","plum"];
  const background=backgrounds[Math.floor(Math.random()*backgrounds.length)];
  const {error}=await supabase.from("stories").insert({user_id:currentUser.id,body:body.trim().slice(0,240),background});
  if(error)return notice(error.message||"Couldn't post story.");
  await loadStories();notice("Your story is live for 24 hours.");
}
function viewStory(story,peopleById={}) {
  const person=peopleById[story.user_id]||{};
  $("storyViewerUser").textContent=(person.display_name||person.username||"Member")+" · "+new Date(story.created_at).toLocaleString([],{hour:"2-digit",minute:"2-digit",month:"short",day:"numeric"});
  $("storyViewerBody").textContent=story.body||"";
  $("storyViewer").querySelector(".story-viewer-card").dataset.bg=story.background||"sage";
  const actions=$("storyViewerActions");actions.innerHTML="";
  const expires=document.createElement("span");expires.textContent="Disappears after 24 hours";actions.appendChild(expires);
  if(story.user_id===currentUser.id){
    const remove=document.createElement("button");remove.type="button";remove.textContent="Delete story";
    remove.addEventListener("click",async()=>{const result=await supabase.from("stories").delete().eq("id",story.id);if(result.error)return notice(result.error.message);closeStoryViewer();await loadStories();notice("Story deleted.");});
    actions.appendChild(remove);
  }
  $("storyViewer").hidden=false;
}
function closeStoryViewer() { $("storyViewer").hidden=true; }


function applyAppearance(settings = {}) {
  const root = document.documentElement;
  const theme = settings.theme || localStorage.getItem("cc-theme") || "dark";
  const savedAccent = localStorage.getItem("cc-accent");
  const accent = settings.accent || (!savedAccent || ["#9ab4a8","#8fa99f","#d5e4dc"].includes(savedAccent.toLowerCase()) ? "#d1d1d4" : savedAccent);
  const density = settings.density || localStorage.getItem("cc-density") || "comfortable";
  root.classList.toggle("theme-light", theme === "light");
  root.classList.toggle("theme-custom",theme==="custom");
  root.style.setProperty("--accent", accent);
  root.style.setProperty("--accent2", accent);
  root.style.setProperty("--cc-accent", accent);
  document.body.dataset.density = density;
  localStorage.setItem("cc-theme", theme);
  localStorage.setItem("cc-accent", accent);
  localStorage.setItem("cc-density", density);
  if(theme==="custom")root.style.setProperty("--bg",localStorage.getItem("cc-custom-bg")||"#101014");
  applySavedCustomizations();
}
function applySavedCustomizations(){
  const body=document.body,root=document.documentElement;
  const fonts={system:'Inter,"Segoe UI",system-ui,sans-serif',rounded:'"Trebuchet MS",system-ui,sans-serif',serif:'Georgia,serif',mono:'"SFMono-Regular",Consolas,monospace'};
  root.style.setProperty("--cc-font",fonts[localStorage.getItem("cc-font")||"system"]||fonts.system);
  body.dataset.bubbles=localStorage.getItem("cc-bubbles")||"soft";
  body.dataset.textSize=localStorage.getItem("cc-text-size")||"normal";
  body.dataset.iconStyle=localStorage.getItem("cc-icon-style")||"outline";
  const color=localStorage.getItem("cc-bubble-color");
  root.style.setProperty("--mine-bubble",color||"#303036");
  const nav=document.querySelector("#mobileNav");
  if(nav){
    const order=(localStorage.getItem("cc-nav-order")||"default").split("-")[0];
    const preferred=localStorage.getItem("cc-nav-order")||"default";
    const sequence=preferred==="profile-first"?["profile","chats","search-people"]:preferred==="search-first"?["search-people","chats","profile"]:["chats","search-people","profile"];
    sequence.forEach(id=>{const button=nav.querySelector('[data-section="'+id+'"]');if(button)nav.appendChild(button);});
  }
}
function applyChatWallpaper(id){
  const box=$("messages");if(!box)return;
  const map=JSON.parse(localStorage.getItem("cc-chat-wallpapers")||"{}");
  const color=map[id]||localStorage.getItem("cc-wallpaper")||"";
  box.style.backgroundImage="none";box.style.backgroundColor=color||"";
}
function profileEditHasChanges() {
  const originalName = currentProfile?.display_name || currentProfile?.username || "";
  const originalBio = currentProfile?.bio || "";
  const name = $("profileDisplayName")?.value.trim().slice(0,40) ?? originalName;
  const bio = $("profileBio")?.value.trim().slice(0,160) ?? originalBio;
  return name !== originalName || bio !== originalBio || !!pendingProfileAvatarFile || !!pendingProfileBannerFile;
}

function switchSection(section) {
  if (!bypassProfileExitGuard && currentSection === "edit-profile" && section !== "edit-profile" && profileEditHasChanges()) {
    showProfileExitPrompt(section);
    return;
  }
  const root = $("appRoot");
  const valid = ["chats","search-people","notifications","friends","explore","profile","settings","edit-profile","public-profile","mutual-friends"];
  if (!valid.includes(section)) return;
  currentSection = section;
  document.querySelectorAll("[data-section]").forEach(button => button.classList.toggle("active", button.dataset.section === section || (["friends","settings","edit-profile"].includes(section) && button.dataset.section === "profile")));
  if (section === "chats") {
    root.classList.remove("profile-mode");
    root.classList.remove("search-mode");
    root.classList.remove("section-mode");
    if (window.matchMedia("(max-width:760px)").matches) root.classList.remove("show-chat");
    return;
  }
  root.classList.remove("show-chat");
  root.classList.add("section-mode");
  root.classList.toggle("profile-mode", ["profile","friends","settings","edit-profile","public-profile","mutual-friends"].includes(section));
  root.classList.toggle("search-mode", section === "search-people");
  renderSection(section);
}
function sectionShell(kicker,title,description,content) {
  const backTarget = kicker.includes("PROFILE") ? "profile" : "chats";
  return '<div class="compact-section-top"><button class="compact-back" type="button" data-open-section="'+backTarget+'" aria-label="Back"><svg class="ico"><use href="#i-arrow-left"/></svg></button><strong>'+title+'</strong><span></span></div><div class="compact-shell-content">'+content+'</div>';
}
async function renderSection(section) {
  const view = $("sectionView");
  if (!view) return;
  if (section === "settings") {
    const theme=localStorage.getItem("cc-theme")||"dark";
    const accent=localStorage.getItem("cc-accent")||"#d1d1d4";
    const bubbleColor=localStorage.getItem("cc-bubble-color")||"";
    const font=localStorage.getItem("cc-font")||"system";
    const wallpaper=localStorage.getItem("cc-wallpaper")||"";
    const navOrder=localStorage.getItem("cc-nav-order")||"default";
    const convOptions=conversations.map(x=>'<option value="'+x.conversation_id+'">'+escapeHtml(x.label)+'</option>').join("");
    view.innerHTML = sectionShell("PROFILE / SETTINGS","Appearance","Make Chit Chat feel like yours.",`
      <div class="appearance-group"><div class="section-kicker">THEME & COLOUR</div>
        <div class="setting-row"><div><strong>Theme</strong><small>Dark, light or your own custom look</small></div><select id="prefTheme"><option value="dark" ${theme==="dark"?"selected":""}>Dark</option><option value="light" ${theme==="light"?"selected":""}>Light</option><option value="custom" ${theme==="custom"?"selected":""}>Custom</option></select></div>
        <div class="setting-row"><div><strong>Accent colour</strong><small>Buttons, highlights and active states</small></div><input id="prefAccent" type="color" value="${accent}"></div>
        <div class="setting-row custom-colour-row"><div><strong>Custom background</strong><small>Used with the Custom theme</small></div><input id="prefCustomBg" type="color" value="${localStorage.getItem("cc-custom-bg")||"#101014"}"></div>
      </div>
      <div class="appearance-group"><div class="section-kicker">CHAT WALLPAPER</div>
        <div class="setting-row"><div><strong>Global wallpaper</strong><small>Choose a background colour for all chats</small></div><input id="prefWallpaper" type="color" value="${wallpaper||"#080809"}"></div>
        <div class="setting-row"><div><strong>Conversation</strong><small>Set a wallpaper for one chat only</small></div><select id="prefWallpaperChat"><option value="">Choose a conversation</option>${convOptions}</select></div>
        <div class="setting-row"><div><strong>Chat-specific colour</strong><small>Overrides the global wallpaper</small></div><input id="prefChatWallpaper" type="color" value="#17171b"></div>
        <button class="section-btn secondary" id="saveChatWallpaper" type="button">Save conversation wallpaper</button>
        <button class="section-btn secondary" id="clearChatWallpaper" type="button">Remove conversation wallpaper</button>
      </div>
      <div class="appearance-group"><div class="section-kicker">MESSAGE BUBBLES</div>
        <div class="setting-row"><div><strong>Bubble shape</strong><small>Change message corner style</small></div><select id="prefBubbles"><option value="soft">Soft</option><option value="crisp">Crisp</option><option value="round">Pill</option></select></div>
        <div class="setting-row"><div><strong>Bubble colour</strong><small>Custom colour for your sent messages</small></div><input id="prefBubbleColor" type="color" value="${bubbleColor||"#303036"}"></div>
        <div class="setting-row"><div><strong>Message text size</strong><small>Adjust chat readability</small></div><select id="prefTextSize"><option value="small">Small</option><option value="normal">Normal</option><option value="large">Large</option></select></div>
      </div>
      <div class="appearance-group"><div class="section-kicker">TYPE & ICONS</div>
        <div class="setting-row"><div><strong>Font</strong><small>Choose a readable typeface</small></div><select id="prefFont"><option value="system">System</option><option value="rounded">Rounded</option><option value="serif">Serif</option><option value="mono">Monospace</option></select></div>
        <div class="setting-row"><div><strong>App icon style</strong><small>Choose the look of navigation icons</small></div><select id="prefIcon"><option value="outline">Outline</option><option value="solid">Solid</option><option value="minimal">Minimal</option></select></div>
        <div class="setting-row"><div><strong>Navigation layout</strong><small>Choose which tab appears first</small></div><select id="prefNavOrder"><option value="default">Chats · Search · Profile</option><option value="profile-first">Profile · Chats · Search</option><option value="search-first">Search · Chats · Profile</option></select></div>
      </div>
      <div class="appearance-group"><div class="section-kicker">MORE</div>
        <div class="setting-row"><div><strong>Layout density</strong><small>Choose how much fits on screen</small></div><select id="prefDensity"><option value="comfortable">Comfortable</option><option value="compact">Compact</option></select></div>
        <div class="setting-row"><div><strong>Reduce animations</strong><small>Keep motion subtle</small></div><input id="prefMotion" type="checkbox" ${localStorage.getItem("cc-reduce-motion")==="true"?"checked":""}></div>
      </div>
      <button class="section-btn" id="saveAppearance">Save appearance</button><button class="section-btn secondary" id="resetAppearance" type="button">Reset settings to default</button><span id="appearanceStatus" class="appearance-status"></span>`);
    $("prefBubbles").value=localStorage.getItem("cc-bubbles")||"soft";
    $("prefTextSize").value=localStorage.getItem("cc-text-size")||"normal";
    $("prefFont").value=font;$("prefIcon").value=localStorage.getItem("cc-icon-style")||"outline";
    $("prefNavOrder").value=navOrder;$("prefDensity").value=localStorage.getItem("cc-density")||"comfortable";
  } else if (section === "public-profile") {
    view.innerHTML = '<div class="compact-section-top"><button class="compact-back" type="button" data-open-section="'+profileReturnSection+'" aria-label="Back"><svg class="ico"><use href="#i-arrow-left"/></svg></button><strong>Profile</strong><span></span></div><div id="publicProfileView" class="public-profile-view">Loading profile…</div>';
    if (activePublicProfileId) await showPublicProfile(activePublicProfileId);
  } else if (section === "mutual-friends") {
    view.innerHTML = '<div class="compact-section-top"><button class="compact-back" type="button" data-open-section="public-profile" aria-label="Back"><svg class="ico"><use href="#i-arrow-left"/></svg></button><strong>Mutual Friends</strong><span></span></div><div id="mutualFriendsView" class="mutual-friends-view">Loading mutual friends…</div>';
    await loadMutualFriends(activePublicProfileId);
  } else if (section === "search-people") {
    view.innerHTML = '<div class="compact-section-top search-section-top"><strong>Find Friends</strong></div><div class="compact-section-content"><label class="compact-search-label"><input id="peopleSearchInput" placeholder="Search by username" autocomplete="off" spellcheck="false" aria-label="Search by username"></label><div id="peopleSearchResults" class="compact-search-results"></div></div>';
  } else if (section === "notifications") {
    view.innerHTML = '<div class="compact-section-top"><button class="compact-back" type="button" data-open-section="chats" aria-label="Back to chats"><svg class="ico"><use href="#i-arrow-left"/></svg></button><strong>Notifications</strong><span></span></div><div class="compact-notification-content"><div id="friendNotifications"><div class="friend-notifications-empty">Loading notifications…</div></div></div>';
    renderFriendNotifications();
    markFriendNotificationsSeen();
  } else if (section === "friends") {
    view.innerHTML = sectionShell("PROFILE / FRIENDS","Friends","People you have connected with.",`<div id="friendLists">Loading friends…</div>`);
    loadFriendships();
  } else if (section === "profile") {
    const name = currentProfile?.display_name || currentProfile?.username || "Your profile";
    const username = currentProfile?.username || "";

    view.innerHTML = `
      <div class="profile-page">
        <div class="profile-banner" style="background-color:${escapeHtml(currentProfile?.banner_color || "#24242a")};${currentProfile?.banner_url ? `background-image:url("${escapeHtml(currentProfile.banner_url)}")` : ""}"><button class="profile-banner-close" type="button" data-open-section="chats" aria-label="Back to chats">×</button></div>
        <div class="profile-identity">
          <div class="profile-hero-avatar">${currentProfile?.avatar_url ? '<img src="' + escapeHtml(currentProfile.avatar_url) + '" alt="Profile photo">' : escapeHtml(initials(name))}</div>
          <h1>${escapeHtml(name)}</h1><div class="profile-handle">@${escapeHtml(username)}</div>
          <button class="section-btn profile-edit" type="button" data-open-section="edit-profile">✎ Edit Profile</button>
        </div>
        <div class="profile-tabs" role="tablist" aria-label="Profile sections">
          <button class="active" type="button" data-profile-tab="main">Main</button>
          <button type="button" data-profile-tab="activity">Activity</button>
          <button type="button" data-profile-tab="connections">Connections</button>
        </div>
        <div class="profile-panel" data-profile-panel="main">
          <div class="profile-info-card"><h3>Your account</h3><div class="profile-info-line"><span>Username</span><strong>@${escapeHtml(username)}</strong></div><div class="profile-info-line"><span>Display name</span><strong>${escapeHtml(name)}</strong></div></div>
          <div class="profile-shortcuts">
            <button class="profile-shortcut" type="button" data-open-section="friends"><svg class="ico"><use href="#i-users"/></svg> Friends</button>

          </div>
          <div class="profile-info-card" style="margin-top:13px"><h3>About</h3><p class="own-profile-bio">${escapeHtml(currentProfile?.bio || "No bio yet.")}</p></div>
        </div>
        <div class="profile-panel" data-profile-panel="activity" hidden><div class="profile-info-card"><h3>Activity</h3><p>Your recent chat activity will show up here.</p></div></div>
        <div class="profile-panel" data-profile-panel="connections" hidden><div class="profile-info-card"><h3>Connections</h3><p>Manage friend requests and your people here.</p><button class="section-btn secondary" type="button" data-open-section="friends" style="margin-top:14px">Open Friends</button></div></div>
      </div>`;
  } else if (section === "edit-profile") {
    pendingProfileAvatarFile = null; pendingProfileBannerFile = null;
    if(pendingProfileAvatarPreview) URL.revokeObjectURL(pendingProfileAvatarPreview);
    if(pendingProfileBannerPreview) URL.revokeObjectURL(pendingProfileBannerPreview);
    pendingProfileAvatarPreview = null; pendingProfileBannerPreview = null;
    const name = currentProfile?.display_name || currentProfile?.username || "";
    const avatar = currentProfile?.avatar_url
      ? '<img src="' + escapeHtml(currentProfile.avatar_url) + '" alt="Profile photo">'
      : escapeHtml(initials(name));
    const bannerStyle = currentProfile?.banner_url
      ? 'background-image:url("' + escapeHtml(currentProfile.banner_url) + '");background-size:cover;background-position:center'
      : 'background-color:' + escapeHtml(currentProfile?.banner_color || "#24242a");
    view.innerHTML = sectionShell("PROFILE / EDIT","Edit profile","",`
      <div class="edit-channel">
        <div class="edit-channel-hero">
          <label class="edit-channel-banner" style="${bannerStyle}" title="Change banner photo">
            <input id="profileBannerFile" type="file" accept="image/*">
          </label>
          <label class="edit-channel-avatar-wrap" title="Change profile photo" aria-label="Change profile photo">
            <span class="edit-channel-avatar">${avatar}</span>
            <input id="profileAvatarFile" type="file" accept="image/*">
          </label>
        </div>
        <div class="edit-channel-fields">
          <div class="edit-channel-row">
            <label for="profileDisplayName"><strong>Name</strong><input id="profileDisplayName" value="${escapeHtml(name)}" maxlength="40" placeholder="Your display name"></label>
          </div>
          <div class="edit-channel-row edit-channel-bio">
            <label for="profileBio"><strong>Bio</strong><textarea id="profileBio" maxlength="160" placeholder="A little about you">${escapeHtml(currentProfile?.bio||"")}</textarea></label>
          </div>
        </div>
        <div class="edit-channel-footer">
          <p>Changes to your name, bio and photos appear on your Chit Chat profile.</p>
          <button class="section-btn" id="saveProfileName" type="button">Save changes</button>
        </div>
      </div>`);
  }
}
let friendships = [];
let friendshipProfiles = {};
let friendListFilter = "all";
let activePublicProfileId = null;
let currentSection = "chats";
let profileReturnSection = "chats";
let pendingProfileAvatarFile = null;
let pendingProfileBannerFile = null;
let pendingProfileAvatarPreview = null;
let pendingProfileBannerPreview = null;
let bypassProfileExitGuard = false;

async function saveProfileEdits(destination = "profile") {
  const display_name = $("profileDisplayName")?.value.trim().slice(0,40);
  if (!display_name) return notice("Enter a display name first.");
  const bio = $("profileBio")?.value.trim().slice(0,160) || "";
  const updates = {display_name,bio};
  const uploadedPaths = [];
  for (const [column,file] of [["avatar_url",pendingProfileAvatarFile],["banner_url",pendingProfileBannerFile]]) {
    if (!file) continue;
    const path=currentUser.id+"/"+column+"/"+crypto.randomUUID();
    const {error:uploadError}=await supabase.storage.from("profile-media").upload(path,file,{contentType:file.type||"image/jpeg",upsert:false});
    if(uploadError){if(uploadedPaths.length)await supabase.storage.from("profile-media").remove(uploadedPaths);return notice(uploadError.message);}
    uploadedPaths.push(path);
    updates[column]=supabase.storage.from("profile-media").getPublicUrl(path).data.publicUrl;
  }
  const {error}=await supabase.from("profiles").update(updates).eq("id",currentUser.id);
  if(error){if(uploadedPaths.length)await supabase.storage.from("profile-media").remove(uploadedPaths);return notice(error.message);}
  Object.assign(currentProfile,updates);
  pendingProfileAvatarFile=null;pendingProfileBannerFile=null;
  if(pendingProfileAvatarPreview)URL.revokeObjectURL(pendingProfileAvatarPreview);
  if(pendingProfileBannerPreview)URL.revokeObjectURL(pendingProfileBannerPreview);
  pendingProfileAvatarPreview=null;pendingProfileBannerPreview=null;
  renderProfile();
  bypassProfileExitGuard=true;
  switchSection(destination);
  bypassProfileExitGuard=false;
  notice("Profile changes saved.");
}
function showProfileExitPrompt(destination) {
  if($("profileExitPrompt"))return;
  const modal=document.createElement("div");
  modal.id="profileExitPrompt";modal.className="profile-exit-backdrop";
  modal.innerHTML='<div class="profile-exit-card" role="dialog" aria-modal="true" aria-labelledby="profileExitTitle"><strong id="profileExitTitle">Save profile changes?</strong><p>Your edits have not been saved yet.</p><button type="button" data-profile-save-exit>Save and exit</button><button type="button" data-profile-discard-exit>Exit without saving</button><button type="button" data-profile-stay>Keep editing</button></div>';
  document.body.appendChild(modal);
  modal.addEventListener("click",async event=>{
    if(event.target===modal||event.target.closest("[data-profile-stay]")){modal.remove();return;}
    if(event.target.closest("[data-profile-save-exit]")){modal.remove();await saveProfileEdits(destination);return;}
    if(event.target.closest("[data-profile-discard-exit]")){
      modal.remove();
      if(pendingProfileAvatarPreview)URL.revokeObjectURL(pendingProfileAvatarPreview);
      if(pendingProfileBannerPreview)URL.revokeObjectURL(pendingProfileBannerPreview);
      pendingProfileAvatarFile=null;pendingProfileBannerFile=null;pendingProfileAvatarPreview=null;pendingProfileBannerPreview=null;
      bypassProfileExitGuard=true;switchSection(destination);bypassProfileExitGuard=false;
    }
  });
}
function openImageCropper(file, type = "banner") {
  return new Promise(resolve=>{
    const url=URL.createObjectURL(file),img=new Image();
    img.onload=()=>{
      const overlay=document.createElement("div");
      const isAvatar=type==="avatar";
      overlay.className="banner-crop-screen"+(isAvatar?" avatar-crop-screen":"");
      const cropWidth=isAvatar?800:1200,cropHeight=isAvatar?800:400;
      overlay.innerHTML='<div class="banner-crop-top"><button type="button" data-crop-cancel aria-label="Cancel">‹</button><strong>Crop '+(isAvatar?'profile photo':'banner')+'</strong><button type="button" data-crop-done>Done</button></div><div class="banner-crop-content"><canvas class="banner-crop-canvas" width="'+cropWidth+'" height="'+cropHeight+'"></canvas><p>Pinch with two fingers to zoom. Drag with one finger to reposition.</p></div>';
      document.body.appendChild(overlay);
      const canvas=overlay.querySelector("canvas"),ctx=canvas.getContext("2d");
      let scale=1,offsetX=0,offsetY=0,drag=null,pinch=null;
      const pointers=new Map();
      const base=Math.max(canvas.width/img.width,canvas.height/img.height);
      const distance=(a,b)=>Math.hypot(a.x-b.x,a.y-b.y);
      const midpoint=(a,b)=>({x:(a.x+b.x)/2,y:(a.y+b.y)/2});
      const draw=()=>{
        const w=img.width*base*scale,h=img.height*base*scale;
        const maxX=Math.max(0,(w-canvas.width)/2),maxY=Math.max(0,(h-canvas.height)/2);
        offsetX=Math.max(-maxX,Math.min(maxX,offsetX));offsetY=Math.max(-maxY,Math.min(maxY,offsetY));
        ctx.clearRect(0,0,canvas.width,canvas.height);
        ctx.drawImage(img,(canvas.width-w)/2+offsetX,(canvas.height-h)/2+offsetY,w,h);
      };
      draw();
      canvas.addEventListener("pointerdown",e=>{
        canvas.setPointerCapture(e.pointerId);
        pointers.set(e.pointerId,{x:e.clientX,y:e.clientY});
        if(pointers.size===2){
          const pts=[...pointers.values()],mid=midpoint(pts[0],pts[1]);
          pinch={distance:distance(pts[0],pts[1]),scale,offsetX,offsetY,midX:mid.x,midY:mid.y};
          drag=null;
        }else if(pointers.size===1){
          drag={x:e.clientX,y:e.clientY,ox:offsetX,oy:offsetY};
        }
      });
      canvas.addEventListener("pointermove",e=>{
        if(!pointers.has(e.pointerId))return;
        pointers.set(e.pointerId,{x:e.clientX,y:e.clientY});
        const rect=canvas.getBoundingClientRect();
        if(pointers.size>=2 && pinch){
          const pts=[...pointers.values()],mid=midpoint(pts[0],pts[1]);
          scale=Math.max(1,Math.min(4,pinch.scale*distance(pts[0],pts[1])/Math.max(1,pinch.distance)));
          const ratio=scale/pinch.scale;
          const midCanvasX=(pinch.midX-rect.left)*canvas.width/rect.width-canvas.width/2;
          const midCanvasY=(pinch.midY-rect.top)*canvas.height/rect.height-canvas.height/2;
          offsetX=midCanvasX+(pinch.offsetX-midCanvasX)*ratio+(mid.x-pinch.midX)*canvas.width/rect.width;
          offsetY=midCanvasY+(pinch.offsetY-midCanvasY)*ratio+(mid.y-pinch.midY)*canvas.height/rect.height;
          draw();
        }else if(pointers.size===1 && drag){
          offsetX=drag.ox+(e.clientX-drag.x)*canvas.width/rect.width;
          offsetY=drag.oy+(e.clientY-drag.y)*canvas.height/rect.height;
          draw();
        }
      });
      const releasePointer=e=>{
        pointers.delete(e.pointerId);
        if(pointers.size<2)pinch=null;
        if(pointers.size===1){
          const p=[...pointers.values()][0];drag={x:p.x,y:p.y,ox:offsetX,oy:offsetY};
        }else drag=null;
      };
      canvas.addEventListener("pointerup",releasePointer);
      canvas.addEventListener("pointercancel",releasePointer);
      const cleanup=result=>{overlay.remove();URL.revokeObjectURL(url);resolve(result);};
      overlay.querySelector("[data-crop-cancel]").onclick=()=>cleanup(null);
      overlay.querySelector("[data-crop-done]").onclick=()=>canvas.toBlob(blob=>cleanup(blob?new File([blob],type==="avatar"?"profile-photo.jpg":"banner.jpg",{type:"image/jpeg"}):null),"image/jpeg",.92);
    };
    img.onerror=()=>{URL.revokeObjectURL(url);resolve(null);};
    img.src=url;
  });
}
function openBannerCropper(file){return openImageCropper(file,"banner");}
function openAvatarCropper(file){return openImageCropper(file,"avatar");}
async function sampleImageColor(url) {
  const img=new Image();img.crossOrigin="anonymous";img.src=url;
  await new Promise((resolve,reject)=>{img.onload=resolve;img.onerror=reject;});
  const canvas=document.createElement("canvas");canvas.width=24;canvas.height=24;
  const ctx=canvas.getContext("2d",{willReadFrequently:true});ctx.drawImage(img,0,0,24,24);
  const d=ctx.getImageData(0,0,24,24).data;let r=0,g=0,b=0,n=0;
  for(let i=0;i<d.length;i+=4){if(d[i+3]<100)continue;r+=d[i];g+=d[i+1];b+=d[i+2];n++;}
  return n?"#"+[r/n,g/n,b/n].map(v=>Math.round(v).toString(16).padStart(2,"0")).join(""):"#24242a";
}
function pairFor(userId) {
  return [currentUser.id,userId].sort();
}
function friendshipStatus(userId) {
  const pair = pairFor(userId);
  return friendships.find(row => row.user_a === pair[0] && row.user_b === pair[1]) || null;
}
function notificationSeenKey() { return "chitchat:friend-notifications-seen:" + currentUser.id; }
function getSeenNotificationKeys() {
  try { return new Set(JSON.parse(localStorage.getItem(notificationSeenKey()) || "[]")); }
  catch { return new Set(); }
}
function renderFriendNotifications() {
  const panel = $("friendNotifications");
  const badges = document.querySelectorAll("#friendNotificationBadge");
  if (!currentUser) return;
  const incoming = friendships.filter(row=>row.status==="pending" && row.requested_by!==currentUser.id);
  const outgoing = friendships.filter(row=>row.requested_by===currentUser.id);
  const notifications = [
    ...incoming.map(row=>({row,kind:"incoming",key:row.id+":incoming"})),
    ...outgoing.map(row=>({row,kind:row.status==="accepted"?"accepted":"pending",key:row.id+":"+(row.status==="accepted"?"accepted":"pending")}))
  ];
  const seen = getSeenNotificationKeys();
  const unread = notifications.filter(item=>!seen.has(item.key)).length;
  badges.forEach(badge => {
    badge.textContent = unread > 9 ? "9+" : String(unread);
    badge.hidden = unread === 0;
  });
  if (!panel) return;
  if (!notifications.length) {
    panel.innerHTML = '<div class="friend-notifications-empty">You’re all caught up.</div>';
    return;
  }
  panel.innerHTML = '<div class="friend-notifications-heading">Notifications</div>' + notifications.map(item=>{
    const id = item.row.user_a===currentUser.id ? item.row.user_b : item.row.user_a;
    const person = friendshipProfiles[id] || {};
    const name = person.display_name || person.username || "Someone";
    const avatar = person.avatar_url ? '<img src="'+escapeHtml(person.avatar_url)+'" alt="">' : escapeHtml(initials(name));
    if (item.kind==="incoming") {
      return '<div class="friend-notification'+(seen.has(item.key)?"":" unread")+'"><div class="notification-avatar">'+avatar+'</div><div class="notification-copy"><strong>'+escapeHtml(name)+'</strong><span>sent you a friend request</span><div class="notification-actions"><button data-friend-action="accept" data-friendship-id="'+item.row.id+'" data-user-id="'+id+'">Accept</button><button data-friend-action="remove" data-friendship-id="'+item.row.id+'" data-user-id="'+id+'">Decline</button></div></div></div>';
    }
    if (item.kind==="pending") {
      return '<div class="friend-notification'+(seen.has(item.key)?"":" unread")+'"><div class="notification-avatar">'+avatar+'</div><div class="notification-copy"><strong>'+escapeHtml(name)+'</strong><span>Your friend request is waiting for a response</span><small class="notification-status">Pending</small><div class="notification-actions"><button data-friend-action="cancel" data-friendship-id="'+item.row.id+'" data-user-id="'+id+'">Cancel request</button></div></div></div>';
    }
    return '<div class="friend-notification'+(seen.has(item.key)?"":" unread")+'"><div class="notification-avatar">'+avatar+'</div><div class="notification-copy"><strong>'+escapeHtml(name)+'</strong><span>accepted your friend request</span><small class="notification-status">Accepted · You’re now friends</small></div></div>';
  }).join("");
}
function markFriendNotificationsSeen() {
  if (!currentUser) return;
  const keys = friendships.flatMap(row=>{
    if (row.status==="pending" && row.requested_by!==currentUser.id) return [row.id+":incoming"];
    if (row.status==="pending" && row.requested_by===currentUser.id) return [row.id+":pending"];
    if (row.status==="accepted" && row.requested_by===currentUser.id) return [row.id+":accepted"];
    return [];
  });
  const seen = getSeenNotificationKeys();
  keys.forEach(key=>seen.add(key));
  localStorage.setItem(notificationSeenKey(),JSON.stringify([...seen]));
  renderFriendNotifications();
}
function subscribeToFriendNotifications() {
  if (!currentUser) return;
  supabase.channel("friend-notifications-"+currentUser.id)
    .on("postgres_changes",{event:"*",schema:"public",table:"friendships"},payload=>{
      const row = payload.new || payload.old;
      if (row && (row.user_a===currentUser.id || row.user_b===currentUser.id)) {
        loadFriendships().catch(error=>console.warn("Notification refresh failed:",error));
      }
    }).subscribe();
}

async function loadFriendships() {
  const target = $("friendLists");
  if (!currentUser) return;
  const {data,error} = await supabase.from("friendships").select("*")
    .or("user_a.eq."+currentUser.id+",user_b.eq."+currentUser.id)
    .order("updated_at",{ascending:false});
  if (error) {
    if (target) target.textContent = "Could not load friends: " + error.message;
    console.warn("Friendship refresh failed:",error.message);
    return;
  }
  friendships = data || [];
  const ids = [...new Set(friendships.map(row => row.user_a === currentUser.id ? row.user_b : row.user_a))];
  const {data:people,error:peopleError} = ids.length
    ? await supabase.from("profiles").select("id,username,display_name,avatar_url").in("id",ids)
    : {data:[],error:null};
  if (peopleError) {
    if (target) target.textContent = peopleError.message;
    return;
  }
  friendshipProfiles = Object.fromEntries((people||[]).map(person=>[person.id,person]));
  if (target) {
    const filters = ["all","friends","pending","requested"];
    const matching = friendships.filter(row => {
      if (friendListFilter==="friends") return row.status==="accepted";
      if (friendListFilter==="pending") return row.status==="pending" && row.requested_by!==currentUser.id;
      if (friendListFilter==="requested") return row.status==="pending" && row.requested_by===currentUser.id;
      return true;
    }).sort((a,b)=>{
      const aid=a.user_a===currentUser.id?a.user_b:a.user_a;
      const bid=b.user_a===currentUser.id?b.user_b:b.user_a;
      const an=(friendshipProfiles[aid]?.display_name||friendshipProfiles[aid]?.username||"").toLocaleLowerCase();
      const bn=(friendshipProfiles[bid]?.display_name||friendshipProfiles[bid]?.username||"").toLocaleLowerCase();
      return an.localeCompare(bn);
    });
    const counts = {
      all:friendships.length,
      friends:friendships.filter(row=>row.status==="accepted").length,
      pending:friendships.filter(row=>row.status==="pending"&&row.requested_by!==currentUser.id).length,
      requested:friendships.filter(row=>row.status==="pending"&&row.requested_by===currentUser.id).length
    };
    const rowHtml = row => {
      const id=row.user_a===currentUser.id?row.user_b:row.user_a;
      const person=friendshipProfiles[id]||{};
      const name=person.display_name||person.username||"Member";
      const avatar=person.avatar_url?'<img src="'+escapeHtml(person.avatar_url)+'" alt="">':escapeHtml(initials(name));
      const incoming=row.status==="pending"&&row.requested_by!==currentUser.id;
      const outgoing=row.status==="pending"&&row.requested_by===currentUser.id;
      const action=incoming?"accept":outgoing?"cancel":"message";
      const label=incoming?"Approve":outgoing?"Cancel request":"Message";
      return '<div class="friend-person-row"><button class="friend-person-open" type="button" data-view-profile="'+id+'"><span class="friend-person-avatar">'+avatar+'</span><span class="friend-person-copy"><strong>'+escapeHtml(name)+'</strong><small>@'+escapeHtml(person.username||"") + '</small></span></button><button class="friend-primary-action" data-friend-action="'+action+'" data-friendship-id="'+row.id+'" data-user-id="'+id+'">'+label+'</button><button class="friend-remove-action" aria-label="Remove '+escapeHtml(name)+'" title="Remove" data-friend-action="remove" data-friendship-id="'+row.id+'" data-user-id="'+id+'">×</button></div>';
    };
    target.innerHTML='<div class="friend-filter-tabs">'+filters.map(key=>'<button type="button" data-friend-filter="'+key+'" class="'+(friendListFilter===key?"active":"")+'">'+key[0].toUpperCase()+key.slice(1)+' <span>'+counts[key]+'</span></button>').join("")+'</div><div class="friend-people-list">'+(matching.map(rowHtml).join("")||'<p class="section-note">Nothing here yet.</p>')+'</div>';
  }
  renderFriendNotifications();
}
async function searchPeople() {
  const term = $("peopleSearchInput")?.value.trim().replace(/^@/,"").toLowerCase();
  const target = $("peopleSearchResults");
  if (!target) return;
  const suggestions = !term;
  target.innerHTML = suggestions ? '<p class="section-note">People you might know</p>' : '<p class="section-note">Searching…</p>';
  let query = supabase.from("profiles").select("id,username,display_name,avatar_url").neq("id",currentUser.id).limit(suggestions?8:30);
  if(term) query=query.ilike("username","%"+term+"%");
  const {data,error} = await query;
  if (error) { target.textContent = error.message; return; }
  const people = (data||[]).sort((a,b) => {
    const aName=(a.username||"").toLowerCase(), bName=(b.username||"").toLowerCase();
    const aRank=aName.startsWith(term)?0:1, bRank=bName.startsWith(term)?0:1;
    return aRank-bRank || aName.localeCompare(bName);
  });
  target.innerHTML = (suggestions ? '<div class="suggestion-heading">Suggested for you</div>' : "") + people.map(person => {
    const name = person.display_name || person.username;
    const photo = person.avatar_url ? '<img src="'+escapeHtml(person.avatar_url)+'" alt="">' : escapeHtml(initials(name));
    const relation = friendshipStatus(person.id);
    let action="send",label="Send request",disabled="";
    if (relation?.status==="accepted") { action="message"; label="Message"; }
    else if (relation?.requested_by===currentUser.id) { action="cancel"; label="Pending"; }
    else if (relation?.status==="pending") { action="accept"; label="Accept"; }
    return '<div class="search-profile-card"><button class="search-profile-open" type="button" data-view-profile="'+person.id+'"><span class="search-profile-avatar">'+photo+'</span><span class="search-profile-copy"><strong>'+escapeHtml(name)+'</strong><small>@'+escapeHtml(person.username)+'</small></span></button><button class="section-btn secondary search-request-button" data-friend-action="'+action+'" data-user-id="'+person.id+'" '+(relation?.id?'data-friendship-id="'+relation.id+'"':'')+disabled+'>'+label+'</button></div>';
  }).join("") || '<p class="section-note">No matching usernames found.</p>';
}

async function showPublicProfile(userId) {
  const target = $("publicProfileView");
  if (!target) return;
  target.innerHTML = '<div class="profile-skeleton" aria-label="Loading profile"><div class="skeleton-banner"></div><div class="skeleton-profile-body"><div class="skeleton-avatar"></div><div class="skeleton-line skeleton-name"></div><div class="skeleton-line skeleton-handle"></div><div class="skeleton-line skeleton-bio"></div><div class="skeleton-line skeleton-bio short"></div><div class="skeleton-line skeleton-mutual"></div></div><div class="skeleton-actions"><div class="skeleton-button"></div><div class="skeleton-button small"></div></div></div>';
  const {data:person,error} = await supabase.from("profiles").select("id,username,display_name,avatar_url,banner_url,banner_color,bio").eq("id",userId).maybeSingle();
  if (error || !person) { target.textContent = "Profile not found."; return; }
  const pair = pairFor(person.id);
  const {data:relation,error:relationError} = await supabase.from("friendships").select("*").eq("user_a",pair[0]).eq("user_b",pair[1]).maybeSingle();
  if (relationError) { target.textContent = relationError.message; return; }
  const {data:mutuals,error:mutualError} = await supabase.rpc("get_mutual_friends",{target_user:userId});
  if (mutualError) console.warn("Mutual friends unavailable:",mutualError.message);
  const name = person.display_name || person.username;
  const photo = person.avatar_url ? '<img src="'+escapeHtml(person.avatar_url)+'" alt="">' : escapeHtml(initials(name));
  const banner = 'style="background-color:'+escapeHtml(person.banner_color||"#24242a")+';'+(person.banner_url?'background-image:url(&quot;'+escapeHtml(person.banner_url)+'&quot;)':'')+'"';
  const accepted = relation?.status === "accepted";
  let action = "send", label = "Add Friend";
  if (accepted) { action = "message"; label = "Message"; }
  else if (relation?.requested_by === currentUser.id) { action = "cancel"; label = "Request sent"; }
  else if (relation?.status === "pending") { action = "accept"; label = "Approve request"; }
  target.innerHTML = '<div class="public-profile-banner" '+banner+'></div><div class="public-profile-identity"><div class="public-profile-avatar">'+photo+'</div>'+'<h1>'+escapeHtml(name)+'</h1><div class="public-profile-handle">@'+escapeHtml(person.username)+'</div><p class="public-profile-bio">'+escapeHtml(person.bio||"")+'</p><button class="mutual-friends-link" type="button" data-open-mutual="'+person.id+'">'+((mutuals||[]).length)+' mutual friends</button></div><div class="public-profile-actions"><button class="public-profile-primary" data-friend-action="'+action+'" data-user-id="'+person.id+'" '+(relation?.id?'data-friendship-id="'+relation.id+'"':'')+'>'+label+'</button>'+(accepted?'<button class="public-profile-remove" title="Remove friend" aria-label="Remove friend" data-friend-action="remove" data-user-id="'+person.id+'" data-friendship-id="'+relation.id+'">×</button>':'')+'</div>';
}
async function loadMutualFriends(userId) {
  const target=$("mutualFriendsView");
  if(!target||!userId)return;
  target.innerHTML = '<div class="mutual-skeleton" aria-label="Loading mutual friends">'+Array.from({length:5},()=>'<div class="mutual-skeleton-row"><span></span><div><i></i><i></i></div></div>').join("")+'</div>';
  const {data,error}=await supabase.rpc("get_mutual_friends",{target_user:userId});
  if(error){target.textContent="Could not load mutual friends: "+error.message;return;}
  const people=data||[];
  target.innerHTML='<div class="mutual-friend-list">'+(people.map(person=>{
    const name=person.display_name||person.username||"Member";
    const avatar=person.avatar_url?'<img src="'+escapeHtml(person.avatar_url)+'" alt="">':escapeHtml(initials(name));
    return '<div class="friend-person-row"><button class="mutual-person-open" type="button" data-view-profile="'+person.id+'"><span class="friend-person-avatar">'+avatar+'</span><span class="friend-person-copy"><strong>'+escapeHtml(name)+'</strong><small>@'+escapeHtml(person.username||"")+'</small></span></button></div>';
  }).join("")||'<p class="section-note">No mutual friends yet.</p>')+'</div>';
}

async function searchFriends() {
  const term = $("friendSearch")?.value.trim().replace(/^@/,"").toLowerCase();
  const target = $("friendResults");
  if (!term || !target) return;
  const {data,error} = await supabase.from("profiles").select("id,username,display_name,avatar_url")
    .ilike("username","%"+term+"%").neq("id",currentUser.id).limit(12);
  if (error) { target.textContent = error.message; return; }
  target.innerHTML = (data||[]).map(person => {
    const relation = friendshipStatus(person.id);
    let action = "send", label = "Add friend", disabled = "";
    if (relation?.status==="accepted") { action="message"; label="Message"; }
    else if (relation?.requested_by===currentUser.id) { action="cancel"; label="Request sent"; }
    else if (relation?.status==="pending") { action="accept"; label="Accept request"; }
    const avatar=person.avatar_url?'<img src="'+escapeHtml(person.avatar_url)+'" alt="">':escapeHtml(initials(person.display_name||person.username));
    return '<div class="section-row"><div class="avatar">'+avatar+'</div><div class="section-row-copy"><strong>'+escapeHtml(person.display_name||person.username)+'</strong><small>@'+escapeHtml(person.username)+'</small></div><button class="section-btn secondary" data-friend-action="'+action+'" data-user-id="'+person.id+'" '+disabled+'>'+label+'</button></div>';
  }).join("") || '<p class="section-note">No matching usernames found.</p>';
}
async function performFriendAction(button) {
  const action = button.dataset.friendAction;
  const userId = button.dataset.userId;
  const rowId = button.dataset.friendshipId;
  if (action==="send") {
    const [user_a,user_b] = pairFor(userId);
    const {error} = await supabase.from("friendships").insert({user_a,user_b,requested_by:currentUser.id,status:"pending"});
    if (error) throw error;
    notice("Friend request sent.");
  } else if (action==="accept") {
    const {error} = await supabase.from("friendships").update({status:"accepted",updated_at:new Date().toISOString()}).eq("id",rowId).eq("status","pending");
    if (error) throw error;
    notice("Friend request accepted.");
  } else if (action==="cancel" || action==="remove") {
    if (action==="remove" && !window.confirm("Remove this person from your friends?")) return;
    const {error} = await supabase.from("friendships").delete().eq("id",rowId);
    if (error) throw error;
    notice(action==="remove" ? "Friend removed." : "Request removed.");
  } else if (action==="message") {
    const person = friendshipProfiles[userId];
    const username = person?.username || (await supabase.from("profiles").select("username").eq("id",userId).single()).data?.username;
    if (username) { switchSection("chats"); await startConversation(username); }
    return;
  }
  await loadFriendships();
  if ($("friendSearch")?.value.trim()) await searchFriends();
  if ($("peopleSearchInput")?.value.trim()) await searchPeople();
  if ($("publicProfileView") && userId) await showPublicProfile(userId);
}

function updateMobileKeyboardLayout(){
  if(!window.visualViewport||!window.matchMedia("(max-width:760px)").matches)return;
  const viewport=window.visualViewport;
  const keyboard=Math.max(0,window.innerHeight-viewport.height-viewport.offsetTop);
  document.documentElement.style.setProperty("--mobile-keyboard-height",keyboard+"px");
  document.body.classList.toggle("keyboard-open",keyboard>120);
}
if(window.visualViewport){
  window.visualViewport.addEventListener("resize",updateMobileKeyboardLayout);
  window.visualViewport.addEventListener("scroll",updateMobileKeyboardLayout);
  window.addEventListener("resize",updateMobileKeyboardLayout);
}

async function boot() {
  // Keep the startup loader visible while checking the saved session.
  // Only reveal the login screen if there is no valid session.
  $("authForm").addEventListener("submit", async event => {
    event.preventDefault();
    const username = $("authUsername").value.trim().toLowerCase();
    const password = $("authPassword").value;
    if (!/^[a-z0-9_]{3,24}$/.test(username)) return setAuthMessage("Use 3–24 characters: lowercase letters, numbers, or underscores.", true);
    const email = username + "@users.chitchat.invalid";
    $("authSubmit").disabled = true;
    setAuthMessage("Checking username...");
    try {
      // Authenticate first so the public sign-in screen never needs direct access to profiles.
      const login = await supabase.auth.signInWithPassword({email,password});
      if (login.error) {
        if (!/invalid login credentials|invalid email or password/i.test(login.error.message || "")) throw login.error;

        setAuthMessage("Username not found. Creating your account...");
        const { data, error } = await supabase.auth.signUp({
          email, password, options: { data: { username, display_name: username } }
        });
        if (error) {
          if (/already registered|already exists|user already/i.test(error.message || "")) {
            throw new Error("That username already exists, but the password is incorrect.");
          }
          throw error;
        }
        // Supabase may intentionally return an empty identities list for an existing email.
        if (data.user && Array.isArray(data.user.identities) && data.user.identities.length === 0) {
          throw new Error("That username already exists, but the password is incorrect.");
        }
        if (!data.session) {
          setAuthMessage("Account created, but instant sign-in is disabled. The project owner must turn off email confirmations in Supabase Auth settings.");
          return;
        }
      } else {
        setAuthMessage("Signing you in...");
      }
      await startApp();
    } catch (e) { setAuthMessage(e.message || "Authentication failed.", true); }
    finally { $("authSubmit").disabled = false; }
  });

  document.querySelectorAll("[data-section]").forEach(button => button.addEventListener("click", () => switchSection(button.dataset.section)));
  $("sectionView").addEventListener("click", async event => {
    const openSectionButton = event.target.closest("[data-open-section]");
    if (openSectionButton) { switchSection(openSectionButton.dataset.openSection); return; }
    const friendFilter = event.target.closest("[data-friend-filter]");
    if (friendFilter) {
      friendListFilter = friendFilter.dataset.friendFilter;
      await loadFriendships();
      return;
    }
    const profileTab = event.target.closest("[data-profile-tab]");
    if (profileTab) {
      const tab = profileTab.dataset.profileTab;
      document.querySelectorAll("[data-profile-tab]").forEach(button => button.classList.toggle("active", button === profileTab));
      document.querySelectorAll("[data-profile-panel]").forEach(panel => panel.hidden = panel.dataset.profilePanel !== tab);
      return;
    }
    const userButton = event.target.closest("[data-start-user]");
    if (userButton) {
      const username = userButton.dataset.startUser;
      try {
        const {data:person,error} = await supabase.from("profiles").select("id").eq("username",username).maybeSingle();
        if (error) throw error;
        if (!person) return notice("That profile is no longer available.");
        switchSection("chats");
        await startConversation(username);
      } catch (error) { notice(error.message || "Could not start chat."); }
      return;
    }
    const mutualButton = event.target.closest("[data-open-mutual]");
    if (mutualButton) { activePublicProfileId=mutualButton.dataset.openMutual; switchSection("mutual-friends"); return; }
    const profileButton = event.target.closest("[data-view-profile]");
    if (profileButton) { activePublicProfileId=profileButton.dataset.viewProfile; profileReturnSection=currentSection; switchSection("public-profile"); return; }
    const friendAction = event.target.closest("[data-friend-action]");
    if (friendAction) {
      try { await performFriendAction(friendAction); }
      catch (error) { notice(error.message || "Friend action failed."); }
      return;
    }
    
    if (event.target.id === "friendSearchButton") searchFriends();
    if (event.target.id === "sectionAddStory") createStory();
    if (event.target.id === "resetAppearance") {
      if(!confirm("Reset all appearance settings to their defaults? This also clears conversation-specific wallpapers.")) return;
      const keys=["cc-theme","cc-accent","cc-density","cc-bubbles","cc-text-size","cc-reduce-motion","cc-font","cc-icon-style","cc-nav-order","cc-custom-bg","cc-bubble-color","cc-wallpaper","cc-chat-wallpapers"];
      keys.forEach(key=>localStorage.removeItem(key));
      applyAppearance({theme:"dark",accent:"#d1d1d4",density:"comfortable"});
      if(activeConversation) applyChatWallpaper(activeConversation);
      renderSection("settings");
      notice("Appearance settings reset to default.");
      return;
    }
    if (event.target.id === "saveAppearance") {
      applyAppearance({theme:$("prefTheme").value,accent:$("prefAccent").value,density:$("prefDensity").value});
      const values={"cc-bubbles":$("prefBubbles").value,"cc-text-size":$("prefTextSize").value,"cc-reduce-motion":$("prefMotion").checked?"true":"false","cc-font":$("prefFont").value,"cc-icon-style":$("prefIcon").value,"cc-nav-order":$("prefNavOrder").value,"cc-custom-bg":$("prefCustomBg").value,"cc-bubble-color":$("prefBubbleColor").value,"cc-wallpaper":$("prefWallpaper").value};
      Object.entries(values).forEach(([k,v])=>localStorage.setItem(k,v));
      applySavedCustomizations();
      $("appearanceStatus").textContent="Saved ✓";
    }
    if(event.target.id==="saveChatWallpaper"){
      const id=$("prefWallpaperChat").value;if(!id)return notice("Choose a conversation first.");
      const map=JSON.parse(localStorage.getItem("cc-chat-wallpapers")||"{}");map[id]=$("prefChatWallpaper").value;localStorage.setItem("cc-chat-wallpapers",JSON.stringify(map));
      if(activeConversation===id)applyChatWallpaper(id);notice("Conversation wallpaper saved.");
    }
    if(event.target.id==="clearChatWallpaper"){
      const id=$("prefWallpaperChat").value;if(!id)return notice("Choose a conversation first.");
      const map=JSON.parse(localStorage.getItem("cc-chat-wallpapers")||"{}");delete map[id];localStorage.setItem("cc-chat-wallpapers",JSON.stringify(map));
      if(activeConversation===id)applyChatWallpaper(id);notice("Conversation wallpaper removed.");
    }
    if (event.target.id === "useSolidBanner") {
      const color=$("profileBannerColor")?.value || "#24242a";
      const {error}=await supabase.from("profiles").update({banner_url:null,banner_color:color}).eq("id",currentUser.id);
      if(error) return notice(error.message);
      Object.assign(currentProfile,{banner_url:null,banner_color:color});
      renderProfile(); renderSection("profile"); notice("Solid banner colour saved."); return;
    }
    if (event.target.id === "useProfileAmbient") {
      const color=currentProfile?.avatar_url ? await sampleImageColor(currentProfile.avatar_url).catch(()=>null) : null;
      const fallback=color || "#24242a";
      const {error}=await supabase.from("profiles").update({banner_url:null,banner_color:fallback}).eq("id",currentUser.id);
      if(error) return notice(error.message);
      Object.assign(currentProfile,{banner_url:null,banner_color:fallback});
      renderProfile(); renderSection("profile"); notice("Profile photo colour applied to your banner."); return;
    }
    if (event.target.id === "saveProfileName") {
      await saveProfileEdits();
    }
    const storyButton = event.target.closest("[data-open-story]");
    if (storyButton) {
      const story = activeStories.find(item=>item.id===storyButton.dataset.openStory);
      if (story) viewStory(story);
    }
  });
  let peopleSearchTimer = null;
  $("sectionView").addEventListener("change",async event=>{
    const input=event.target;
    if(!["profileAvatarFile","profileBannerFile"].includes(input.id)) return;
    const file=input.files?.[0];
    if(!file) return;
    if(!file.type.startsWith("image/")) return notice("Choose an image file.");
    if(file.size>10*1024*1024) return notice("Images must be under 10 MB.");
    const column=input.id==="profileAvatarFile"?"avatar_url":"banner_url";
    const selectedFile=column==="banner_url" ? await openBannerCropper(file) : await openAvatarCropper(file);
    if(!selectedFile) { input.value=""; return; }
    const preview=URL.createObjectURL(selectedFile);
    if(column==="avatar_url"){
      if(pendingProfileAvatarPreview)URL.revokeObjectURL(pendingProfileAvatarPreview);
      pendingProfileAvatarFile=selectedFile;pendingProfileAvatarPreview=preview;
      const node=document.querySelector(".edit-channel-avatar");
      if(node)node.innerHTML='<img src="'+escapeHtml(preview)+'" alt="Profile photo preview">';
    }else{
      if(pendingProfileBannerPreview)URL.revokeObjectURL(pendingProfileBannerPreview);
      pendingProfileBannerFile=selectedFile;pendingProfileBannerPreview=preview;
      const node=document.querySelector(".edit-channel-banner");
      if(node)node.style.backgroundImage='url("'+preview+'")';
    }
    notice("Photo ready. Save changes to publish it.");
  });
  $("sectionView").addEventListener("input",event=>{
    if(event.target.id==="profileBannerColor"){
      const stage=$("bannerPreviewStage"); if(stage) stage.style.backgroundColor=event.target.value; return;
    }
    if(event.target.id!=="peopleSearchInput") return;
    clearTimeout(peopleSearchTimer);
    peopleSearchTimer=setTimeout(()=>{
      searchPeople().catch(error=>{
        const results=$("peopleSearchResults");
        if(results) results.textContent="Search failed: "+(error?.message||"Please try again.");
      });
    },220);
  });
  $("sectionView").addEventListener("keydown",event=>{
    if(event.key==="Enter" && event.target.id==="peopleSearchInput") {
      event.preventDefault();
      clearTimeout(peopleSearchTimer);
      searchPeople().catch(error=>notice(error.message||"Search failed."));
    }
    if(event.key==="Enter" && event.target.id==="friendSearch")searchFriends();
  });
  applyAppearance();
  document.body.dataset.bubbles = localStorage.getItem("cc-bubbles") || "soft";
  document.body.dataset.textSize = localStorage.getItem("cc-text-size") || "normal";
  document.body.dataset.reduceMotion = localStorage.getItem("cc-reduce-motion") || "false";
  $("cancelReplyButton").addEventListener("click",clearReplyTarget);
  $("searchMessagesButton").addEventListener("click",async () => {
    if (!activeConversation) return notice("Open a chat first.");
    const term = prompt("Search messages in this conversation:");
    if (!term?.trim()) return;
    const {data,error} = await supabase.from("messages").select("id,body").eq("conversation_id",activeConversation).ilike("body","%"+term.trim()+"%").order("created_at",{ascending:false}).limit(1);
    if (error) return notice(error.message || "Search failed.");
    if (!data?.length) return notice("No matching messages.");
    const target = document.querySelector('[data-message-id="' + data[0].id + '"]');
    if (target) { target.scrollIntoView({behavior:"smooth",block:"center"}); target.classList.add("search-hit"); setTimeout(()=>target.classList.remove("search-hit"),1600); }
    else notice("Match found in older messages. Load more history to view it.");
  });
  $("addStoryButton").addEventListener("click",createStory);
  $("storyClose").addEventListener("click",closeStoryViewer);
  $("storyViewer").addEventListener("click",event=>{if(event.target.id==="storyViewer")closeStoryViewer();});
  $("mobileBackButton")?.addEventListener("click", () => $("appRoot").classList.remove("show-chat"));
  ["activeName","activeAvatar"].forEach(id=>$(id)?.addEventListener("click",event=>{const userId=event.currentTarget.dataset.profileUserId;if(userId){activePublicProfileId=userId;profileReturnSection="chats";switchSection("public-profile");}}));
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
  $("search").addEventListener("input", e => {
    const term = e.target.value.toLowerCase();
    document.querySelectorAll(".chatrow").forEach(row => row.style.display = row.dataset.name.includes(term) ? "flex" : "none");
  });

  $("photo").addEventListener("change", async e => {
    const file = e.target.files?.[0];
    if (file) {
      const kind = file.type.startsWith("video/") ? "video" : "image";
      try { await uploadMedia(file, kind); } catch (err) { notice(err.message || "Upload failed."); }
    }
    e.target.value = "";
  });
  // Ask for credentials only on the first-ever launch of this installation.
  // After that, restore the saved Supabase session on normal app launches.
  let hasLaunchedBefore = false;
  try {
    hasLaunchedBefore = localStorage.getItem("chitchat_has_launched") === "1";
    if (!hasLaunchedBefore) localStorage.setItem("chitchat_has_launched", "1");
  } catch (storageError) {
    console.warn("Could not read first-launch flag:", storageError);
  }

  currentUser = null;
  currentProfile = null;
  if (hasLaunchedBefore) {
    const {data:{session}, error} = await supabase.auth.getSession();
    if (error) {
      showAuth();
      setAuthMessage("Could not restore your session. Please sign in.", true);
    } else if (session) {
      await startApp();
    } else {
      showAuth();
    }
  } else {
    // Do not reuse a session on the first launch. Only clear this device's
    // local session, not other signed-in devices.
    await supabase.auth.signOut({scope:"local"}).catch(error => console.warn("Could not clear first-launch session:", error));
    showAuth();
  }

  supabase.auth.onAuthStateChange((event, session) => {
    if (event === "SIGNED_OUT") { currentUser = null; currentProfile = null; showAuth(); }
  });
}
async function startApp() {
  const loader = $("appLoading");
  if (loader) {
    loader.hidden = false;
    $("loadingTitle").textContent = "Getting things ready";
    $("loadingDetail").textContent = "Checking your account";
  }
  try {
    const {data:{user},error} = await supabase.auth.getUser();
    if (error || !user) { showAuth(); return; }
    currentUser = user;

    // Profile setup must not depend on native SQLite. Some Android devices can
    // take a while to initialise the local cache, but that should never block sign-in.
    $("loadingDetail").textContent = "Setting up your profile";
    let profileTimer;
    try {
      await Promise.race([
        ensureProfile(),
        new Promise((_, reject) => {
          profileTimer = setTimeout(() => reject(new Error("Profile setup timed out. Check your internet connection and try again.")), 15000);
        })
      ]);
    } finally {
      clearTimeout(profileTimer);
    }

    renderProfile();
    hideAuth();

    // Initialise private on-device storage in the background, after the account
    // is usable. A native plugin issue must not leave the app on its loading screen.
    initLocalStore().catch(storeError => console.warn("On-device message storage could not start:", storeError));

    if (loader) $("loadingDetail").textContent = "Syncing your chats and updates";
    await loadConversations();
    await loadStories();
    await loadFriendships();
    subscribeToFriendNotifications();
    applyAppearance();
    if (loader) loader.hidden = true;
  } catch (e) {
    if (loader) loader.hidden = true;
    showAuth();
    setAuthMessage("Account connected, but profile setup failed: " + (e.message || "unknown error"), true);
  }
}
boot().catch(e => setAuthMessage("Could not connect to Chit Chat: " + (e.message || "unknown error"), true));
