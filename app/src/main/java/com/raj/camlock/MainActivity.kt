package com.raj.camlock

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.hardware.fingerprint.FingerprintManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var root: LinearLayout
    private var resetMode = false
    // Android 8/9 par optional Device Owner guide dikhana hai ya nahi
    private var showGuide = false
    // Password bhool gaye wali screen / security question badalne wali screen
    private var forgotMode = false
    private var questionMode = false

    private val uiHandler = Handler(Looper.getMainLooper())
    private var lockTickRunnable: Runnable? = null

    private var darkMode = false

    // Theme palette (Clean White Light theme & Pure AMOLED Dark theme)
    private fun colBg() = if (darkMode) Color.BLACK else Color.parseColor("#F5F7FA")
    private fun colHeaderBg() = if (darkMode) Color.parseColor("#0A0C10") else Color.WHITE
    private fun colCardBg() = if (darkMode) Color.parseColor("#12151A") else Color.WHITE
    private fun colBorder() = if (darkMode) Color.parseColor("#262B33") else Color.parseColor("#E2E8F0")
    private fun colText() = if (darkMode) Color.parseColor("#F8FAFC") else Color.parseColor("#0F172A")
    private fun colSubText() = if (darkMode) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")
    private fun colInputBg() = if (darkMode) Color.parseColor("#1A1F26") else Color.parseColor("#F8FAFC")
    private fun colPrimary() = if (darkMode) Color.parseColor("#3B82F6") else Color.parseColor("#1A73E8")
    private fun colSecondaryBg() = if (darkMode) Color.parseColor("#1E293B") else Color.parseColor("#E8F0FE")
    private fun colSecondaryText() = if (darkMode) Color.parseColor("#93C5FD") else Color.parseColor("#174EA6")
    private fun colDanger() = if (darkMode) Color.parseColor("#DC2626") else Color.parseColor("#D93025")
    private fun colSafe() = if (darkMode) Color.parseColor("#22C55E") else Color.parseColor("#15803D")
    private fun colWarn() = if (darkMode) Color.parseColor("#F59E0B") else Color.parseColor("#B45309")

    override fun onCreate(savedInstanceState: Bundle?) {
        darkMode = Policy.isDark(this)
        setTheme(
            if (darkMode) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar
        )
        super.onCreate(savedInstanceState)
        applySystemBars()
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun applySystemBars() {
        try {
            window.statusBarColor = colHeaderBg()
            window.navigationBarColor = colBg()
            if (Build.VERSION.SDK_INT >= 30) {
                val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                val flags = if (darkMode) 0 else mask
                window.insetsController?.setSystemBarsAppearance(flags, mask)
            } else {
                @Suppress("DEPRECATION")
                val v = window.decorView
                @Suppress("DEPRECATION")
                v.systemUiVisibility = if (darkMode) {
                    v.systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                } else {
                    v.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                }
            }
        } catch (_: Throwable) {
        }
    }

    override fun onResume() {
        super.onResume()
        if (Policy.isOwner(this)) {
            Policy.releaseTimeLock(this)
        }
        Policy.verifyCameraSession(this)
        if (Policy.answerLockLeftMs(this) > 0L) {
            LockoutService.start(this)
        }
        render()
    }

    override fun onPause() {
        stopLockTicker()
        Policy.checkpointLockout(this)
        super.onPause()
    }

    private fun stopLockTicker() {
        lockTickRunnable?.let { uiHandler.removeCallbacks(it) }
        lockTickRunnable = null
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun roundedBg(fillColor: Int, radiusDp: Int, strokeColor: Int? = null, strokeDp: Int = 1) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fillColor)
            if (strokeColor != null) {
                setStroke(dp(strokeDp), strokeColor)
            }
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(colCardBg(), 14, colBorder(), 1)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(12)
        }
    }

    private fun tv(
        t: String,
        size: Float = 15f,
        bold: Boolean = false,
        color: Int = colText()
    ) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun btn(
        t: String,
        bgColor: Int = colPrimary(),
        textColor: Int = Color.WHITE,
        strokeColor: Int? = null,
        f: () -> Unit
    ) = Button(this).apply {
        text = t
        isAllCaps = false
        textSize = 15f
        setTypeface(null, Typeface.BOLD)
        setTextColor(textColor)
        background = roundedBg(bgColor, 10, strokeColor, 1)
        minHeight = dp(46)
        minimumHeight = dp(46)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(8)
        }
        setOnClickListener { f() }
    }

    private fun edit(h: String, pw: Boolean) = EditText(this).apply {
        hint = h
        setHintTextColor(colSubText())
        setTextColor(colText())
        textSize = 15f
        background = roundedBg(colInputBg(), 10, colBorder(), 1)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        inputType = if (pw)
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_NUMBER
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(8)
        }
    }

    private fun textEdit(h: String) = EditText(this).apply {
        hint = h
        setHintTextColor(colSubText())
        setTextColor(colText())
        textSize = 15f
        background = roundedBg(colInputBg(), 10, colBorder(), 1)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(8)
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---------- Top Header Bar + Right Corner 3-Dot Menu ----------

    private fun buildTopBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(colHeaderBg())
            setPadding(dp(18), dp(12), dp(10), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "CamLock"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colText())
        })
        titleCol.addView(TextView(this).apply {
            text = if (Policy.isOwner(this@MainActivity)) "Device Owner Active • v9" else "Camera Security • v9"
            textSize = 12f
            setTextColor(colSubText())
        })
        bar.addView(titleCol)

        val menuBtn = TextView(this).apply {
            text = "\u22EE"
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colText())
            gravity = Gravity.CENTER
            contentDescription = "Menu"
            background = roundedBg(colInputBg(), 22, colBorder(), 1)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            setOnClickListener { showTopMenu(it) }
        }
        bar.addView(menuBtn)
        return bar
    }

    private fun showTopMenu(anchor: View) {
        val popup = PopupMenu(this, anchor, Gravity.END)
        val m = popup.menu
        val ready = Policy.hasPassword(this) &&
            (Policy.isOwner(this) || (Build.VERSION.SDK_INT < 29 && Policy.isAdmin(this)))

        // 1: Theme option
        val themeLabel = if (darkMode) "Theme: Dark (Badlein)" else "Theme: Light (Badlein)"
        m.add(0, 1, 0, themeLabel)

        // 2, 3, 4: Password bhool gaye, Fingerprint reset & Security question
        if (ready) {
            m.add(0, 2, 1, "Password bhool gaye? (Reset)")
            m.add(0, 3, 2, "Fingerprint se password reset")
            val qLabel = if (Policy.hasQuestion(this)) "Security question badlo" else "Security question set karo"
            m.add(0, 4, 3, qLabel)
        }

        if (!Policy.isOwner(this) && Build.VERSION.SDK_INT < 29 && Policy.isAdmin(this)) {
            m.add(0, 5, 4, "Device Owner setup guide")
        }

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> showThemeDialog()
                2 -> {
                    questionMode = false
                    resetMode = false
                    forgotMode = true
                    render()
                }
                3 -> {
                    bioAuth("Password reset karne ke liye fingerprint scan karein") {
                        forgotMode = false
                        questionMode = false
                        resetMode = true
                        render()
                    }
                }
                4 -> promptVerifyForQuestion()
                5 -> {
                    forgotMode = false
                    questionMode = false
                    showGuide = true
                    render()
                }
            }
            true
        }
        popup.show()
    }

    private fun showThemeDialog() {
        val options = arrayOf(
            "Light (Clean White)",
            "Dark (AMOLED Black)"
        )
        val current = if (Policy.isDark(this)) 1 else 0
        AlertDialog.Builder(this)
            .setTitle("Theme chunein")
            .setSingleChoiceItems(options, current) { dialog, which ->
                val wantDark = which == 1
                dialog.dismiss()
                if (wantDark != Policy.isDark(this)) {
                    Policy.setDark(this, wantDark)
                    recreate()
                }
            }
            .setNegativeButton("Band karo", null)
            .show()
    }

    private fun promptVerifyForQuestion() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
        }
        val pwInput = EditText(this).apply {
            hint = "Current password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        box.addView(pwInput)

        AlertDialog.Builder(this)
            .setTitle(if (Policy.hasQuestion(this)) "Security question badlo" else "Security question set karo")
            .setMessage("Aage badhne ke liye password daalein ya Fingerprint scan karein.")
            .setView(box)
            .setPositiveButton("Password verify") { _, _ ->
                if (Policy.check(this, pwInput.text.toString())) {
                    forgotMode = false
                    resetMode = false
                    questionMode = true
                    render()
                } else {
                    toast("Galat password")
                }
            }
            .setNeutralButton("Fingerprint") { _, _ ->
                bioAuth("Security question ke liye fingerprint scan karein") {
                    forgotMode = false
                    resetMode = false
                    questionMode = true
                    render()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- Fingerprint (sirf fingerprint, face nahi) ----------

    private fun fingerprintAuthenticator(bm: BiometricManager): Int {
        val strong = BiometricManager.Authenticators.BIOMETRIC_STRONG
        if (bm.canAuthenticate(strong) == BiometricManager.BIOMETRIC_SUCCESS) return strong

        val weak = BiometricManager.Authenticators.BIOMETRIC_WEAK
        val pm = packageManager
        val noFaceOrIris = !pm.hasSystemFeature(PackageManager.FEATURE_FACE) &&
            !pm.hasSystemFeature(PackageManager.FEATURE_IRIS)
        if (noFaceOrIris &&
            pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) &&
            bm.canAuthenticate(weak) == BiometricManager.BIOMETRIC_SUCCESS
        ) return weak
        return 0
    }

    private fun bioAuth(title: String, onOk: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 29) modernBioAuth(title, onOk)
        else legacyFingerprintAuth(title, onOk)
    }

    @Suppress("DEPRECATION")
    private fun legacyFingerprintAuth(title: String, onOk: () -> Unit) {
        val fm = getSystemService(FingerprintManager::class.java)
        if (fm == null || !fm.isHardwareDetected || !fm.hasEnrolledFingerprints()) {
            toast("Fingerprint available nahi hai ya phone ki Settings mein setup nahi hai")
            return
        }
        val cancel = CancellationSignal()
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("Fingerprint sensor par ungli rakho")
            .setNegativeButton("Cancel") { _, _ -> cancel.cancel() }
            .create()
        dialog.setOnCancelListener { cancel.cancel() }
        dialog.show()
        fm.authenticate(null, cancel, 0, object : FingerprintManager.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: FingerprintManager.AuthenticationResult?) {
                dialog.dismiss()
                onOk()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                dialog.dismiss()
                if (errorCode != FingerprintManager.FINGERPRINT_ERROR_CANCELED) {
                    toast(errString?.toString() ?: "Fingerprint error")
                }
            }

            override fun onAuthenticationFailed() {
                toast("Fingerprint match nahi hua, dobara try karo")
            }
        }, null)
    }

    private fun modernBioAuth(title: String, onOk: () -> Unit) {
        val bm = getSystemService(BiometricManager::class.java)
        var authenticators = 0
        if (Build.VERSION.SDK_INT >= 30) {
            authenticators = fingerprintAuthenticator(bm)
            if (authenticators == 0) {
                toast("Fingerprint available nahi hai ya phone ki Settings mein setup nahi hai")
                return
            }
        } else {
            @Suppress("DEPRECATION")
            if (bm.canAuthenticate() != BiometricManager.BIOMETRIC_SUCCESS) {
                toast("Fingerprint available nahi hai ya phone ki Settings mein setup nahi hai")
                return
            }
        }
        val exec = mainExecutor
        val builder = BiometricPrompt.Builder(this)
            .setTitle(title)
            .setNegativeButton("Cancel", exec) { _, _ -> }
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(authenticators)
        }
        builder.build().authenticate(
            CancellationSignal(), exec,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    onOk()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    toast(errString?.toString() ?: "Fingerprint error")
                }
            }
        )
    }

    private fun startSession(mins: Int) {
        if (!Policy.setCamera(this, true)) {
            toast("Camera ON nahi hua: " + Policy.lastLine(this))
            render()
            return
        }
        val durationMs = mins * 60_000L
        Policy.startCameraSession(this, durationMs)
        startForegroundService(
            Intent(this, CamService::class.java)
                .putExtra("durationMs", durationMs)
        )
        render()
    }

    // ---------- Security question ----------

    private val fixedQuestions = listOf(
        "Aapke bachpan ke sabse achhe dost ka naam?",
        "Aapke pehle school ka naam?",
        "Aapka pehla phone kaunsa tha?",
        "Aap kis sheher ya gaon mein paida hue?",
        "Aapke pehle pet ka naam?",
        "Aapka sabse pasandida khana kaunsa hai?",
        "Aapki sabse pasandida film ya serial kaunsi hai?"
    )

    private class QuestionForm(val spinner: Spinner, val custom: EditText, val answer: EditText)

    private fun addQuestionForm(parent: LinearLayout): QuestionForm {
        parent.addView(tv("Security question (password reset ke liye)", 15f, bold = true))
        parent.addView(tv("Aisa jawab rakho jo doosre guess na kar sakein.", 13f, color = colSubText()))
        val items = fixedQuestions + "Apna question likho (custom)"
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, items)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        val spinner = Spinner(this).apply {
            this.adapter = adapter
            background = roundedBg(colInputBg(), 10, colBorder(), 1)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }
        val custom = textEdit("Apna question yahan likho").apply {
            visibility = View.GONE
        }
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parentView: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                custom.visibility = if (pos == fixedQuestions.size) View.VISIBLE else View.GONE
            }

            override fun onNothingSelected(parentView: AdapterView<*>?) {}
        }
        val answer = textEdit("Jawab")
        parent.addView(spinner)
        parent.addView(custom)
        parent.addView(answer)
        return QuestionForm(spinner, custom, answer)
    }

    private fun readQuestionForm(f: QuestionForm): Pair<String, String>? {
        val isCustom = f.spinner.selectedItemPosition == fixedQuestions.size
        val q = if (isCustom) f.custom.text.toString().trim()
        else fixedQuestions[f.spinner.selectedItemPosition]
        val a = f.answer.text.toString().trim()
        if (q.length < 5) {
            toast("Question kam se kam 5 akshar ka likho")
            return null
        }
        if (a.length < 3) {
            toast("Jawab kam se kam 3 akshar ka rakho")
            return null
        }
        return Pair(q, a)
    }

    private fun passwordSetupScreen(title: String, withQuestion: Boolean) {
        val c = card()
        c.addView(tv(title, 17f, bold = true))
        val p1 = edit("Naya password", true)
        val p2 = edit("Password dobara", true)
        c.addView(p1)
        c.addView(p2)
        val form = if (withQuestion) {
            c.addView(tv("", 4f))
            addQuestionForm(c)
        } else null
        c.addView(btn("Password save karo") {
            val a = p1.text.toString()
            val b = p2.text.toString()
            if (a.length < 4) {
                toast("Kam se kam 4 akshar chahiye")
                return@btn
            }
            if (a != b) {
                toast("Dono password alag hain")
                return@btn
            }
            var qa: Pair<String, String>? = null
            if (form != null) {
                qa = readQuestionForm(form) ?: return@btn
            }
            Policy.setPassword(this, a)
            if (qa != null) Policy.setQuestion(this, qa.first, qa.second)
            resetMode = false
            toast("Password save ho gaya")
            render()
        })
        if (resetMode) {
            c.addView(btn("Wapas", colSecondaryBg(), colSecondaryText()) {
                resetMode = false
                render()
            })
        }
        root.addView(c)
    }

    private fun questionScreen() {
        val c = card()
        c.addView(tv("Security question set / badlo", 19f, bold = true))
        val form = addQuestionForm(c)
        c.addView(btn("Save karo") {
            val qa = readQuestionForm(form) ?: return@btn
            Policy.setQuestion(this, qa.first, qa.second)
            Policy.log(this, "Security question set/badla gaya")
            questionMode = false
            toast("Security question save ho gaya")
            render()
        })
        c.addView(btn("Wapas", colSecondaryBg(), colSecondaryText()) {
            questionMode = false
            render()
        })
        root.addView(c)
    }

    private fun forgotScreen() {
        val fpCard = card()
        fpCard.addView(tv("Password reset", 19f, bold = true))
        fpCard.addView(tv("Fingerprint ya security question, dono mein se kisi se reset kar sakte ho.", 13f, color = colSubText()))
        fpCard.addView(btn("Fingerprint se reset") {
            bioAuth("Password reset karne ke liye fingerprint scan karein") {
                forgotMode = false
                resetMode = true
                render()
            }
        })
        root.addView(fpCard)

        val qCard = card()
        if (Policy.hasQuestion(this)) {
            qCard.addView(tv("Security question se reset", 16f, bold = true))
            qCard.addView(tv(Policy.question(this), 16f))
            val ans = textEdit("Jawab")
            qCard.addView(ans)
            val left = Policy.answerLockLeftMs(this)
            if (left > 0L) {
                val lockTv = tv(
                    "Bahut galat jawab ho gaye. ${Policy.formatDuration(left)} baad dobara try karo.",
                    14f,
                    bold = true,
                    color = colDanger()
                )
                qCard.addView(lockTv)
                val ticker = object : Runnable {
                    override fun run() {
                        if (!forgotMode) return
                        val rem = Policy.peekLockLeftMs(this@MainActivity)
                        if (rem > 0L) {
                            lockTv.text = "Bahut galat jawab ho gaye. ${Policy.formatDuration(rem)} baad dobara try karo."
                            uiHandler.postDelayed(this, 1000L)
                        } else {
                            Policy.answerLockLeftMs(this@MainActivity)
                            render()
                        }
                    }
                }
                lockTickRunnable = ticker
                uiHandler.postDelayed(ticker, 1000L)
            }
            qCard.addView(btn("Jawab check karo") {
                val lockLeft = Policy.answerLockLeftMs(this)
                if (lockLeft > 0L) {
                    toast("${Policy.formatDuration(lockLeft)} baad try karo")
                    render()
                    return@btn
                }
                if (Policy.checkAnswer(this, ans.text.toString())) {
                    Policy.log(this, "Security question se reset")
                    forgotMode = false
                    resetMode = true
                    render()
                } else {
                    val newLock = Policy.answerLockLeftMs(this)
                    toast(
                        if (newLock > 0L) "Galat jawab. ${Policy.formatDuration(newLock)} baad try karo"
                        else "Galat jawab. ${Policy.answerTriesLeft(this)} koshish baaki"
                    )
                    render()
                }
            })
        } else {
            qCard.addView(tv("Security question abhi set nahi hai.", 15f, bold = true))
            qCard.addView(tv("Password yaad ho to upar 3-dot (\u22EE) menu se set kar lo.", 13f, color = colSubText()))
        }
        qCard.addView(btn("Wapas", colSecondaryBg(), colSecondaryText()) {
            forgotMode = false
            render()
        })
        root.addView(qCard)
    }

    // ---------- Setup guide ----------

    private fun copyText(text: String) {
        val cm = getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("cmd", text))
        toast("Copy ho gaya")
    }

    private fun cmd(parent: LinearLayout, text: String) {
        parent.addView(TextView(this).apply {
            this.text = text
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setTextColor(colText())
            background = roundedBg(colInputBg(), 8, colBorder(), 1)
            setTextIsSelectable(true)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
            }
        })
        parent.addView(btn("Copy", colSecondaryBg(), colSecondaryText()) { copyText(text) })
    }

    private fun openTermux() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.termux")))
        } catch (e: ActivityNotFoundException) {
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=com.termux")
                    )
                )
            } catch (e2: Exception) {
                toast("Play Store mein 'Termux' search karo")
            }
        }
    }

    private fun openDevOptions() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (e: Exception) {
            toast("Settings \u2192 About phone \u2192 Build number 7 baar tap karo")
        }
    }

    private fun guideScreen(optional: Boolean) {
        val c = card()
        if (optional) {
            c.addView(tv(
                "Device Owner setup (optional). Android 8/9 mein Device Admin se bhi camera lock chalta hai. " +
                "Device Owner banane par app uninstall nahi ho sakti aur lock zyada pakka rehta hai.",
                14f
            ))
            c.addView(btn("Guide band karo", colSecondaryBg(), colSecondaryText()) {
                showGuide = false
                render()
            })
        } else {
            c.addView(tv(
                "\u26A0 Setup poora nahi hua, isliye abhi Camera lock kaam NAHI karega. " +
                "Android 10 se 16 sab par CamLock ko Device Owner banana zaruri hai (ADB se, sirf ek baar).",
                15f,
                bold = true,
                color = colWarn()
            ))
        }
        c.addView(tv("Setup guide", 19f, bold = true))
        c.addView(tv("Setup poora hote hi ye guide apne aap hat jayega.", 13f, color = colSubText()))

        c.addView(tv("Step 1: Phone se saare accounts hatao", 16f, bold = true))
        c.addView(tv(
            "Settings \u2192 Accounts (ya Passwords & accounts) \u2192 har account (Google, Samsung, Mi, jo bhi ho) \u2192 Remove account.\n" +
            "Dual apps / Second space / Work profile / extra user ho to wo bhi hatao.\n" +
            "Device owner tabhi set hota hai jab phone mein koi account na ho. Setup ke baad accounts wapas jod sakte ho.",
            13f,
            color = colSubText()
        ))

        if (Build.VERSION.SDK_INT >= 30) {
            c.addView(tv("Step 2: Termux download karo", 16f, bold = true))
            c.addView(btn("Termux kholo (Play Store)", colSecondaryBg(), colSecondaryText()) { openTermux() })
            c.addView(tv("Play Store wala Termux na chale to F-Droid ya GitHub (termux/termux-app) se download karo.", 12f, color = colSubText()))

            c.addView(tv("Step 3: Wireless debugging ON karo", 16f, bold = true))
            c.addView(tv("Settings \u2192 About phone \u2192 Build number 7 baar tap. Phir Developer options \u2192 Wireless debugging ON. Wi-Fi se connected rehna zaroori hai.", 13f, color = colSubText()))
            c.addView(btn("Developer options kholo", colSecondaryBg(), colSecondaryText()) { openDevOptions() })

            c.addView(tv("Step 4: Termux mein ADB tool install karo", 16f, bold = true))
            cmd(c, "pkg update -y && pkg install -y android-tools")

            c.addView(tv("Step 5: Pair karo", 16f, bold = true))
            c.addView(tv("Wireless debugging \u2192 \"Pair device with pairing code\" dabao. Termux ko split-screen ya popup mein khol kar chalao:", 13f, color = colSubText()))
            cmd(c, "adb pair localhost:PAIR_PORT")

            c.addView(tv("Step 6: Connect karo", 16f, bold = true))
            c.addView(tv("Wireless debugging ki main screen par \"IP address & Port\" wale port se connect karo:", 13f, color = colSubText()))
            cmd(c, "adb connect localhost:CONNECT_PORT")

            c.addView(tv("Step 7: CamLock ko Device Owner banao", 16f, bold = true))
            cmd(c, "adb shell dpm set-device-owner $packageName/.AdminReceiver")
        } else {
            c.addView(tv("Step 2: PC se ADB chalao (Android 10 ya usse purana)", 16f, bold = true))
            c.addView(tv(
                "Android 10 ya usse purane mein Wireless debugging nahi hota. USB debugging ON karke PC se chalao:",
                13f,
                color = colSubText()
            ))
            c.addView(btn("Developer options kholo", colSecondaryBg(), colSecondaryText()) { openDevOptions() })
            cmd(c, "adb shell dpm set-device-owner $packageName/.AdminReceiver")
        }

        c.addView(tv("Aakhri step: Setup verify karo", 16f, bold = true))
        c.addView(btn("Setup check karo") {
            val isNowOwner = Policy.isOwner(this)
            if (isNowOwner) Policy.releaseTimeLock(this)
            toast(if (isNowOwner) "Setup poora ho gaya" else "Abhi setup poora nahi hua")
            render()
        })

        c.addView(tv("Agar error aaye:", 15f, bold = true))
        c.addView(tv(
            "\u2022 \"already some accounts\" \u2192 koi account bacha hai, hatao.\n" +
            "\u2022 \"already several users\" \u2192 second space / dual apps / work profile hatao.\n" +
            "\u2022 Xiaomi/Redmi/Poco par \"MANAGE_DEVICE_ADMINS\" aaye to \"USB debugging (Security settings)\" ON karo.\n" +
            "\u2022 \"adb: command not found\" \u2192 Step 4 dobara chalao.",
            12f,
            color = colSubText()
        ))
        root.addView(c)
    }

    // ---------- Main Render ----------

    private fun render() {
        stopLockTicker()
        darkMode = Policy.isDark(this)
        applySystemBars()

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colBg())
        }

        // Fixed clean Top Header Bar with 3-dot menu on right corner
        outer.addView(buildTopBar())

        // Hairline divider under header
        outer.addView(View(this).apply {
            setBackgroundColor(colBorder())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)
            )
        })

        val sv = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }
        sv.addView(root)
        outer.addView(sv)

        setContentView(outer)
        buildScreen()
    }

    private fun buildScreen() {
        val owner = Policy.isOwner(this)
        val adminEnough = Build.VERSION.SDK_INT < 29

        // 1) Setup guide: Android 10+ par zaruri, Android 8/9 par sirf optional
        if (!owner && (!adminEnough || showGuide)) {
            guideScreen(optional = adminEnough)
            return
        }

        // 1b) Android 8/9: Device Admin permission
        if (!Policy.isAdmin(this)) {
            val c = card()
            c.addView(tv("Camera lock karne ke liye Device Admin permission chahiye.", 15f, bold = true))
            c.addView(btn("Device Admin Activate Karo") {
                val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, Policy.admin(this@MainActivity))
                    putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Camera lock/unlock karne ke liye zaruri hai")
                }
                startActivity(intent)
            })
            c.addView(btn("Device Owner setup guide (optional)", colSecondaryBg(), colSecondaryText()) {
                showGuide = true
                render()
            })
            root.addView(c)
            return
        }

        // 2) Password setup / reset / forgot / security question screens
        if (resetMode) {
            passwordSetupScreen("Verify ho gaya. Naya password set karo.", false)
            return
        }
        if (!Policy.hasPassword(this)) {
            Policy.setCamera(this, false)
            passwordSetupScreen("Pehle CamLock password banayein (kam se kam 4 akshar).", true)
            return
        }
        if (forgotMode) {
            forgotScreen()
            return
        }
        if (questionMode) {
            questionScreen()
            return
        }

        // 3) Main screen — Clean, Optimized Card Layout
        val on = Policy.isOn(this)

        // Card 1: Status + Live Timers
        val statusCard = card()
        statusCard.addView(tv(
            if (on) "Camera: ON (Khula hai)" else "Camera: OFF (Blocked)",
            20f,
            bold = true,
            color = if (on) colWarn() else colSafe()
        ))

        val camLeft = if (on) Policy.cameraSessionLeftMs(this) else 0L
        val camTimerTv = if (on && camLeft > 0L) {
            tv(
                "Auto OFF timer: ${Policy.formatDuration(camLeft)} baaki",
                15f,
                bold = true,
                color = colText()
            ).also { statusCard.addView(it) }
        } else null

        val activeLock = Policy.peekLockLeftMs(this)
        val lockTv = if (activeLock > 0L) {
            tv(
                "Security Lockout: ${Policy.formatDuration(activeLock)} baaki",
                14f,
                bold = true,
                color = colDanger()
            ).also { statusCard.addView(it) }
        } else null

        statusCard.addView(tv(
            "Internal monotonic timer \u2022 Power off par auto-lock \u2022 Date/Time free",
            12f,
            color = colSubText()
        ))

        if (!Policy.hasQuestion(this)) {
            statusCard.addView(tv(
                "Tip: Security question set nahi hai — upar 3-dot (\u22EE) menu se set kar lein.",
                12f,
                color = colWarn()
            ))
        }
        root.addView(statusCard)

        if (camTimerTv != null || lockTv != null) {
            val mainTicker = object : Runnable {
                override fun run() {
                    var keepRunning = false
                    if (camTimerTv != null) {
                        val remCam = Policy.cameraSessionLeftMs(this@MainActivity)
                        if (remCam > 0L && Policy.isOn(this@MainActivity)) {
                            camTimerTv.text = "Auto OFF timer: ${Policy.formatDuration(remCam)} baaki"
                            keepRunning = true
                        } else {
                            render()
                            return
                        }
                    }
                    if (lockTv != null) {
                        val remLock = Policy.peekLockLeftMs(this@MainActivity)
                        if (remLock > 0L) {
                            lockTv.text = "Security Lockout: ${Policy.formatDuration(remLock)} baaki"
                            keepRunning = true
                        } else {
                            Policy.answerLockLeftMs(this@MainActivity)
                            render()
                            return
                        }
                    }
                    if (keepRunning) {
                        uiHandler.postDelayed(this, 1000L)
                    }
                }
            }
            lockTickRunnable = mainTicker
            uiHandler.postDelayed(mainTicker, 1000L)
        }

        // Card 2: Camera Controls
        val ctrlCard = card()
        ctrlCard.addView(tv("Camera Control", 16f, bold = true))

        val pw = edit("Password", true)
        val mins = edit("Kitne minute kholna hai (1 se 240)", false)
        mins.setText("5")
        ctrlCard.addView(pw)
        ctrlCard.addView(mins)

        // Quick preset minute chips (1-tap selection)
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }
        val presets = listOf(2, 5, 15, 30)
        presets.forEachIndexed { idx, mVal ->
            val chip = TextView(this).apply {
                text = "${mVal}m"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(colSecondaryText())
                gravity = Gravity.CENTER
                background = roundedBg(colSecondaryBg(), 8, colBorder(), 1)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < presets.size - 1) rightMargin = dp(6)
                }
                setOnClickListener { mins.setText(mVal.toString()) }
            }
            chipRow.addView(chip)
        }
        ctrlCard.addView(chipRow)

        fun minutes() = (mins.text.toString().toIntOrNull() ?: 5).coerceIn(1, 240)

        ctrlCard.addView(btn("Camera ON karo (Password)", colPrimary(), Color.WHITE) {
            if (!Policy.check(this, pw.text.toString())) {
                toast("Galat password")
                return@btn
            }
            pw.setText("")
            startSession(minutes())
        })

        ctrlCard.addView(btn("Camera ON karo (Fingerprint)", colSecondaryBg(), colSecondaryText()) {
            val m = minutes()
            bioAuth("Camera kholne ke liye fingerprint scan karein") { startSession(m) }
        })

        ctrlCard.addView(
            btn(
                "Camera Abhi OFF karo",
                if (on) colDanger() else colInputBg(),
                if (on) Color.WHITE else colText(),
                if (on) null else colBorder()
            ) {
                Policy.clearCameraSession(this)
                Policy.setCamera(this, false)
                stopService(Intent(this, CamService::class.java))
                render()
            }
        )
        root.addView(ctrlCard)

        // Card 3: Activity History
        val histCard = card()
        val histHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        histHeader.addView(tv("Activity History", 16f, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        histHeader.addView(TextView(this).apply {
            text = "Clear"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colDanger())
            background = roundedBg(colInputBg(), 8, colBorder(), 1)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                Policy.clearLog(this@MainActivity)
                toast("History clear ho gayi")
                render()
            }
        })
        histCard.addView(histHeader)
        histCard.addView(tv(
            Policy.logText(this).ifBlank { "Abhi koi history nahi hai" },
            12.5f,
            color = colSubText()
        ).apply {
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(8), 0, dp(2))
        })
        root.addView(histCard)
    }
}
