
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
    private val networkExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = WebChromeClient()

        webView.addJavascriptInterface(AndroidBridge(), "Android")

        setContentView(webView)
        webView.loadUrl("file:///android_asset/index.html")
    }

    private inner class AndroidBridge {

        @JavascriptInterface
        fun getTicker(symbol: String, callbackName: String) {

            if (!symbol.matches(Regex("^[A-Z0-9]{5,20}$")) ||
                callbackName != "onTickerResult"
            ) {
                sendResult(
                    "onTickerResult",
                    JSONObject()
                        .put("error", "نماد معاملاتی نامعتبر است.")
                        .toString()
                )
                return
            }

            networkExecutor.execute {

                val result = try {

                    val encodedSymbol =
                        URLEncoder.encode(symbol, "UTF-8")

                    val url = URL(
                        "https://api.toobit.com/quote/v1/ticker/price?symbol=$encodedSymbol"
                    )

                    val connection =
                        (url.openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 12000
                            readTimeout = 12000
                            setRequestProperty("Accept", "application/json")
                        }

                    try {

                        val code = connection.responseCode

                        val stream =
                            if (code in 200..299) {
                                connection.inputStream
                            } else {
                                connection.errorStream
                            }

                        val body = BufferedReader(
                            InputStreamReader(stream, Charsets.UTF_8)
                        ).use {
                            it.readText()
                        }

                        if (code !in 200..299) {
                            throw Exception(
                                "خطای سرور Toobit (کد $code)"
                            )
                        }

                        val rows = JSONArray(body)

                        if (rows.length() == 0) {
                            throw Exception(
                                "برای این نماد قیمتی پیدا نشد."
                            )
                        }

                        val row = rows.getJSONObject(0)

                        val returnedSymbol =
                            row.optString("s", symbol)

                        val price =
                            row.optString("p", "")

                        if (price.isBlank() ||
                            price.toDoubleOrNull() == null
                        ) {
                            throw Exception(
                                "پاسخ قیمت معتبر نیست."
                            )
                        }

                        JSONObject()
                            .put("symbol", returnedSymbol)
                            .put("price", price)
                            .put(
                                "updatedAt",
                                System.currentTimeMillis()
                            )
                            .toString()

                    } finally {
                        connection.disconnect()
                    }

                } catch (e: Exception) {

                    JSONObject()
                        .put(
                            "error",
                            e.message
                                ?: "دریافت قیمت ناموفق بود. اتصال اینترنت را بررسی کنید."
                        )
                        .toString()
                }

                sendResult("onTickerResult", result)
            }
        }
    }

    private fun sendResult(
        callbackName: String,
        jsonText: String
    ) {

        if (!::webView.isInitialized) return

        val safeJsonString = JSONObject.quote(jsonText)

        webView.post {
            webView.evaluateJavascript(
                "window.$callbackName($safeJsonString);",
                null
            )
        }
    }

    override fun onDestroy() {

        if (::webView.isInitialized) {
            webView.removeJavascriptInterface("Android")
            webView.destroy()
        }

        networkExecutor.shutdownNow()

        super.onDestroy()
    }
}
