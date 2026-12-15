package com.example.data

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class AppPreferencesManager(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getPinnedConversations(): Set<String> {
        return prefs.getStringSet(KEY_PINNED_CONVERSATIONS, emptySet()).orEmpty().toSet()
    }

    fun togglePinnedConversation(conversationId: String): Set<String> {
        val current = getPinnedConversations().toMutableSet()
        if (!current.add(conversationId)) {
            current.remove(conversationId)
        }
        prefs.edit().putStringSet(KEY_PINNED_CONVERSATIONS, current).apply()
        return current
    }

    fun getPinnedMessagesByConversation(): Map<String, String> {
        val raw = prefs.getString(KEY_PINNED_MESSAGES_JSON, "") ?: ""
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val conv = keys.next()
                    val msgId = obj.optString(conv)
                    if (conv.isNotBlank() && msgId.isNotBlank()) put(conv, msgId)
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun setPinnedMessage(conversationId: String, messageId: String?): Map<String, String> {
        val current = getPinnedMessagesByConversation().toMutableMap()
        if (messageId.isNullOrBlank()) {
            current.remove(conversationId)
        } else {
            current[conversationId] = messageId
        }
        val obj = JSONObject()
        current.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(KEY_PINNED_MESSAGES_JSON, obj.toString()).apply()
        return current
    }

    fun getDisappearingTimersByConversation(): Map<String, Long> {
        val raw = prefs.getString(KEY_DISAPPEARING_TIMERS_JSON, "") ?: ""
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val conv = keys.next()
                    val ttl = obj.optLong(conv, 0L)
                    if (conv.isNotBlank() && ttl > 0L) put(conv, ttl)
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun setDisappearingTimer(conversationId: String, ttlSeconds: Long): Map<String, Long> {
        val current = getDisappearingTimersByConversation().toMutableMap()
        if (ttlSeconds <= 0L) {
            current.remove(conversationId)
        } else {
            current[conversationId] = ttlSeconds
        }
        val obj = JSONObject()
        current.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(KEY_DISAPPEARING_TIMERS_JSON, obj.toString()).apply()
        return current
    }

    fun isAppLockEnabled(): Boolean {
        return !prefs.getString(KEY_PIN_HASH, null).isNullOrBlank()
    }

    fun isBiometricEnabled(): Boolean {
        return isAppLockEnabled() && prefs.getBoolean(KEY_BIOMETRIC_ENABLED, false)
    }

    fun setBiometricEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).apply()
    }

    fun setPinCode(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = hashPin(pin, salt)
        prefs.edit()
            .putString(KEY_PIN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_PIN_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .apply()
    }

    fun clearAppLock() {
        prefs.edit()
            .remove(KEY_PIN_SALT)
            .remove(KEY_PIN_HASH)
            .putBoolean(KEY_BIOMETRIC_ENABLED, false)
            .apply()
    }

    fun verifyPin(pin: String): Boolean {
        val saltB64 = prefs.getString(KEY_PIN_SALT, null) ?: return false
        val hashB64 = prefs.getString(KEY_PIN_HASH, null) ?: return false
        val salt = runCatching { Base64.decode(saltB64, Base64.NO_WRAP) }.getOrNull() ?: return false
        val expected = runCatching { Base64.decode(hashB64, Base64.NO_WRAP) }.getOrNull() ?: return false
        val actual = hashPin(pin, salt)
        return MessageDigest.isEqual(expected, actual)
    }

    companion object {
        private const val PREFS_NAME = "ether_app_preferences"
        private const val KEY_PINNED_CONVERSATIONS = "pinned_conversations"
        private const val KEY_PINNED_MESSAGES_JSON = "pinned_messages_json"
        private const val KEY_DISAPPEARING_TIMERS_JSON = "disappearing_timers_json"
        private const val KEY_PIN_SALT = "app_lock_pin_salt"
        private const val KEY_PIN_HASH = "app_lock_pin_hash"
        private const val KEY_BIOMETRIC_ENABLED = "app_lock_biometric"

        internal fun hashPin(pin: String, salt: ByteArray): ByteArray {
            val spec = PBEKeySpec(pin.toCharArray(), salt, 12_000, 256)
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        }
    }
}
