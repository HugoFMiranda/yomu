package eu.kanade.tachiyomi.network

import android.content.Context
import com.chuckerteam.chucker.api.ChuckerCollector
import com.chuckerteam.chucker.api.ChuckerInterceptor
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import eu.kanade.tachiyomi.network.interceptor.UncaughtExceptionInterceptor
import eu.kanade.tachiyomi.network.interceptor.UserAgentInterceptor
import eu.kanade.tachiyomi.util.system.WebViewUtil
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import timber.log.Timber
import uy.kohesive.injekt.injectLazy
import java.io.File
import java.util.concurrent.TimeUnit

class NetworkHelper(val context: Context) {

    private val preferences: PreferencesHelper by injectLazy()

    private val cacheDir = File(context.cacheDir, "network_cache")

    private val cacheSize = 5L * 1024 * 1024 // 5 MiB

    val cookieJar = AndroidCookieJar()

    private val userAgentInterceptor by lazy { UserAgentInterceptor(::defaultUserAgent) }
    private val cloudflareInterceptor by lazy {
        CloudflareInterceptor(context, cookieJar, ::defaultUserAgent)
    }

    private val baseClientBuilder: OkHttpClient.Builder
        get() {
            val builder = OkHttpClient.Builder()
                .cookieJar(cookieJar)
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(2, TimeUnit.MINUTES)
                .addInterceptor(UncaughtExceptionInterceptor())
                .addInterceptor(userAgentInterceptor)
                .apply {
                    if (BuildConfig.DEBUG) {
                        addInterceptor(
                            ChuckerInterceptor.Builder(context)
                                .collector(ChuckerCollector(context))
                                .maxContentLength(250000L)
                                .redactHeaders(emptySet())
                                .alwaysReadResponseBody(false)
                                .build(),
                        )
                    }

                    if (preferences.verboseLogging().get()) {
                        // Logs "<-- 200 OK <url> (123ms, 45.6 kB body)" per request, which is what
                        // makes it possible to tell a slow source from a slow app.
                        addNetworkInterceptor(
                            // Logged through Timber at WARN so it survives into the crash log dump
                            HttpLoggingInterceptor { Timber.tag("OkHttp").w(it) }.apply {
                                level = HttpLoggingInterceptor.Level.HEADERS
                                // The log ends up in shared crash logs, keep logins and sessions out of it
                                if (preferences.redactSensitiveHeaders().get()) {
                                    SENSITIVE_HEADERS.forEach { redactHeader(it) }
                                }
                            },
                        )
                    }

                    when (preferences.dohProvider()) {
                        PREF_DOH_CLOUDFLARE -> dohCloudflare()
                        PREF_DOH_GOOGLE -> dohGoogle()
                        PREF_DOH_ADGUARD -> dohAdGuard()
                        PREF_DOH_QUAD9 -> dohQuad9()
                    }
                }

            return builder
        }

    // Cloudflare interceptor is part of the default client, like Mihon,
    // since modern extensions expect network.client to solve challenges
    val client by lazy {
        baseClientBuilder
            .cache(Cache(cacheDir, cacheSize))
            .addInterceptor(cloudflareInterceptor)
            .build()
    }

    @Deprecated("The regular client handles Cloudflare by default")
    @Suppress("UNUSED")
    val cloudflareClient: OkHttpClient
        get() = client

    val defaultUserAgent
        get() = preferences.defaultUserAgent().get().replace("\n", " ").trim()

    companion object {
        private val SENSITIVE_HEADERS = listOf("Authorization", "Auth", "Cookie", "Set-Cookie")

        /** Chrome on Android user agent matching the installed WebView's version, read once per process. */
        val DEFAULT_USER_AGENT: String by lazy { WebViewUtil.getDefaultUserAgent() }
    }
}
