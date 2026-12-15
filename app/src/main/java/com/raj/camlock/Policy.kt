package com.raj.camlock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

object Policy {
    private const val MAX_LOCK_MS = 24L * 60L * 60_000L
    private const val CLOCK_SKEW_THRESHOLD_MS = 60_000L

    fun dpm(c: Context) =
        c.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    fun admin(c: Context) = ComponentName(c, AdminReceiver::class.java)
    private fun prefs(c: Context) = c.getSharedPreferences("camlock", Context.MODE_PRIVATE)

    // Check karein ki Device Admin active hai ya nahi
    fun isAdmin(c: Context) = dpm(c).isAdminActive(admin(c))

    // Camera chalu hai?
    fun isOn(c: Context) = isAdmin(c) && !dpm(c).getCameraDisabled(admin(c))

    // enabled=true -> camera chalu, false -> camera band
    fun setCamera(c: Context, enabled: Boolean): Boolean {
        if (!isAdmin(c)) {
            log(c, "Device Admin active nahi hai")
            return false
        }
        return try {
            dpm(c).setCameraDisabled(admin(c), !enabled)
            if (!enabled) clearCameraSession(c)
            log(c, if (enabled) "Camera ON" else "Camera OFF")
            true
        } catch (e: Throwable) {
            log(c, "Error: ${e.message}")
            false
        }
    }

    // Power off ya restart hone par camera auto-lock karo (sirf ON tha to history mein log karo)
    fun lockCameraOnPowerEvent(c: Context, reason: String) {
        clearCameraSession(c)
        if (!isAdmin(c)) return
        val wasOn = isOn(c)
        try {
            dpm(c).setCameraDisabled(admin(c), true)
            if (wasOn) {
                log(c, reason)
            }
        } catch (e: Throwable) {
            log(c, "Error: ${e.message}")
        }
    }

    // ---------- Camera ON monotonic session timer ----------
    fun startCameraSession(c: Context, durationMs: Long) {
        val nowElapsed = SystemClock.elapsedRealtime()
        prefs(c).edit()
            .putLong("cam_start_elapsed", nowElapsed)
            .putLong("cam_end_elapsed", nowElapsed + durationMs.coerceAtLeast(1000L))
            .putInt("cam_boot", bootCount(c))
            .commit()
    }

    fun clearCameraSession(c: Context) {
        prefs(c).edit()
            .remove("cam_start_elapsed")
            .remove("cam_end_elapsed")
            .remove("cam_boot")
            .commit()
    }

    // Camera ON session ka bacha hua monotonic samay (0 = session nahi hai / khatam / reboot hua)
    fun cameraSessionLeftMs(c: Context): Long {
        val p = prefs(c)
        val endElapsed = p.getLong("cam_end_elapsed", 0L)
        if (endElapsed <= 0L) return 0L
        val startElapsed = p.getLong("cam_start_elapsed", 0L)
        val savedBoot = p.getInt("cam_boot", -1)
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowBoot = bootCount(c)
        val rebooted = (savedBoot != -1 && nowBoot != -1 && nowBoot != savedBoot) ||
            (nowElapsed < startElapsed)
        if (rebooted) {
            lockCameraOnPowerEvent(c, "Phone restart -> auto OFF")
            return 0L
        }
        val rem = endElapsed - nowElapsed
        if (rem <= 0L) {
            lockCameraOnPowerEvent(c, "Timer khatam -> auto OFF")
            return 0L
        }
        return rem
    }

    // App khulne par verify karo: agar reboot hua tha ya timer khatam ho chuka hai to camera lock rahe
    fun verifyCameraSession(c: Context) {
        val rem = cameraSessionLeftMs(c)
        if (rem <= 0L && isOn(c)) {
            lockCameraOnPowerEvent(c, "Auto OFF (session khatam / restart)")
        }
    }

    // ---------- Password ----------
    fun hasPassword(c: Context) = prefs(c).contains("hash")

    private fun hash(salt: String, pw: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest((salt + pw).toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun setPassword(c: Context, pw: String) {
        val salt = UUID.randomUUID().toString()
        prefs(c).edit().putString("salt", salt).putString("hash", hash(salt, pw)).apply()
    }

    fun check(c: Context, pw: String): Boolean {
        val p = prefs(c)
        val salt = p.getString("salt", "") ?: ""
        return hash(salt, pw) == p.getString("hash", "")
    }

    // ---------- Security question (password reset ka doosra tarika) ----------
    fun hasQuestion(c: Context) = prefs(c).contains("qhash")

    fun question(c: Context): String = prefs(c).getString("q", "") ?: ""

    private fun normAnswer(a: String) =
        a.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

    fun setQuestion(c: Context, q: String, answer: String) {
        val salt = UUID.randomUUID().toString()
        prefs(c).edit()
            .putString("q", q.trim())
            .putString("qsalt", salt)
            .putString("qhash", hash(salt, normAnswer(answer)))
            .putInt("qfails", 0)
            .putLong("qlock", 0L)
            .putLong("qlock_rem", 0L)
            .remove("qlock_elapsed")
            .remove("qlock_wall")
            .remove("qlock_boot")
            .remove("qlock_tamper_logged")
            .commit()
        LockoutService.stop(c)
    }

    private fun bootCount(c: Context): Int = try {
        Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (_: Throwable) {
        -1
    }

    private fun clearLockoutState(c: Context) {
        prefs(c).edit()
            .putLong("qlock", 0L)
            .putLong("qlock_rem", 0L)
            .remove("qlock_elapsed")
            .remove("qlock_wall")
            .remove("qlock_boot")
            .remove("qlock_tamper_logged")
            .commit()
        LockoutService.stop(c)
    }

    private fun startLockout(c: Context, durationMs: Long) {
        val clamped = durationMs.coerceIn(1L, MAX_LOCK_MS)
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()
        val nowBoot = bootCount(c)
        prefs(c).edit()
            .putLong("qlock_rem", clamped)
            .putLong("qlock_elapsed", nowElapsed)
            .putLong("qlock_wall", nowWall)
            .putInt("qlock_boot", nowBoot)
            .putLong("qlock", nowWall + clamped)
            .putBoolean("qlock_tamper_logged", false)
            .commit()
        LockoutService.start(c)
    }

    // Har second notification / UI tick ke liye lightweight monotonic read
    fun peekLockLeftMs(c: Context): Long {
        val p = prefs(c)
        val savedRem = p.getLong("qlock_rem", 0L)
        if (savedRem <= 0L) return 0L
        val savedElapsed = p.getLong("qlock_elapsed", -1L)
        val nowElapsed = SystemClock.elapsedRealtime()
        val savedBoot = p.getInt("qlock_boot", -1)
        val nowBoot = bootCount(c)
        val rebooted = (savedBoot != -1 && nowBoot != -1 && nowBoot != savedBoot) ||
            (savedElapsed < 0L) ||
            (nowElapsed < savedElapsed)
        if (rebooted) {
            return syncLockout(c, isBootEvent = false)
        }
        val passed = (nowElapsed - savedElapsed).coerceAtLeast(0L)
        return (savedRem - passed).coerceAtLeast(0L)
    }

    /**
     * Pure internal monotonic timer (Settings Date/Time ko bina chhede):
     * - Sirf SystemClock.elapsedRealtime() se time ghatta hai (Date/Time badalne ka 0 asar).
     * - Power off / restart par bacha hua samay surakshit rehta hai aur phone ON hote hi wahin se resume hota hai.
     */
    private fun syncLockout(c: Context, isBootEvent: Boolean): Long {
        val p = prefs(c)
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()
        val nowBoot = bootCount(c)

        // Purane version se upgrade compatibility
        if (!p.contains("qlock_rem")) {
            val legacyEnd = p.getLong("qlock", 0L)
            val legacyLeft = legacyEnd - nowWall
            if (legacyLeft > 0L) {
                val migrated = legacyLeft.coerceAtMost(MAX_LOCK_MS)
                p.edit()
                    .putLong("qlock_rem", migrated)
                    .putLong("qlock_elapsed", nowElapsed)
                    .putLong("qlock_wall", nowWall)
                    .putInt("qlock_boot", nowBoot)
                    .putLong("qlock", nowWall + migrated)
                    .putBoolean("qlock_tamper_logged", false)
                    .commit()
                return migrated
            }
            return 0L
        }

        val savedRem = p.getLong("qlock_rem", 0L)
        if (savedRem <= 0L) return 0L

        val savedElapsed = p.getLong("qlock_elapsed", -1L)
        val savedWall = p.getLong("qlock_wall", nowWall)
        val savedBoot = p.getInt("qlock_boot", -1)

        val rebooted = (savedBoot != -1 && nowBoot != -1 && nowBoot != savedBoot) ||
            (savedElapsed < 0L) ||
            (nowElapsed < savedElapsed)

        val passedMs: Long
        var clockTampered = false

        if (rebooted) {
            passedMs = if (isBootEvent) 0L else nowElapsed.coerceAtLeast(0L)
        } else {
            val deltaElapsed = (nowElapsed - savedElapsed).coerceAtLeast(0L)
            val deltaWall = nowWall - savedWall
            if (abs(deltaWall - deltaElapsed) > CLOCK_SKEW_THRESHOLD_MS) {
                clockTampered = true
            }
            passedMs = deltaElapsed
        }

        val newRem = (savedRem - passedMs).coerceAtLeast(0L)
        if (newRem <= 0L) {
            clearLockoutState(c)
            log(c, "Lockout timer khatam")
            return 0L
        }

        val alreadyLoggedTamper = p.getBoolean("qlock_tamper_logged", false)
        p.edit()
            .putLong("qlock_rem", newRem)
            .putLong("qlock_elapsed", nowElapsed)
            .putLong("qlock_wall", nowWall)
            .putInt("qlock_boot", nowBoot)
            .putLong("qlock", nowWall + newRem)
            .putBoolean("qlock_tamper_logged", alreadyLoggedTamper || clockTampered)
            .commit()

        if (clockTampered && !alreadyLoggedTamper) {
            log(c, "Time/Date badlav detect hua (timer surakshit)")
        }

        return newRem
    }

    fun answerLockLeftMs(c: Context): Long = syncLockout(c, isBootEvent = false)

    fun checkpointLockout(c: Context) {
        if (prefs(c).getLong("qlock_rem", 0L) > 0L) {
            syncLockout(c, isBootEvent = false)
        }
    }

    fun onBootLockout(c: Context) {
        val rem = syncLockout(c, isBootEvent = true)
        if (rem > 0L) {
            log(c, "Restart ke baad lockout jaari (${formatDuration(rem)} baaki)")
            LockoutService.start(c)
        }
    }

    // Hamesha poore seconds ke saath dikhao (ghante, min aur sec teeno)
    fun formatDuration(ms: Long): String {
        val totalSec = ((ms + 999L) / 1000L).coerceAtLeast(1L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return when {
            hours > 0L -> String.format(Locale.US, "%d ghante %02d min %02d sec", hours, mins, secs)
            mins > 0L -> String.format(Locale.US, "%d min %02d sec", mins, secs)
            else -> String.format(Locale.US, "%d sec", secs)
        }
    }

    // Har 3 galat jawab par lock: 5 min, 10 min, 20 min ... (max 24 ghante)
    fun checkAnswer(c: Context, answer: String): Boolean {
        if (answerLockLeftMs(c) > 0L) return false
        val p = prefs(c)
        val salt = p.getString("qsalt", "") ?: ""
        val ok = hash(salt, normAnswer(answer)) == p.getString("qhash", "")
        if (ok) {
            p.edit().putInt("qfails", 0).commit()
            clearLockoutState(c)
        } else {
            val fails = p.getInt("qfails", 0) + 1
            p.edit().putInt("qfails", fails).commit()
            if (fails % 3 == 0) {
                val round = fails / 3 - 1
                val mins = (5L shl minOf(round, 8)).coerceAtMost(1440L)
                startLockout(c, mins * 60_000L)
            }
            log(c, "Security question: galat jawab")
        }
        return ok
    }

    fun answerTriesLeft(c: Context): Int = 3 - (prefs(c).getInt("qfails", 0) % 3)

    // ---------- Device Owner (ADB setup) ----------
    fun isOwner(c: Context) = dpm(c).isDeviceOwnerApp(c.packageName)

    // v8 mein laga hua Settings Date/Time lock hatao taaki user freely manual Date/Time badal sake
    fun releaseTimeLock(c: Context) {
        if (!isOwner(c)) return
        val d = dpm(c)
        val a = admin(c)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                d.clearUserRestriction(a, UserManager.DISALLOW_CONFIG_DATE_TIME)
            } catch (_: Throwable) {
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            try {
                @Suppress("DEPRECATION")
                d.setAutoTimeRequired(a, false)
            } catch (_: Throwable) {
            }
        }
    }

    // ---------- Theme (sirf Light ya Dark) ----------
    fun isDark(c: Context) = prefs(c).getBoolean("dark", false)

    fun setDark(c: Context, dark: Boolean) {
        prefs(c).edit().putBoolean("dark", dark).apply()
    }

    // ---------- Log ----------
    fun log(c: Context, msg: String) {
        val t = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault()).format(Date())
        val old = (prefs(c).getString("log", "") ?: "")
            .lines().filter { it.isNotBlank() }.take(19)
        prefs(c).edit().putString("log", (listOf("$t  $msg") + old).joinToString("\n")).apply()
    }

    fun logText(c: Context): String = prefs(c).getString("log", "") ?: ""

    fun clearLog(c: Context) {
        prefs(c).edit().remove("log").apply()
    }

    fun lastLine(c: Context): String = logText(c).lines().firstOrNull() ?: ""
}
