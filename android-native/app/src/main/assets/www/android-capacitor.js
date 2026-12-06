function nativeBridge() {
  const bridge = window.ChitChatNative;
  if (!bridge) throw new Error("Android gallery access is unavailable.");
  return bridge;
}

async function saveToGallery(path, fileName, mimeType) {
  const bridge = nativeBridge();
  let result;
  if (/^(blob:|data:)/i.test(path)) {
    const blob = await (await fetch(path)).blob();
    const dataUrl = await new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onerror = () => reject(reader.error || new Error("Could not read media."));
      reader.onload = () => resolve(String(reader.result));
      reader.readAsDataURL(blob);
    });
    result = bridge.saveMediaBase64(dataUrl.slice(dataUrl.indexOf(",") + 1), fileName, blob.type || mimeType);
  } else {
    result = bridge.saveMediaUrl(path, fileName, mimeType);
  }
  if (!result || String(result).startsWith("ERROR:")) {
    throw new Error(String(result || "Could not save media.").replace(/^ERROR:/, ""));
  }
  return { saved: true };
}

export const Capacitor = {
  isNativePlatform: () => !!window.ChitChatNative,
  getPlatform: () => "android"
};

export const Media = {
  getAlbums: async () => ({ albums: [{ identifier: "chitchat-gallery", name: "ChitChat" }] }),
  createAlbum: async () => ({ success: true }),
  savePhoto: async options => saveToGallery(options.path, options.fileName || ("ChitChat-" + Date.now() + ".jpg"), "image/jpeg"),
  saveVideo: async options => saveToGallery(options.path, options.fileName || ("ChitChat-" + Date.now() + ".mp4"), "video/mp4")
};
