package com.davisbasement.workshop

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.provider.MediaStore
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    companion object {
        private const val LIVE_WEB_URL = "https://dsolovyo-debug.github.io/davis-basement-workshop/"
        private const val LATEST_RELEASE_API = "https://api.github.com/repos/dsolovyo-debug/davis-basement-workshop/releases/latest"
        private const val UPDATE_APK_NAME = "DavisBasement-update.apk"
    }

    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingCameraUri: Uri? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback
        filePathCallback = null
        if (callback == null) return@registerForActivityResult

        if (result.resultCode != Activity.RESULT_OK) {
            callback.onReceiveValue(null)
            return@registerForActivityResult
        }

        val dataUri = result.data?.data
        val chosen = when {
            dataUri != null -> arrayOf(dataUri)
            pendingCameraUri != null -> arrayOf(pendingCameraUri!!)
            else -> null
        }
        callback.onReceiveValue(chosen)
        pendingCameraUri = null
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        launchCameraOrGalleryChooser(includeCamera = granted)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        cleanupOldUpdateApk()

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.allowFileAccess = false // the app only loads the live https site
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mediaPlaybackRequiresUserGesture = false

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val url = request?.url?.toString() ?: return false
                    if (url.startsWith(LIVE_WEB_URL)) return false
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    view?.evaluateJavascript("window.DAVIS_NATIVE_APP = true;", null)
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    view: WebView?,
                    callback: ValueCallback<Array<Uri>>?,
                    params: FileChooserParams?
                ): Boolean {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = callback

                    val hasCamPerm = ContextCompat.checkSelfPermission(
                        this@MainActivity, Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED

                    if (hasCamPerm) {
                        launchCameraOrGalleryChooser(includeCamera = true)
                    } else {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                    return true
                }
            }
        }

        // Android 16 (API 36) always draws apps edge-to-edge, so pad the page clear of the
        // status bar, navigation bar, camera cutout and keyboard (same approach as OBD2 Pro Link).
        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF0A0F1D.toInt())
            addView(webView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        webView.loadUrl(LIVE_WEB_URL)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })

        // Play Store release builds update through Google Play; debug sideload builds use GitHub Releases.
        if (BuildConfig.DEBUG) checkForAppUpdate()
    }

    private fun launchCameraOrGalleryChooser(includeCamera: Boolean) {
        val galleryIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }

        val initialIntents = mutableListOf<Intent>()
        if (includeCamera) {
            try {
                val dir = File(cacheDir, "camera").apply { mkdirs() }
                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val photoFile = File(dir, "live_$ts.jpg")
                val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", photoFile)
                pendingCameraUri = uri
                val camIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                    putExtra(MediaStore.EXTRA_OUTPUT, uri)
                    addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                initialIntents.add(camIntent)
            } catch (_: Exception) {
                pendingCameraUri = null
            }
        }

        val chooser = Intent(Intent.ACTION_CHOOSER).apply {
            putExtra(Intent.EXTRA_INTENT, galleryIntent)
            putExtra(Intent.EXTRA_TITLE, "Take Live Workshop Photo or Choose Image")
            if (initialIntents.isNotEmpty()) {
                putExtra(Intent.EXTRA_INITIAL_INTENTS, initialIntents.toTypedArray())
            }
        }
        fileChooserLauncher.launch(chooser)
    }

    // OBD2-Style Built-In In-App Auto-Updater (MediaStore.Downloads + 1-Tap Package Installer + Next-Launch Cleanup)
    private fun checkForAppUpdate() {
        thread {
            try {
                val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/vnd.github+json")
                    connectTimeout = 6000
                    readTimeout = 6000
                }
                if (conn.responseCode != 200) return@thread
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                // The 'latest' tag never changes, so compare the CI build number in the release
                // name ("... (build N)") with this app's versionCode (Claude 2026-12-04).
                val releaseName = json.optString("name", "")
                val latestBuild = Regex("build (\\d+)").find(releaseName)?.groupValues?.get(1)?.toLongOrNull() ?: return@thread
                val assets = json.optJSONArray("assets") ?: return@thread
                var apkUrl: String? = null
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) {
                        apkUrl = a.optString("browser_download_url")
                        break
                    }
                }
                if (apkUrl != null && latestBuild > appVersionCode()) {
                    runOnUiThread {
                        AlertDialog.Builder(this)
                            .setTitle("Update available (build $latestBuild)")
                            .setMessage("A newer Davis Basement app build is ready. Download and install now?")
                            .setPositiveButton("Update") { _, _ -> downloadAndInstallApk(apkUrl) }
                            .setNegativeButton("Later", null)
                            .show()
                    }
                }
            } catch (_: Exception) {
                // Silent fail when offline or no release published yet
            }
        }
    }

    private fun appVersionCode(): Long = try {
        val info = packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
    } catch (_: Exception) { 0L }

    private fun downloadAndInstallApk(apkUrl: String) {
        if (!packageManager.canRequestPackageInstalls()) {
            // Android asks once per app: "Allow installs from this source". Send the user there, then they tap Update again.
            Toast.makeText(this, "Allow 'Install unknown apps' for Davis Basement, then tap Update again.", Toast.LENGTH_LONG).show()
            runCatching {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            }
            return
        }
        Toast.makeText(this, "Downloading update...", Toast.LENGTH_SHORT).show()
        thread {
            try {
                deleteOwnUpdateApks() // never leave "DavisBasement-update (1).apk" duplicates behind
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, UPDATE_APK_NAME)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val resolver = contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@thread
                URL(apkUrl).openStream().use { input ->
                    resolver.openOutputStream(uri)?.use { output -> input.copyTo(output) }
                }
                runOnUiThread {
                    val installIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    try {
                        startActivity(installIntent)
                    } catch (_: Exception) {
                        Toast.makeText(this, "Saved to Downloads ($UPDATE_APK_NAME). Tap to install.", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "Update failed: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun cleanupOldUpdateApk() {
        thread { deleteOwnUpdateApks() }
    }

    // Scoped storage only lets the app delete Downloads entries it created itself.
    private fun deleteOwnUpdateApks() {
        try {
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
            contentResolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI, selection, arrayOf("DavisBasement-update%.apk"))
        } catch (_: Exception) {}
    }
}
