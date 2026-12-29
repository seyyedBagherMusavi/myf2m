package top.film2media.tv

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class SessionStore(context: Context) {

    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "f2m_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        context.getSharedPreferences("f2m_fallback_prefs", Context.MODE_PRIVATE)
    }

    var username: String
        get() = prefs.getString("username", DEFAULT_USERNAME) ?: DEFAULT_USERNAME
        set(value) { prefs.edit().putString("username", value.trim()).apply() }

    var password: String
        get() = prefs.getString("password", DEFAULT_PASSWORD) ?: DEFAULT_PASSWORD
        set(value) { prefs.edit().putString("password", value).apply() }

    var sessionCookie: String
        get() = prefs.getString("session_cookie", DEFAULT_SESSION_COOKIE) ?: DEFAULT_SESSION_COOKIE
        set(value) { prefs.edit().putString("session_cookie", value.trim()).apply() }

    var baseUrl: String
        get() = (prefs.getString("base_url", DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL)
            .trim()
            .trimEnd('/')
            .ifBlank { DEFAULT_BASE_URL }
        set(value) {
            val normalized = value.trim().trimEnd('/')
            if (normalized.startsWith("http://") || normalized.startsWith("https://")) {
                prefs.edit().putString("base_url", normalized).apply()
            }
        }

    val searchApiUrl: String
        get() = "${baseUrl.trimEnd('/')}/quick-search"

    val profileUrl: String
        get() = "${baseUrl.trimEnd('/')}/profile/"

    var loginUrl: String
        get() = prefs.getString("login_url", DEFAULT_LOGIN_URL) ?: DEFAULT_LOGIN_URL
        set(value) { prefs.edit().putString("login_url", value.trim()).apply() }

    fun hasSession(): Boolean = sessionCookie.isNotBlank()

    fun clearSession() {
        prefs.edit().remove("session_cookie").apply()
    }

    companion object {
        const val DEFAULT_USERNAME = ""
        const val DEFAULT_PASSWORD = ""
        const val DEFAULT_SESSION_COOKIE = ""
        const val DEFAULT_BASE_URL = "https://www.myf2m.org"
        const val DEFAULT_LOGIN_URL = "https://www.myf2m.org/profile/"
        const val IMAGE_CDN = "https://intocdn.top"
        const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}
