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

    fun isAdmin(c: Context) = dpm(c).isAdminActive(admin(c))

    fun isOn(c: Context) = isAdmin(c) && !dpm(c).getCameraDisabled(admin(c))

    fun setCamera(c: Context, enabled: Boolean): Boolean {
        if (!isAdmin(c)) {
            log(c, Lang.t(c, "Device Admin is not active", "डिवाइस एडमिन सक्रिय नहीं है"))
            return false
        }
        return try {
            dpm(c).setCameraDisabled(admin(c), !enabled)
            if (!enabled) clearCameraSession(c)
            log(
                c,
                if (enabled) Lang.t(c, "Camera ON", "कैमरा चालू")
                else Lang.t(c, "Camera OFF", "कैमरा बंद")
            )
            true
        } catch (e: Throwable) {
            log(c, Lang.t(c, "Error: ${e.message}", "त्रुटि: ${e.message}"))
            false
        }
    }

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
            log(c, Lang.t(c, "Error: ${e.message}", "त्रुटि: ${e.message}"))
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
            lockCameraOnPowerEvent(
                c,
                Lang.t(c, "Device restarted -> Auto OFF", "फोन रीस्टार्ट -> अपने आप बंद")
            )
            return 0L
        }
        val rem = endElapsed - nowElapsed
        if (rem <= 0L) {
            lockCameraOnPowerEvent(
                c,
                Lang.t(c, "Timer ended -> Auto OFF", "टाइमर पूरा -> अपने आप बंद")
            )
            return 0L
        }
        return rem
    }

    fun verifyCameraSession(c: Context) {
        val rem = cameraSessionLeftMs(c)
        if (rem <= 0L && isOn(c)) {
            lockCameraOnPowerEvent(
                c,
                Lang.t(c, "Auto OFF (session ended / restart)", "अपने आप बंद (सेशन पूरा / रीस्टार्ट)")
            )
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

    // ---------- Security question ----------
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

    private fun syncLockout(c: Context, isBootEvent: Boolean): Long {
        val p = prefs(c)
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()
        val nowBoot = bootCount(c)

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
            log(c, Lang.t(c, "Lockout timer ended", "लॉकआउट टाइमर समाप्त"))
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
            log(
                c,
                Lang.t(
                    c,
                    "Date/Time change detected (timer protected)",
                    "तारीख/समय बदलाव का पता चला (टाइमर सुरक्षित)"
                )
            )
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
            val dur = Lang.formatDuration(c, rem)
            log(
                c,
                Lang.t(
                    c,
                    "Lockout resumed after restart ($dur remaining)",
                    "रीस्टार्ट के बाद लॉकआउट जारी ($dur शेष)"
                )
            )
            LockoutService.start(c)
        }
    }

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
            log(c, Lang.t(c, "Security question: incorrect answer", "सुरक्षा प्रश्न: गलत उत्तर"))
        }
        return ok
    }

    fun answerTriesLeft(c: Context): Int = 3 - (prefs(c).getInt("qfails", 0) % 3)

    // ---------- Device Owner ----------
    fun isOwner(c: Context) = dpm(c).isDeviceOwnerApp(c.packageName)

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

    // ---------- Theme & Language ----------
    fun isDark(c: Context) = prefs(c).getBoolean("dark", false)

    fun setDark(c: Context, dark: Boolean) {
        prefs(c).edit().putBoolean("dark", dark).apply()
    }

    fun lang(c: Context): String = prefs(c).getString("lang", Lang.EN) ?: Lang.EN

    fun setLang(c: Context, code: String) {
        prefs(c).edit().putString("lang", if (code == Lang.HI) Lang.HI else Lang.EN).apply()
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
