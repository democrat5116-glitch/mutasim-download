package com.agent.guardian

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Local settings. The parent PIN is stored only as a salted PBKDF2 hash. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("agent", Context.MODE_PRIVATE)

    // ---- PIN ----
    val hasPin: Boolean get() = sp.contains(K_PIN_HASH)

    fun setPin(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        sp.edit()
            .putString(K_PIN_SALT, salt.toHex())
            .putString(K_PIN_HASH, hash(pin, salt).toHex())
            .putInt(K_FAILS, 0)
            .putLong(K_LOCK_UNTIL, 0)
            .apply()
    }

    /** Returns true if correct. Tracks failures and applies an increasing lockout. */
    fun checkPin(pin: String): Boolean {
        val salt = sp.getString(K_PIN_SALT, null)?.fromHex() ?: return false
        val stored = sp.getString(K_PIN_HASH, null)?.fromHex() ?: return false
        val ok = MessageDigest.isEqual(stored, hash(pin, salt))
        if (ok) {
            sp.edit().putInt(K_FAILS, 0).putLong(K_LOCK_UNTIL, 0).apply()
        } else {
            val fails = sp.getInt(K_FAILS, 0) + 1
            val e = sp.edit().putInt(K_FAILS, fails)
            if (fails >= 5) {
                val seconds = 30L shl (fails - 5).coerceAtMost(6) // 30s … 32 min
                e.putLong(K_LOCK_UNTIL, System.currentTimeMillis() + seconds * 1000)
            }
            e.apply()
        }
        return ok
    }

    /** Milliseconds left before another PIN attempt is allowed (0 = allowed). */
    fun lockoutRemaining(): Long =
        (sp.getLong(K_LOCK_UNTIL, 0) - System.currentTimeMillis()).coerceAtLeast(0)

    // ---- Blocked apps ----
    var blocked: Set<String>
        get() = sp.getStringSet(K_BLOCKED, emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet(K_BLOCKED, v).apply()

    /** Packages Agent itself suspended, so it only ever un-suspends its own work. */
    var suspendedByAgent: Set<String>
        get() = sp.getStringSet(K_SUSPENDED, emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet(K_SUSPENDED, v).apply()

    /** Full lock: every app stopped except phone/SMS, until the parent turns it off. */
    var fullLock: Boolean
        get() = sp.getBoolean(K_FULL_LOCK, false)
        set(v) = sp.edit().putBoolean(K_FULL_LOCK, v).apply()

    var ownerInitDone: Boolean
        get() = sp.getBoolean(K_OWNER_INIT, false)
        set(v) = sp.edit().putBoolean(K_OWNER_INIT, v).apply()

    // ---- Bedtime ----
    var bedtimeOn: Boolean
        get() = sp.getBoolean(K_BED_ON, false)
        set(v) = sp.edit().putBoolean(K_BED_ON, v).apply()

    /** Minutes after midnight. Defaults: 22:00 → 06:30. */
    var bedStart: Int
        get() = sp.getInt(K_BED_START, 22 * 60)
        set(v) = sp.edit().putInt(K_BED_START, v).apply()

    var bedEnd: Int
        get() = sp.getInt(K_BED_END, 6 * 60 + 30)
        set(v) = sp.edit().putInt(K_BED_END, v).apply()

    private fun hash(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 60_000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    private fun String.fromHex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private companion object {
        const val K_PIN_HASH = "pin_hash"
        const val K_PIN_SALT = "pin_salt"
        const val K_FAILS = "pin_fails"
        const val K_LOCK_UNTIL = "pin_lock_until"
        const val K_BLOCKED = "blocked"
        const val K_SUSPENDED = "suspended_by_agent"
        const val K_BED_ON = "bed_on"
        const val K_BED_START = "bed_start"
        const val K_BED_END = "bed_end"
        const val K_OWNER_INIT = "owner_init_done"
        const val K_FULL_LOCK = "full_lock"
    }
}
