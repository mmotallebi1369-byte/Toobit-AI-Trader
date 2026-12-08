package com.example.toobitaitrader

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private val executor = Executors.newSingleThreadExecutor()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        setContentView(webView)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(ToobitBridge(), "Android")
        webView.loadUrl("file:///android_asset/index.html")
    }

    inner class ToobitBridge {
        @JavascriptInterface
        fun getTicker(rawSymbol: String, callbackName: String) {
            // Restrict both values to prevent URL or JavaScript injection.
            if (!rawSymbol.matches(Regex("^[A-Z0-9]{5,20}$")) ||
                !callbackName.matches(Regex("^[A-Za-z_$][A-Za-z0-9_$]*$"))) {
                deliver(callbackNameSafe(callbackName), JSONObject().put("error", "نماد یا درخواست نامعتبر است"))
                return
            }
            executor.execute {
                val result = try {
                    val url = URL("https://api.toobit.com/quote/v1/ticker/price?symbol=$rawSymbol")
                    val connection = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 10000
                        readTimeout = 10000
                        setRequestProperty("Accept", "application/json")
                    }
                    try {
                        val code = connection.responseCode
                        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                        val body = stream.bufferedReader().use { it.readText() }
                        if (code !in 200..299) JSONObject().put("error", "خطای سرور Toobit: $code")
                        else {
                            val arr = org.json.JSONArray(body)
                            if (arr.length() == 0) JSONObject().put("error", "برای این نماد قیمتی پیدا نشد")
                            else {
                                val item = arr.getJSONObject(0)
                                JSONObject()
                                    .put("symbol", item.optString("s", rawSymbol))
                                    .put("price", item.optString("p", ""))
                                    .put("updatedAt", System.currentTimeMillis())
                            }
                        }
                    } finally {
                        connection.disconnect()
                    }
                } catch (e: Exception) {
                    JSONObject().put("error", "اتصال ناموفق: ${e.message ?: "خطای ناشناخته"}")
                }
                deliver(callbackName, result)
            }
        }

        private fun callbackNameSafe(name: String): String =
            if (name.matches(Regex("^[A-Za-z_$][A-Za-z0-9_$]*$"))) name else "onTickerResult"

        private fun deliver(callback: String, data: JSONObject) {
            runOnUiThread {
                webView.evaluateJavascript("$callback(${JSONObject.quote(data.toString())})", null)
            }
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        webView.removeJavascriptInterface("Android")
        webView.destroy()
        super.onDestroy()
    }
}
