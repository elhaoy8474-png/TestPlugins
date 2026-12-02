package com.faselhd

import android.app.Activity
import android.app.Dialog
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONTokener
import kotlin.coroutines.suspendCoroutine
import kotlin.coroutines.resume

/**
 * Shows a compact, user-controlled verification window.
 * The user completes any site check manually; no challenge automation is used.
 */
internal object FaselHDWebViewVerification {
    @Volatile
    var verifiedUserAgent: String? = null
        private set

    suspend fun open(url: String): String? = suspendCoroutine { continuation ->
        val activity = currentActivity()
        if (activity == null || activity.isFinishing) {
            continuation.resume(null)
            return@suspendCoroutine
        }

        activity.runOnUiThread {
            val density = activity.resources.displayMetrics.density
            fun dp(value: Int): Int = (value * density).toInt()

            val dialog = Dialog(activity)
            val title = TextView(activity).apply {
                text = "التحقق من FaselHD"
                textSize = 18f
                setPadding(dp(16), dp(12), dp(16), dp(4))
            }
            val status = TextView(activity).apply {
                text = "أكمل التحقق داخل النافذة، ثم اضغط متابعة."
                textSize = 13f
                setPadding(dp(16), dp(2), dp(16), dp(8))
            }
            val continueButton = Button(activity).apply {
                text = "متابعة"
                isEnabled = false
            }
            val cancelButton = Button(activity).apply {
                text = "إلغاء"
                isEnabled = true
            }
            val webView = WebView(activity)
            var completed = false
            var complete: ((String?) -> Unit)? = null
            val handler = Handler(Looper.getMainLooper())
            val timeout = Runnable {
                if (!completed) {
                    status.text = "انتهت مهلة الانتظار. يمكنك إعادة المحاولة أو إلغاء التحقق."
                    continueButton.isEnabled = true
                }
            }

            complete = { html ->
                if (!completed) {
                    completed = true
                    handler.removeCallbacks(timeout)
                    runCatching { CookieManager.getInstance().flush() }
                    runCatching {
                        webView.stopLoading()
                        (webView.parent as? ViewGroup)?.removeView(webView)
                        webView.destroy()
                    }
                    if (dialog.isShowing) dialog.dismiss()
                    continuation.resume(html)
                }
            }

            val actions = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(8), dp(2), dp(8), dp(8))
                addView(cancelButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                })
                addView(continueButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                })
            }

            val content = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(title, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ))
                addView(status, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ))
                addView(webView, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                ))
                addView(actions, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ))
            }

            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(webView, true)

            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                loadsImagesAutomatically = true
                userAgentString = WebSettings.getDefaultUserAgent(activity)
            }
            webView.webChromeClient = WebChromeClient()
            webView.webViewClient = object : WebViewClient() {
                override fun onPageStarted(
                    view: WebView?, pageUrl: String?, favicon: android.graphics.Bitmap?
                ) {
                    status.text = "جارٍ تحميل صفحة التحقق..."
                    continueButton.isEnabled = false
                }

                override fun onPageFinished(view: WebView?, pageUrl: String?) {
                    status.text = "أكمل التحقق إن ظهر، ثم اضغط متابعة. يمكنك الإلغاء في أي وقت."
                    continueButton.isEnabled = true
                }
            }

            continueButton.setOnClickListener {
                continueButton.isEnabled = false
                status.text = "جارٍ فحص نتيجة التحقق..."
                webView.evaluateJavascript("document.documentElement.outerHTML") { encoded ->
                    val html = runCatching {
                        JSONTokener(encoded ?: "null").nextValue() as? String
                    }.getOrNull()

                    when {
                        html.isNullOrBlank() -> {
                            status.text = "تعذر قراءة الصفحة. انتظر تحميلها أو أعد المحاولة."
                            continueButton.isEnabled = true
                        }
                        FaselHDParser.isChallengePage(html) -> {
                            status.text = "التحقق لم يكتمل بعد. أكمله داخل الصفحة ثم اضغط متابعة مجددًا."
                            continueButton.isEnabled = true
                        }
                        else -> {
                            verifiedUserAgent = webView.settings.userAgentString
                            complete?.invoke(html)
                        }
                    }
                }
            }
            cancelButton.setOnClickListener { complete?.invoke(null) }

            dialog.setContentView(content)
            dialog.setCancelable(true)
            dialog.setCanceledOnTouchOutside(false)
            dialog.setOnCancelListener { complete?.invoke(null) }
            dialog.show()
            val width = (activity.resources.displayMetrics.widthPixels * 0.92f).toInt()
            val height = (activity.resources.displayMetrics.heightPixels * 0.76f).toInt()
            dialog.window?.setLayout(width, height)
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            handler.postDelayed(timeout, 240_000L)
            webView.loadUrl(url)
        }
    }

    private fun currentActivity(): Activity? = runCatching {
        val commonActivity = Class.forName("com.lagradost.cloudstream3.CommonActivity")
        val instance = commonActivity.getField("INSTANCE").get(null)
        commonActivity.getMethod("getActivity").invoke(instance) as? Activity
    }.getOrNull()
}
