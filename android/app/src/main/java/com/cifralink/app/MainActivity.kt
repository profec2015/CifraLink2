package com.cifralink.app

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var offlineContainer: LinearLayout
    private lateinit var baseUrl: String
    private lateinit var allowedHost: String

    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var pendingSharedUris: Array<Uri> = emptyArray()

    private val filePickerLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = fileUploadCallback ?: return@registerForActivityResult
            fileUploadCallback = null

            if (result.resultCode != RESULT_OK || result.data == null) {
                callback.onReceiveValue(null)
                return@registerForActivityResult
            }

            val uris = extractUrisFromIntent(result.data!!)
            callback.onReceiveValue(if (uris.isNotEmpty()) uris else null)
        }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        setContentView(R.layout.activity_main)

        baseUrl = getString(R.string.app_base_url)
        allowedHost = Uri.parse(baseUrl).host.orEmpty()

        webView = findViewById(R.id.webview)
        progressBar = findViewById(R.id.progressBar)
        offlineContainer = findViewById(R.id.offlineContainer)
        val retryButton: Button = findViewById(R.id.retryButton)

        retryButton.setOnClickListener {
            offlineContainer.visibility = View.GONE
            webView.visibility = View.VISIBLE
            webView.reload()
        }

        configureWebView()
        registerBackNavigation()

        val initialTarget = handleIncomingIntent(intent)
        webView.loadUrl(initialTarget)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val target = handleIncomingIntent(intent)
        if (target != baseUrl) {
            webView.loadUrl(target)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.mediaPlaybackRequiresUserGesture = false
        settings.setSupportMultipleWindows(false)
        settings.userAgentString = "${settings.userAgentString} CifraLinkAndroid/1.0"

        webView.addJavascriptInterface(CifraLinkBridge(), "CifraLinkNative")

        // Intercept blob: downloads triggered inside the WebView and save them to Descargas/CifraLink
        webView.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            if (url.startsWith("blob:")) {
                val safeMime = mimeType?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
                val suggestedName = guessFileNameFromDisposition(contentDisposition)
                injectBlobDownloader(url, suggestedName, safeMime)
            } else if (url.startsWith("https://")) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return true
                val scheme = uri.scheme?.lowercase().orEmpty()
                val host = uri.host?.lowercase().orEmpty()

                if (scheme == "https" && host == allowedHost.lowercase()) {
                    return false
                }
                if (scheme == "https" || scheme == "http" || scheme == "mailto") {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                    } catch (_: Exception) {
                        Toast.makeText(
                            this@MainActivity,
                            "No hay aplicación disponible para abrir este enlace.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                progressBar.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progressBar.visibility = View.GONE
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    progressBar.visibility = View.GONE
                    webView.visibility = View.GONE
                    offlineContainer.visibility = View.VISIBLE
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                // CifraLink file transfers do not need camera or microphone capture
                request?.deny()
            }

            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback

                // Deliver files previously shared via Android ACTION_SEND / ACTION_SEND_MULTIPLE
                if (pendingSharedUris.isNotEmpty()) {
                    val toDeliver = pendingSharedUris
                    pendingSharedUris = emptyArray()
                    fileUploadCallback = null
                    filePathCallback?.onReceiveValue(toDeliver)
                    return true
                }

                val chooserIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }

                return try {
                    filePickerLauncher.launch(
                        Intent.createChooser(chooserIntent, "Seleccionar archivos para cifrar")
                    )
                    true
                } catch (_: Exception) {
                    fileUploadCallback?.onReceiveValue(null)
                    fileUploadCallback = null
                    false
                }
            }
        }
    }

    private fun registerBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun handleIncomingIntent(intent: Intent?): String {
        if (intent == null) return baseUrl

        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val data = intent.data
                if (data != null &&
                    data.scheme?.equals("https", ignoreCase = true) == true &&
                    data.host?.equals(allowedHost, ignoreCase = true) == true
                ) {
                    return data.toString()
                }
            }

            Intent.ACTION_SEND -> {
                val uri = getParcelableUri(intent)
                if (uri != null) {
                    pendingSharedUris = arrayOf(uri)
                    Toast.makeText(
                        this,
                        "Archivo listo. Pulsa «Elegir archivos del móvil» para añadirlo.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = getParcelableUriList(intent)
                if (uris.isNotEmpty()) {
                    pendingSharedUris = uris.toTypedArray()
                    Toast.makeText(
                        this,
                        "${uris.size} archivos listos. Pulsa «Elegir archivos del móvil» para añadirlos.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        return baseUrl
    }

    private fun getParcelableUri(intent: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }

    private fun getParcelableUriList(intent: Intent): List<Uri> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }
    }

    private fun extractUrisFromIntent(data: Intent): Array<Uri> {
        val result = mutableListOf<Uri>()
        val clip: ClipData? = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { result.add(it) }
            }
        } else {
            data.data?.let { result.add(it) }
        }
        return result.toTypedArray()
    }

    private fun guessFileNameFromDisposition(disposition: String?): String {
        if (disposition.isNullOrBlank()) return "archivo-cifralink"
        val regex = Regex("""filename\*?=(?:UTF-8'')?["']?([^"';]+)""")
        val raw = regex.find(disposition)?.groupValues?.getOrNull(1) ?: "archivo-cifralink"
        return sanitizeFileName(Uri.decode(raw))
    }

    private fun sanitizeFileName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val clean = base.replace(Regex("""[^A-Za-z0-9._ -]"""), "_").trim().trimStart('.')
        return clean.take(120).ifBlank { "archivo-cifralink" }
    }

    private fun injectBlobDownloader(blobUrl: String, fileName: String, mimeType: String) {
        val js = """
            (async () => {
              try {
                const res = await fetch(${org.json.JSONObject.quote(blobUrl)});
                const blob = await res.blob();
                if (blob.size > 100 * 1024 * 1024) {
                  CifraLinkNative.notify("El archivo supera el límite de descarga directa (100 MB).");
                  return;
                }
                const reader = new FileReader();
                reader.onloadend = () => {
                  const dataUrl = String(reader.result || '');
                  const idx = dataUrl.indexOf(',');
                  if (idx !== -1) {
                    CifraLinkNative.saveBase64File(
                      ${org.json.JSONObject.quote(fileName)},
                      ${org.json.JSONObject.quote(mimeType)},
                      dataUrl.slice(idx + 1)
                    );
                  }
                };
                reader.readAsDataURL(blob);
              } catch (e) {
                CifraLinkNative.notify("No se pudo guardar el archivo descifrado.");
              }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun isTrustedOriginActive(): Boolean {
        val currentHost = Uri.parse(webView.url.orEmpty()).host?.lowercase().orEmpty()
        return currentHost == allowedHost.lowercase()
    }

    inner class CifraLinkBridge {

        @JavascriptInterface
        fun saveBase64File(rawFileName: String, rawMimeType: String, base64Data: String) {
            runOnUiThread {
                if (!isTrustedOriginActive()) return@runOnUiThread
                if (base64Data.length > 140_000_000) {
                    Toast.makeText(
                        this@MainActivity,
                        "Archivo demasiado grande para el puente directo.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }

                try {
                    val fileName = sanitizeFileName(rawFileName)
                    val mimeType = rawMimeType.takeIf { it.isNotBlank() } ?: "application/octet-stream"
                    val bytes = Base64.decode(base64Data, Base64.DEFAULT)

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                            put(MediaStore.Downloads.MIME_TYPE, mimeType)
                            put(
                                MediaStore.Downloads.RELATIVE_PATH,
                                "${Environment.DIRECTORY_DOWNLOADS}/CifraLink"
                            )
                            put(MediaStore.Downloads.IS_PENDING, 1)
                        }
                        val uri = contentResolver.insert(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            values
                        ) ?: throw IllegalStateException("No se pudo crear el archivo")

                        contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(bytes)
                        }
                        values.clear()
                        values.put(MediaStore.Downloads.IS_PENDING, 0)
                        contentResolver.update(uri, values, null, null)
                    } else {
                        val dir = File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            "CifraLink"
                        )
                        if (!dir.exists()) dir.mkdirs()
                        val target = File(dir, fileName)
                        if (!target.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
                            throw SecurityException("Ruta no válida")
                        }
                        FileOutputStream(target).use { out ->
                            out.write(bytes)
                        }
                    }

                    Toast.makeText(
                        this@MainActivity,
                        "Guardado en Descargas/CifraLink/$fileName",
                        Toast.LENGTH_LONG
                    ).show()
                } catch (_: Exception) {
                    Toast.makeText(
                        this@MainActivity,
                        "No se pudo guardar el archivo en Descargas.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        @JavascriptInterface
        fun shareText(title: String, text: String) {
            runOnUiThread {
                if (!isTrustedOriginActive()) return@runOnUiThread
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, title.take(120))
                    putExtra(Intent.EXTRA_TEXT, text.take(2000))
                }
                startActivity(Intent.createChooser(sendIntent, "Compartir enlace seguro"))
            }
        }

        @JavascriptInterface
        fun notify(message: String) {
            runOnUiThread {
                if (!isTrustedOriginActive()) return@runOnUiThread
                Toast.makeText(this@MainActivity, message.take(160), Toast.LENGTH_SHORT).show()
            }
        }
    }
}
