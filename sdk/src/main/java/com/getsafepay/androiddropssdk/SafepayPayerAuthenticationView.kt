package com.getsafepay.androiddropssdk

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.net.URLEncoder

@SuppressLint("SetJavaScriptEnabled")
class SafepayPayerAuthenticationView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var listener: SafepayPayerAuthenticationListener? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingMessages = mutableListOf<PendingBridgeMessage>()
    private val inflightAcks = mutableMapOf<String, PendingBridgeMessage>()
    private val webView = WebView(context)
    private var configuration: SafepayPayerAuthenticationConfiguration? = null
    private var bridgeOrigin: String? = null
    private var pageLoaded = false

    init {
        addView(
            webView,
            LayoutParams(MATCH_PARENT, MATCH_PARENT),
        )
        setupWebView()
    }

    fun configure(configuration: SafepayPayerAuthenticationConfiguration) {
        this.configuration = configuration
        bridgeOrigin = extractOrigin(configuration.environment.baseUrl)
        val targetUrl = "${configuration.environment.baseUrl}/authlink?parentOrigin=${
            URLEncoder.encode(bridgeOrigin, Charsets.UTF_8.name())
        }"
        pageLoaded = false
        pendingMessages.clear()
        clearInflightAcks()
        webView.loadUrl(targetUrl)
        enqueueMessage(
            payload = buildPropertyUpdatePayload(configuration),
            expectAck = true,
        )
    }

    fun dispose() {
        clearInflightAcks()
        pendingMessages.clear()
        removeView(webView)
        webView.removeJavascriptInterface(JS_BRIDGE_NAME)
        webView.destroy()
    }

    private fun setupWebView() {
        webView.setBackgroundColor(Color.TRANSPARENT)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.databaseEnabled = true
        webView.addJavascriptInterface(BridgeInterface(), JS_BRIDGE_NAME)
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                installBridgeShim()
                pageLoaded = true
                flushPendingMessages()
            }
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(
                webView,
                buildBridgeShimScript(),
                setOf("*"),
            )
        }
    }

    private fun installBridgeShim() {
        webView.evaluateJavascript(buildBridgeShimScript(), null)
    }

    private fun buildBridgeShimScript(): String {
        val bridgeName = JSONObject.quote(JS_BRIDGE_NAME)
        return """
            (function() {
              if (window.__safepayAndroidDropsBridgeInstalled) {
                return;
              }
              window.__safepayAndroidDropsBridgeInstalled = true;
              var nativeBridge = window[$bridgeName];
              window.ReactNativeWebView = {
                postMessage: function(payload) {
                  if (nativeBridge && nativeBridge.postMessage) {
                    nativeBridge.postMessage(String(payload));
                  }
                }
              };
            })();
            true;
        """.trimIndent()
    }

    private fun enqueueMessage(
        payload: JSONObject,
        expectAck: Boolean,
    ) {
        val enrichedPayload = JSONObject(payload.toString())
        if (expectAck) {
            enrichedPayload.put("messageId", java.util.UUID.randomUUID().toString())
        }
        pendingMessages += PendingBridgeMessage(
            payload = enrichedPayload,
            expectAck = expectAck,
            retriesLeft = MAX_RETRIES,
        )
        flushPendingMessages()
    }

    private fun flushPendingMessages() {
        if (!pageLoaded || bridgeOrigin == null) {
            return
        }

        val queue = pendingMessages.toList()
        pendingMessages.clear()
        queue.forEach(::dispatchMessage)
    }

    private fun dispatchMessage(message: PendingBridgeMessage) {
        val payloadString = JSONObject.quote(message.payload.toString())
        val targetOrigin = JSONObject.quote(bridgeOrigin)
        val script = """
            (function() {
              if (window.postMessage) {
                window.postMessage(JSON.parse($payloadString), $targetOrigin);
              }
            })();
            true;
        """.trimIndent()
        webView.evaluateJavascript(script, null)

        if (!message.expectAck) {
            return
        }

        val messageId = message.payload.optString("messageId")
        if (messageId.isEmpty()) {
            return
        }

        val retry = message.copy()
        retry.timeoutRunnable = Runnable {
            inflightAcks.remove(messageId)
            if (retry.retriesLeft > 0) {
                pendingMessages += retry.copy(
                    retriesLeft = retry.retriesLeft - 1,
                    timeoutRunnable = null,
                )
                flushPendingMessages()
            }
        }
        inflightAcks[messageId] = retry
        mainHandler.postDelayed(retry.timeoutRunnable!!, ACK_TIMEOUT_MS)
    }

    private fun clearInflightAcks() {
        inflightAcks.values.forEach { entry ->
            entry.timeoutRunnable?.let(mainHandler::removeCallbacks)
        }
        inflightAcks.clear()
    }

    private fun handleBridgeMessage(rawPayload: String) {
        val payload = try {
            JSONObject(rawPayload)
        } catch (_: Exception) {
            return
        }

        when (payload.optString("name")) {
            "safepay-inframe__ack" -> handleAck(payload.optJSONObject("detail"))
            "safepay-inframe__ready" -> flushPendingMessages()
            "safepay-inframe__cardinal-3ds__success" -> {
                listener?.onPayerAuthenticationSuccess(
                    PayerAuthenticationSuccessData(
                        tracker = payload.optJSONObject("detail")?.optString("tracker").orEmpty(),
                        requestId = payload.optJSONObject("detail")?.optString("request_id"),
                        paymentMethod = payload.optJSONObject("detail")?.optString("payment_method"),
                        authorization = payload.optJSONObject("detail")?.optString("authorization"),
                    ),
                )
            }

            "safepay-inframe__cardinal-3ds__failure" -> {
                listener?.onPayerAuthenticationFailure(
                    PayerAuthenticationErrorData(
                        tracker = payload.optJSONObject("detail")?.optString("tracker").orEmpty(),
                        requestId = payload.optJSONObject("detail")?.optString("request_id"),
                        error = payload.optJSONObject("detail")?.optString("error").orEmpty(),
                    ),
                )
            }

            "safepay-inframe__enrollment__required" -> {
                listener?.onPayerAuthenticationRequired(
                    buildPayerAuthenticationData(payload.optJSONObject("detail")),
                )
            }

            "safepay-inframe__enrollment__frictionless" -> {
                listener?.onPayerAuthenticationFrictionless(
                    buildPayerAuthenticationData(payload.optJSONObject("detail")),
                )
            }

            "safepay-inframe__enrollment__failed" -> {
                listener?.onPayerAuthenticationUnavailable(
                    buildPayerAuthenticationData(payload.optJSONObject("detail")),
                )
            }

            "safepay-error" -> {
                val errorObject = payload.optJSONObject("detail")?.optJSONObject("error")
                listener?.onSafepayError(
                    SafepayErrorData(
                        message = errorObject?.optString("message"),
                        status = errorObject?.optInt("status"),
                        raw = rawPayload,
                    ),
                )
            }
        }
    }

    private fun buildPayerAuthenticationData(detail: JSONObject?): PayerAuthenticationData {
        return PayerAuthenticationData(
            tracker = detail?.optString("tracker").takeUnless { it.isNullOrBlank() }
                ?: configuration?.tracker.orEmpty(),
            requestId = detail?.optString("request_id").takeUnless { it.isNullOrBlank() },
            errorMessage = detail?.optString("errorMessage").takeUnless { it.isNullOrBlank() },
        )
    }

    private fun extractOrigin(url: String): String {
        val uri = Uri.parse(url)
        return buildString {
            append(uri.scheme)
            append("://")
            append(uri.host)
            if (uri.port != -1) {
                append(":")
                append(uri.port)
            }
        }
    }

    private fun handleAck(detail: JSONObject?) {
        val messageId = detail?.optString("messageId").orEmpty()
        if (messageId.isEmpty()) {
            return
        }

        val inflight = inflightAcks.remove(messageId) ?: return
        inflight.timeoutRunnable?.let(mainHandler::removeCallbacks)
    }

    private fun buildPropertyUpdatePayload(
        configuration: SafepayPayerAuthenticationConfiguration,
    ): JSONObject {
        val properties = JSONObject().apply {
            put("environment", configuration.environment.name.lowercase())
            put("authToken", configuration.authToken)
            put("tracker", configuration.tracker)
            put("deviceDataCollectionJWT", configuration.deviceDataCollectionJWT)
            put("deviceDataCollectionURL", configuration.deviceDataCollectionURL)
            put("authorizationOptions", JSONObject().apply {
                put("do_capture", configuration.authorizationOptions.doCapture)
                put("do_card_on_file", configuration.authorizationOptions.doCardOnFile)
            })
            configuration.user?.let { put("user", it) }
            configuration.billing?.let { billing ->
                put("billing", JSONObject().apply {
                    put("street_1", billing.street1)
                    billing.street2?.let { put("street_2", it) }
                    put("city", billing.city)
                    billing.state?.let { put("state", it) }
                    billing.postalCode?.let { put("postal_code", it) }
                    put("country", billing.country)
                })
            }
        }

        return JSONObject().apply {
            put("type", "safepay-property-update")
            put("properties", properties)
        }
    }

    private inner class BridgeInterface {
        @JavascriptInterface
        fun postMessage(payload: String) {
            mainHandler.post {
                handleBridgeMessage(payload)
            }
        }
    }

    private data class PendingBridgeMessage(
        val payload: JSONObject,
        val expectAck: Boolean,
        val retriesLeft: Int,
        var timeoutRunnable: Runnable? = null,
    )

    companion object {
        private const val JS_BRIDGE_NAME = "AndroidDropsBridge"
        private const val ACK_TIMEOUT_MS = 1_500L
        private const val MAX_RETRIES = 3
    }
}
