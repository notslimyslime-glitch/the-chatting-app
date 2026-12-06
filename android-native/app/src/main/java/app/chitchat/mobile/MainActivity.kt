package app.chitchat.mobile

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.OnBackPressedCallback
import androidx.activity.ComponentActivity
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import android.util.Base64

class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private lateinit var assetLoader: WebViewAssetLoader
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private val fileChooserRequest = 4102

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(9, 9, 10)
        window.navigationBarColor = android.graphics.Color.rgb(9, 9, 10)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }

        assetLoader = WebViewAssetLoader.Builder()
            .setDomain("appassets.androidplatform.net")
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView = WebView(this).apply {
            setBackgroundColor(android.graphics.Color.rgb(9, 9, 10))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.safeBrowsingEnabled = true
            addJavascriptInterface(AndroidGalleryBridge(), "ChitChatNative")
            webViewClient = object : WebViewClientCompat() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                    assetLoader.shouldInterceptRequest(request.url)
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    view: WebView,
                    callback: ValueCallback<Array<Uri>>,
                    params: FileChooserParams
                ): Boolean {
                    fileChooserCallback?.onReceiveValue(null)
                    fileChooserCallback = callback
                    val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
                    }
                    return try {
                        startActivityForResult(intent, fileChooserRequest)
                        true
                    } catch (_: Exception) {
                        fileChooserCallback = null
                        false
                    }
                }
            }
        }

        setContentView(webView)
        webView.loadUrl("https://appassets.androidplatform.net/assets/www/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript(
                    "(()=>{const viewer=document.querySelector('.media-viewer-close');if(viewer){viewer.click();return 'handled';}const back=document.getElementById('mobileBackButton');if(back&&document.getElementById('appRoot')?.classList.contains('show-chat')){back.click();return 'handled';}return 'exit';})()"
                ) { result ->
                    if (result != "\"handled\"") {
                        if (webView.canGoBack()) webView.goBack() else finish()
                    }
                }
            }
        })
    }

    @Deprecated("Deprecated in Android, retained for WebView file chooser compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == fileChooserRequest) {
            val result = if (resultCode == RESULT_OK) {
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            } else null
            fileChooserCallback?.onReceiveValue(result)
            fileChooserCallback = null
        }
    }

    override fun onDestroy() {
        fileChooserCallback?.onReceiveValue(null)
        webView.removeJavascriptInterface("ChitChatNative")
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }

    private inner class AndroidGalleryBridge {
        @JavascriptInterface
        fun saveMediaUrl(url: String, fileName: String, mimeType: String): String = try {
            val parsed = URL(url)
            require(parsed.protocol == "https") { "Only secure media URLs can be saved." }
            val connection = (parsed.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 90000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ChitChat-Android")
            }
            connection.inputStream.use { input -> writeToGallery(input, fileName, mimeType) }
            connection.disconnect()
            "OK"
        } catch (error: Exception) {
            "ERROR:" + (error.message ?: "Could not save media.")
        }

        @JavascriptInterface
        fun saveMediaBase64(data: String, fileName: String, mimeType: String): String = try {
            val bytes = Base64.decode(data, Base64.DEFAULT)
            bytes.inputStream().use { input -> writeToGallery(input, fileName, mimeType) }
            "OK"
        } catch (error: Exception) {
            "ERROR:" + (error.message ?: "Could not save media.")
        }
    }

    private fun writeToGallery(input: InputStream, requestedName: String, mimeType: String) {
        val isVideo = mimeType.startsWith("video/")
        val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val extension = when (mimeType.lowercase()) {
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "image/gif" -> ".gif"
            "video/mp4" -> ".mp4"
            "video/webm" -> ".webm"
            else -> if (isVideo) ".mp4" else ".jpg"
        }
        val cleanBase = requestedName.substringBeforeLast('.', requestedName)
            .replace(Regex("[^A-Za-z0-9_-]"), "_").take(70).ifBlank { "ChitChat" }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, cleanBase + extension)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, if (isVideo) "Movies/Chit Chat" else "Pictures/Chit Chat")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(collection, values)
            ?: throw IllegalStateException("Android couldn't create the gallery item.")
        try {
            contentResolver.openOutputStream(uri, "w")?.use { output -> input.copyTo(output) }
                ?: throw IllegalStateException("Android couldn't write the gallery item.")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null)
            }
        } catch (error: Exception) {
            contentResolver.delete(uri, null, null)
            throw error
        }
    }
}
