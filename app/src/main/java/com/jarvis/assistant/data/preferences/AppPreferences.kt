package com.jarvis.assistant.data.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.jarvis.assistant.data.model.ChatTurn

/**
 * Central preference store for Jarvis.
 *
 * Everyday settings live in the app's own preference file. The API access value and the
 * owner voice profile are kept in the device-encrypted store when the platform provides
 * one, and [canStoreApiKeySecurely] reports which store is really in use, so no screen
 * ever claims stronger protection than the device actually gives.
 */
class AppPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val securePrefs: SharedPreferences? = try {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            SECURE_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (error: Throwable) {
        null
    }

    private val json = Gson()

    init {
        migratePlainValueToSecureStore()
    }

    val canStoreApiKeySecurely: Boolean
        get() = securePrefs != null

    private fun secureStore(): SharedPreferences = securePrefs ?: prefs

    // ---- identity and connection ----

    var apiKey: String
        get() = secureStore().getString(KEY_API_KEY, "") ?: ""
        set(value) {
            secureStore().edit().putString(KEY_API_KEY, value).apply()
        }

    var customEndpoint: String
        get() = prefs.getString(KEY_CUSTOM_ENDPOINT, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_CUSTOM_ENDPOINT, value).apply()
        }

    var aiModel: String
        get() = prefs.getString(KEY_AI_MODEL, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_AI_MODEL, value).apply()
        }

    var customChatModel: String
        get() = prefs.getString(KEY_CUSTOM_CHAT_MODEL, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_CUSTOM_CHAT_MODEL, value).apply()
        }

    // ---- operator identity ----

    var userName: String
        get() = prefs.getString(KEY_USER_NAME, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_USER_NAME, value).apply()
        }

    var creatorName: String
        get() = prefs.getString(KEY_CREATOR_NAME, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_CREATOR_NAME, value).apply()
        }

    var creatorEmail: String
        get() = prefs.getString(KEY_CREATOR_EMAIL, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_CREATOR_EMAIL, value).apply()
        }

    var creatorSecretPhrase: String
        get() = prefs.getString(KEY_CREATOR_PHRASE, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_CREATOR_PHRASE, value).apply()
        }

    // ---- persona, voice and conversation ----

    var personality: String
        get() = prefs.getString(KEY_PERSONALITY, PERSONALITY_JARVIS) ?: PERSONALITY_JARVIS
        set(value) {
            prefs.edit().putString(KEY_PERSONALITY, value).apply()
        }

    var voice: String
        get() = prefs.getString(KEY_VOICE, VOICE_DEFAULT) ?: VOICE_DEFAULT
        set(value) {
            prefs.edit().putString(KEY_VOICE, value).apply()
        }

    var customWakeWord: String
        get() = prefs.getString(KEY_WAKE_WORD, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_WAKE_WORD, value).apply()
        }

    var isMicMuted: Boolean
        get() = prefs.getBoolean(KEY_MIC_MUTED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_MIC_MUTED, value).apply()
        }

    // ---- owner voice ----

    var isOwnerVoiceEnabled: Boolean
        get() = prefs.getBoolean(KEY_OWNER_VOICE_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_OWNER_VOICE_ENABLED, value).apply()
        }

    var ownerVoiceThreshold: Float
        get() = prefs.getFloat(KEY_OWNER_VOICE_THRESHOLD, DEFAULT_VOICE_THRESHOLD)
        set(value) {
            prefs.edit().putFloat(KEY_OWNER_VOICE_THRESHOLD, value).apply()
        }

    fun hasOwnerVoiceProfile(): Boolean = getOwnerVoiceProfile() != null

    fun getOwnerVoiceProfile(): FloatArray? {
        val stored = secureStore().getString(KEY_OWNER_PROFILE, null) ?: return null
        val vector = decodeVector(stored)
        return if (vector.isEmpty()) null else vector
    }

    fun getOwnerVoiceSamples(): List<FloatArray> {
        val stored = secureStore().getString(KEY_OWNER_SAMPLES, null) ?: return emptyList()
        return try {
            val values: List<List<Float>> = json.fromJson(stored, object : TypeToken<List<List<Float>>>() {}.type)
            values.map { it.toFloatArray() }
        } catch (error: Throwable) {
            emptyList()
        }
    }

    fun saveOwnerVoiceProfile(profile: FloatArray, samples: List<FloatArray>) {
        secureStore().edit()
            .putString(KEY_OWNER_PROFILE, json.toJson(profile.toList()))
            .putString(KEY_OWNER_SAMPLES, json.toJson(samples.map { it.toList() }))
            .apply()
        isOwnerVoiceEnabled = true
    }

    fun clearOwnerVoiceProfile() {
        secureStore().edit().remove(KEY_OWNER_PROFILE).remove(KEY_OWNER_SAMPLES).apply()
        isOwnerVoiceEnabled = false
    }

    private fun decodeVector(stored: String): FloatArray = try {
        val values: List<Float> = json.fromJson(stored, object : TypeToken<List<Float>>() {}.type)
        values.toFloatArray()
    } catch (error: Throwable) {
        FloatArray(0)
    }

    // ---- appearance ----

    var appTheme: String
        get() = prefs.getString(KEY_APP_THEME, THEME_DEFAULT) ?: THEME_DEFAULT
        set(value) {
            prefs.edit().putString(KEY_APP_THEME, value).apply()
        }

    var customThemeColor: String
        get() = prefs.getString(KEY_CUSTOM_THEME_COLOR, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_CUSTOM_THEME_COLOR, value).apply()
        }

    // ---- task overlay ----

    var isTaskOverlayEnabled: Boolean
        get() = prefs.getBoolean(KEY_OVERLAY_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_OVERLAY_ENABLED, value).apply()
        }

    var taskOverlayMode: String
        get() = prefs.getString(KEY_OVERLAY_MODE, OVERLAY_MODE_WORKING) ?: OVERLAY_MODE_WORKING
        set(value) {
            prefs.edit().putString(KEY_OVERLAY_MODE, value).apply()
        }

    var taskOverlayAvatar: String
        get() = prefs.getString(KEY_OVERLAY_AVATAR, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_OVERLAY_AVATAR, value).apply()
        }

    var taskOverlayEdge: String
        get() = prefs.getString(KEY_OVERLAY_EDGE, EDGE_RIGHT) ?: EDGE_RIGHT
        set(value) {
            prefs.edit().putString(KEY_OVERLAY_EDGE, value).apply()
        }

    var taskOverlayFreePosition: Boolean
        get() = prefs.getBoolean(KEY_OVERLAY_FREE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_OVERLAY_FREE, value).apply()
        }

    var taskOverlayX: Int
        get() = prefs.getInt(KEY_OVERLAY_X, -1)
        set(value) {
            prefs.edit().putInt(KEY_OVERLAY_X, value).apply()
        }

    var taskOverlayY: Int
        get() = prefs.getInt(KEY_OVERLAY_Y, -1)
        set(value) {
            prefs.edit().putInt(KEY_OVERLAY_Y, value).apply()
        }

    // ---- privacy and notifications ----

    var isThiefGuardEnabled: Boolean
        get() = prefs.getBoolean(KEY_THIEF_GUARD, false)
        set(value) {
            prefs.edit().putBoolean(KEY_THIEF_GUARD, value).apply()
        }

    var notificationAiSummaryConsent: Boolean
        get() = prefs.getBoolean(KEY_NOTIFICATION_SUMMARY_CONSENT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_NOTIFICATION_SUMMARY_CONSENT, value).apply()
        }

    var pendingAdminContactPopup: Boolean
        get() = prefs.getBoolean(KEY_PENDING_ADMIN_POPUP, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PENDING_ADMIN_POPUP, value).apply()
        }

    var notificationExcludedApps: Set<String>
        get() = prefs.getStringSet(KEY_EXCLUDED_APPS, emptySet())?.toSet() ?: emptySet()
        set(value) {
            prefs.edit().putStringSet(KEY_EXCLUDED_APPS, value).apply()
        }

    var siteAgentCount: Int
        get() = prefs.getInt(KEY_SITE_AGENT_COUNT, 0)
        set(value) {
            prefs.edit().putInt(KEY_SITE_AGENT_COUNT, value).apply()
        }

    /** Legacy builds kept an unlock value in plain storage; it is dropped here. */
    fun clearLegacyUnlockCredential() {
        prefs.edit().remove(KEY_LEGACY_UNLOCK).remove(KEY_LEGACY_UNLOCK_HASH).apply()
    }

    // ---- conversation history ----

    fun loadChatHistory(): List<ChatTurn> {
        val stored = prefs.getString(KEY_CHAT_HISTORY, null) ?: return emptyList()
        return try {
            val turns: List<ChatTurn> = json.fromJson(stored, object : TypeToken<List<ChatTurn>>() {}.type)
            turns
        } catch (error: Throwable) {
            emptyList()
        }
    }

    fun saveChatHistory(turns: List<ChatTurn>) {
        prefs.edit().putString(KEY_CHAT_HISTORY, json.toJson(turns)).apply()
    }

    fun clearChatHistory() {
        prefs.edit().remove(KEY_CHAT_HISTORY).apply()
    }

    private fun migratePlainValueToSecureStore() {
        val secure = securePrefs ?: return
        val legacy = prefs.getString(KEY_API_KEY, null) ?: return
        if (secure.getString(KEY_API_KEY, null).isNullOrEmpty() && legacy.isNotEmpty()) {
            secure.edit().putString(KEY_API_KEY, legacy).apply()
        }
        prefs.edit().remove(KEY_API_KEY).apply()
    }

    companion object {
        private const val FILE = "jarvis_preferences"
        private const val SECURE_FILE = "jarvis_secure_preferences"

        private const val KEY_API_KEY = "api_key"
        private const val KEY_CUSTOM_ENDPOINT = "custom_endpoint"
        private const val KEY_AI_MODEL = "ai_model"
        private const val KEY_CUSTOM_CHAT_MODEL = "custom_chat_model"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_CREATOR_NAME = "creator_name"
        private const val KEY_CREATOR_EMAIL = "creator_email"
        private const val KEY_CREATOR_PHRASE = "creator_secret_phrase"
        private const val KEY_PERSONALITY = "personality"
        private const val KEY_VOICE = "voice"
        private const val KEY_WAKE_WORD = "custom_wake_word"
        private const val KEY_MIC_MUTED = "is_mic_muted"
        private const val KEY_OWNER_VOICE_ENABLED = "owner_voice_enabled"
        private const val KEY_OWNER_VOICE_THRESHOLD = "owner_voice_threshold"
        private const val KEY_OWNER_PROFILE = "owner_voice_profile"
        private const val KEY_OWNER_SAMPLES = "owner_voice_samples"
        private const val KEY_APP_THEME = "app_theme"
        private const val KEY_CUSTOM_THEME_COLOR = "custom_theme_color"
        private const val KEY_OVERLAY_ENABLED = "task_overlay_enabled"
        private const val KEY_OVERLAY_MODE = "task_overlay_mode"
        private const val KEY_OVERLAY_AVATAR = "task_overlay_avatar"
        private const val KEY_OVERLAY_EDGE = "task_overlay_edge"
        private const val KEY_OVERLAY_FREE = "task_overlay_free_position"
        private const val KEY_OVERLAY_X = "task_overlay_x"
        private const val KEY_OVERLAY_Y = "task_overlay_y"
        private const val KEY_THIEF_GUARD = "thief_guard_enabled"
        private const val KEY_NOTIFICATION_SUMMARY_CONSENT = "notification_ai_summary_consent"
        private const val KEY_PENDING_ADMIN_POPUP = "pending_admin_contact_popup"
        private const val KEY_EXCLUDED_APPS = "notification_excluded_apps"
        private const val KEY_SITE_AGENT_COUNT = "site_agent_count"
        private const val KEY_LEGACY_UNLOCK = "unlock_credential"
        private const val KEY_LEGACY_UNLOCK_HASH = "unlock_credential_hash"
        private const val KEY_CHAT_HISTORY = "chat_history"

        const val PERSONALITY_JARVIS = "jarvis"
        const val VOICE_DEFAULT = "Aoede"
        const val THEME_DEFAULT = "default"
        const val OVERLAY_MODE_WORKING = "working"
        const val EDGE_RIGHT = "right"
        const val DEFAULT_VOICE_THRESHOLD = 0.70f
    }
}
