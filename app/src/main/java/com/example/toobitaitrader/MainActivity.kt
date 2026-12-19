package com.example.toobitaitrader

import android.app.Activity
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(Bridge(), "Android")
        setContentView(webView)
        webView.loadUrl("file:///android_asset/index.html")
    }

    private inner class Bridge {
        @JavascriptInterface
        fun getTicker(symbol: String, callback: String) {
            if (!validSymbol(symbol) || !callback.matches(Regex("^(onTickerResult|ticker_[A-Z0-9]{5,20})$"))) {
                deliver("onTickerResult", error("درخواست قیمت نامعتبر است."))
                return
            }
            worker.execute {
                val result = try {
                    val s = URLEncoder.encode(symbol, "UTF-8")
                    val arr = JSONArray(httpGet("https://api.toobit.com/quote/v1/ticker/price?symbol=$s"))
                    if (arr.length() == 0) throw Exception("قیمتی برای این نماد پیدا نشد.")
                    val item = arr.getJSONObject(0)
                    val price = item.optString("p")
                    if (price.toDoubleOrNull() == null) throw Exception("قیمت دریافتی معتبر نیست.")
                    JSONObject().put("symbol", item.optString("s", symbol))
                        .put("price", price).put("updatedAt", System.currentTimeMillis()).toString()
                } catch (e: Exception) { error(e.message ?: "دریافت قیمت ناموفق بود.") }
                deliver(callback, result)
            }
        }

        @JavascriptInterface
        fun getKlines(symbol: String, interval: String, limit: Int, callback: String) {
            if (!validSymbol(symbol) || interval != "15m" || limit !in 30..200 ||
                !callback.matches(Regex("^klines_[A-Z0-9]{5,20}$"))) {
                deliver("onTickerResult", error("درخواست کندل نامعتبر است."))
                return
            }
            worker.execute {
                val result = try {
                    val end = System.currentTimeMillis()
                    val start = end - limit.toLong() * 15L * 60L * 1000L
                    val s = URLEncoder.encode(symbol, "UTF-8")
                    val url = "https://api.toobit.com/quote/v1/klines?symbol=$s&interval=$interval&startTime=$start&endTime=$end&limit=$limit"
                    val rows = JSONArray(httpGet(url))
                    val closes = JSONArray()
                    val times = JSONArray()
                    // To avoid using a still-forming 15-minute candle, deliberately
                    // ignore the final row returned by the exchange.
                    val completedRows = (rows.length() - 1).coerceAtLeast(0)
                    for (i in 0 until completedRows) {
                        val candle = rows.optJSONArray(i) ?: continue
                        if (candle.length() > 4) {
                            val close = candle.optString(4).toDoubleOrNull()
                            val openTime = candle.optString(0).toLongOrNull()
                            if (close != null && openTime != null) {
                                closes.put(close)
                                times.put(openTime)
                            }
                        }
                    }
                    if (closes.length() < 30) throw Exception("کندل بسته‌شده کافی دریافت نشد.")
                    JSONObject().put("candles", closes).put("times", times).toString()
                } catch (e: Exception) { error(e.message ?: "دریافت کندل ناموفق بود.") }
                deliver(callback, result)
            }
        }
    }

    private fun validSymbol(s: String) =
        s.matches(Regex("^(BTC|ETH|BNB|SOL|XRP|DOGE|PAXG|XAUT)USDT$"))

    private fun httpGet(address: String): String {
        val c = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            if (code !in 200..299) throw Exception("خطای Toobit: HTTP $code")
            return body
        } finally { c.disconnect() }
    }

    private fun error(message: String) = JSONObject().put("error", message).toString()

    private fun deliver(callback: String, json: String) {
        if (!::webView.isInitialized) return
        val safe = JSONObject.quote(json)
        webView.post { webView.evaluateJavascript("window.$callback($safe);", null) }
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.removeJavascriptInterface("Android")
            webView.destroy()
        }
        worker.shutdownNow()
        super.onDestroy()
    }
}
