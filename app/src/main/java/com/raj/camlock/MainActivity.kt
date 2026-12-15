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
    private var showGuide = false
    private var forgotMode = false
    private var questionMode = false

    private val uiHandler = Handler(Looper.getMainLooper())
    private var lockTickRunnable: Runnable? = null

    private var darkMode = false

    private fun s(en: String, hi: String): String = Lang.t(this, en, hi)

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

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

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
            text = if (Policy.isOwner(this@MainActivity)) {
                s("Device Owner Active \u2022 v9", "डिवाइस ओनर सक्रिय \u2022 v9")
            } else {
                s("Camera Security \u2022 v9", "कैमरा सुरक्षा \u2022 v9")
            }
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
            contentDescription = s("Menu", "मेनू")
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

        // 1: Theme (clean label, no "(Badlein)")
        val themeLabel = if (darkMode) {
            s("Theme: Dark", "थीम: डार्क")
        } else {
            s("Theme: Light", "थीम: लाइट")
        }
        m.add(0, 1, 0, themeLabel)

        // 2: Language option (English / Hindi)
        val langLabel = s("Language: English", "भाषा: हिन्दी")
        m.add(0, 2, 1, langLabel)

        // 3, 4, 5: Forgot password, Fingerprint reset & Security question
        if (ready) {
            m.add(0, 3, 2, s("Forgot Password?", "पासवर्ड भूल गए?"))
            m.add(0, 4, 3, s("Reset Password with Fingerprint", "फिंगरप्रिंट से पासवर्ड रीसेट करें"))
            val qLabel = if (Policy.hasQuestion(this)) {
                s("Change Security Question", "सुरक्षा प्रश्न बदलें")
            } else {
                s("Set Security Question", "सुरक्षा प्रश्न सेट करें")
            }
            m.add(0, 5, 4, qLabel)
        }

        if (!Policy.isOwner(this) && Build.VERSION.SDK_INT < 29 && Policy.isAdmin(this)) {
            m.add(0, 6, 5, s("Device Owner Setup Guide", "डिवाइस ओनर सेटअप गाइड"))
        }

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> showThemeDialog()
                2 -> showLanguageDialog()
                3 -> {
                    questionMode = false
                    resetMode = false
                    forgotMode = true
                    render()
                }
                4 -> {
                    bioAuth(s("Scan fingerprint to reset password", "पासवर्ड रीसेट करने के लिए फिंगरप्रिंट स्कैन करें")) {
                        forgotMode = false
                        questionMode = false
                        resetMode = true
                        render()
                    }
                }
                5 -> promptVerifyForQuestion()
                6 -> {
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
            s("Light", "लाइट"),
            s("Dark", "डार्क")
        )
        val current = if (Policy.isDark(this)) 1 else 0
        AlertDialog.Builder(this)
            .setTitle(s("Select Theme", "थीम चुनें"))
            .setSingleChoiceItems(options, current) { dialog, which ->
                val wantDark = which == 1
                dialog.dismiss()
                if (wantDark != Policy.isDark(this)) {
                    Policy.setDark(this, wantDark)
                    recreate()
                }
            }
            .setNegativeButton(s("Cancel", "रद्द करें"), null)
            .show()
    }

    private fun showLanguageDialog() {
        val options = arrayOf("English", "हिन्दी")
        val current = if (Lang.isHindi(this)) 1 else 0
        AlertDialog.Builder(this)
            .setTitle(s("Select Language", "भाषा चुनें"))
            .setSingleChoiceItems(options, current) { dialog, which ->
                val newLang = if (which == 1) Lang.HI else Lang.EN
                dialog.dismiss()
                if (newLang != Policy.lang(this)) {
                    Policy.setLang(this, newLang)
                    render()
                }
            }
            .setNegativeButton(s("Cancel", "रद्द करें"), null)
            .show()
    }

    private fun promptVerifyForQuestion() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
        }
        val pwInput = EditText(this).apply {
            hint = s("Current password", "वर्तमान पासवर्ड")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        box.addView(pwInput)

        AlertDialog.Builder(this)
            .setTitle(
                if (Policy.hasQuestion(this)) s("Change Security Question", "सुरक्षा प्रश्न बदलें")
                else s("Set Security Question", "सुरक्षा प्रश्न सेट करें")
            )
            .setMessage(
                s(
                    "Enter your password or scan your fingerprint to continue.",
                    "आगे बढ़ने के लिए अपना पासवर्ड दर्ज करें या फिंगरप्रिंट स्कैन करें।"
                )
            )
            .setView(box)
            .setPositiveButton(s("Verify Password", "पासवर्ड सत्यापित करें")) { _, _ ->
                if (Policy.check(this, pwInput.text.toString())) {
                    forgotMode = false
                    resetMode = false
                    questionMode = true
                    render()
                } else {
                    toast(s("Incorrect password", "गलत पासवर्ड"))
                }
            }
            .setNeutralButton(s("Fingerprint", "फिंगरप्रिंट")) { _, _ ->
                bioAuth(s("Scan fingerprint to manage security question", "सुरक्षा प्रश्न के लिए फिंगरप्रिंट स्कैन करें")) {
                    forgotMode = false
                    resetMode = false
                    questionMode = true
                    render()
                }
            }
            .setNegativeButton(s("Cancel", "रद्द करें"), null)
            .show()
    }

    // ---------- Fingerprint (fingerprint only, not face) ----------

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
            toast(
                s(
                    "Fingerprint is not available or not set up in device Settings",
                    "फिंगरप्रिंट उपलब्ध नहीं है या फोन की सेटिंग्स में सेट नहीं है"
                )
            )
            return
        }
        val cancel = CancellationSignal()
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(s("Place your finger on the fingerprint sensor", "फिंगरप्रिंट सेंसर पर अपनी उंगली रखें"))
            .setNegativeButton(s("Cancel", "रद्द करें")) { _, _ -> cancel.cancel() }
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
                    toast(errString?.toString() ?: s("Fingerprint error", "फिंगरप्रिंट त्रुटि"))
                }
            }

            override fun onAuthenticationFailed() {
                toast(s("Fingerprint did not match, try again", "फिंगरप्रिंट मेल नहीं खाया, पुनः प्रयास करें"))
            }
        }, null)
    }

    private fun modernBioAuth(title: String, onOk: () -> Unit) {
        val bm = getSystemService(BiometricManager::class.java)
        var authenticators = 0
        if (Build.VERSION.SDK_INT >= 30) {
            authenticators = fingerprintAuthenticator(bm)
            if (authenticators == 0) {
                toast(
                    s(
                        "Fingerprint is not available or not set up in device Settings",
                        "फिंगरप्रिंट उपलब्ध नहीं है या फोन की सेटिंग्स में सेट नहीं है"
                    )
                )
                return
            }
        } else {
            @Suppress("DEPRECATION")
            if (bm.canAuthenticate() != BiometricManager.BIOMETRIC_SUCCESS) {
                toast(
                    s(
                        "Fingerprint is not available or not set up in device Settings",
                        "फिंगरप्रिंट उपलब्ध नहीं है या फोन की सेटिंग्स में सेट नहीं है"
                    )
                )
                return
            }
        }
        val exec = mainExecutor
        val builder = BiometricPrompt.Builder(this)
            .setTitle(title)
            .setNegativeButton(s("Cancel", "रद्द करें"), exec) { _, _ -> }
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
                    toast(errString?.toString() ?: s("Fingerprint error", "फिंगरप्रिंट त्रुटि"))
                }
            }
        )
    }

    private fun startSession(mins: Int) {
        if (!Policy.setCamera(this, true)) {
            toast(
                s("Failed to turn ON camera: ", "कैमरा चालू नहीं हो सका: ") + Policy.lastLine(this)
            )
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

    private class QuestionForm(
        val spinner: Spinner,
        val custom: EditText,
        val answer: EditText,
        val fixedList: List<String>
    )

    private fun addQuestionForm(parent: LinearLayout): QuestionForm {
        parent.addView(tv(s("Security Question (for password recovery)", "सुरक्षा प्रश्न (पासवर्ड रीसेट के लिए)"), 15f, bold = true))
        parent.addView(
            tv(
                s("Choose an answer that others cannot easily guess.", "ऐसा उत्तर चुनें जिसका अनुमान अन्य लोग न लगा सकें।"),
                13f,
                color = colSubText()
            )
        )
        val fixed = Lang.fixedQuestions(this)
        val items = fixed + s("Write your own question (custom)", "अपना प्रश्न लिखें (कस्टम)")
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
        val custom = textEdit(s("Enter your custom question", "अपना प्रश्न यहाँ लिखें")).apply {
            visibility = View.GONE
        }
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parentView: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                custom.visibility = if (pos == fixed.size) View.VISIBLE else View.GONE
            }

            override fun onNothingSelected(parentView: AdapterView<*>?) {}
        }
        val answer = textEdit(s("Answer", "उत्तर"))
        parent.addView(spinner)
        parent.addView(custom)
        parent.addView(answer)
        return QuestionForm(spinner, custom, answer, fixed)
    }

    private fun readQuestionForm(f: QuestionForm): Pair<String, String>? {
        val isCustom = f.spinner.selectedItemPosition == f.fixedList.size
        val q = if (isCustom) f.custom.text.toString().trim()
        else f.fixedList[f.spinner.selectedItemPosition]
        val a = f.answer.text.toString().trim()
        if (q.length < 5) {
            toast(s("Question must be at least 5 characters long", "प्रश्न कम से कम 5 अक्षरों का होना चाहिए"))
            return null
        }
        if (a.length < 3) {
            toast(s("Answer must be at least 3 characters long", "उत्तर कम से कम 3 अक्षरों का होना चाहिए"))
            return null
        }
        return Pair(q, a)
    }

    private fun passwordSetupScreen(title: String, withQuestion: Boolean) {
        val c = card()
        c.addView(tv(title, 17f, bold = true))
        val p1 = edit(s("New password", "नया पासवर्ड"), true)
        val p2 = edit(s("Confirm password", "पासवर्ड की पुष्टि करें"), true)
        c.addView(p1)
        c.addView(p2)
        val form = if (withQuestion) {
            c.addView(tv("", 4f))
            addQuestionForm(c)
        } else null
        c.addView(btn(s("Save Password", "पासवर्ड सहेजें")) {
            val a = p1.text.toString()
            val b = p2.text.toString()
            if (a.length < 4) {
                toast(s("Password must be at least 4 characters long", "पासवर्ड कम से कम 4 अक्षरों का होना चाहिए"))
                return@btn
            }
            if (a != b) {
                toast(s("Passwords do not match", "दोनों पासवर्ड मेल नहीं खाते"))
                return@btn
            }
            var qa: Pair<String, String>? = null
            if (form != null) {
                qa = readQuestionForm(form) ?: return@btn
            }
            Policy.setPassword(this, a)
            if (qa != null) Policy.setQuestion(this, qa.first, qa.second)
            resetMode = false
            toast(s("Password saved", "पासवर्ड सहेजा गया"))
            render()
        })
        if (resetMode) {
            c.addView(btn(s("Back", "वापस"), colSecondaryBg(), colSecondaryText()) {
                resetMode = false
                render()
            })
        }
        root.addView(c)
    }

    private fun questionScreen() {
        val c = card()
        c.addView(tv(s("Security Question", "सुरक्षा प्रश्न"), 19f, bold = true))
        val form = addQuestionForm(c)
        c.addView(btn(s("Save", "सहेजें")) {
            val qa = readQuestionForm(form) ?: return@btn
            Policy.setQuestion(this, qa.first, qa.second)
            Policy.log(this, s("Security question updated", "सुरक्षा प्रश्न अपडेट किया गया"))
            questionMode = false
            toast(s("Security question saved", "सुरक्षा प्रश्न सहेजा गया"))
            render()
        })
        c.addView(btn(s("Back", "वापस"), colSecondaryBg(), colSecondaryText()) {
            questionMode = false
            render()
        })
        root.addView(c)
    }

    private fun forgotScreen() {
        val fpCard = card()
        fpCard.addView(tv(s("Reset Password", "पासवर्ड रीसेट करें"), 19f, bold = true))
        fpCard.addView(
            tv(
                s(
                    "You can reset your password using your fingerprint or security question.",
                    "आप फिंगरप्रिंट या सुरक्षा प्रश्न से अपना पासवर्ड रीसेट कर सकते हैं।"
                ),
                13f,
                color = colSubText()
            )
        )
        fpCard.addView(btn(s("Reset with Fingerprint", "फिंगरप्रिंट से रीसेट करें")) {
            bioAuth(s("Scan fingerprint to reset password", "पासवर्ड रीसेट करने के लिए फिंगरप्रिंट स्कैन करें")) {
                forgotMode = false
                resetMode = true
                render()
            }
        })
        root.addView(fpCard)

        val qCard = card()
        if (Policy.hasQuestion(this)) {
            qCard.addView(tv(s("Reset with Security Question", "सुरक्षा प्रश्न से रीसेट करें"), 16f, bold = true))
            qCard.addView(tv(Policy.question(this), 16f))
            val ans = textEdit(s("Answer", "उत्तर"))
            qCard.addView(ans)
            val left = Policy.answerLockLeftMs(this)
            if (left > 0L) {
                val initDur = Lang.formatDuration(this, left)
                val lockTv = tv(
                    s(
                        "Too many incorrect answers. Try again in $initDur.",
                        "अधिक गलत उत्तर हो गए। कृपया $initDur बाद पुनः प्रयास करें।"
                    ),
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
                            val d = Lang.formatDuration(this@MainActivity, rem)
                            lockTv.text = s(
                                "Too many incorrect answers. Try again in $d.",
                                "अधिक गलत उत्तर हो गए। कृपया $d बाद पुनः प्रयास करें।"
                            )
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
            qCard.addView(btn(s("Verify Answer", "उत्तर जांचें")) {
                val lockLeft = Policy.answerLockLeftMs(this)
                if (lockLeft > 0L) {
                    val d = Lang.formatDuration(this, lockLeft)
                    toast(s("Try again in $d", "$d बाद पुनः प्रयास करें"))
                    render()
                    return@btn
                }
                if (Policy.checkAnswer(this, ans.text.toString())) {
                    Policy.log(this, s("Password reset via security question", "सुरक्षा प्रश्न से पासवर्ड रीसेट"))
                    forgotMode = false
                    resetMode = true
                    render()
                } else {
                    val newLock = Policy.answerLockLeftMs(this)
                    if (newLock > 0L) {
                        val d = Lang.formatDuration(this, newLock)
                        toast(s("Incorrect answer. Try again in $d", "गलत उत्तर। $d बाद पुनः प्रयास करें"))
                    } else {
                        val tries = Policy.answerTriesLeft(this)
                        toast(s("Incorrect answer. $tries attempts left", "गलत उत्तर। $tries प्रयास शेष"))
                    }
                    render()
                }
            })
        } else {
            qCard.addView(tv(s("Security question is not set.", "सुरक्षा प्रश्न अभी सेट नहीं है।"), 15f, bold = true))
            qCard.addView(
                tv(
                    s(
                        "If you remember your password, set it from the top-right (\u22EE) menu.",
                        "यदि आपको पासवर्ड याद है, तो ऊपर दाईं ओर (\u22EE) मेनू से सेट करें।"
                    ),
                    13f,
                    color = colSubText()
                )
            )
        }
        qCard.addView(btn(s("Back", "वापस"), colSecondaryBg(), colSecondaryText()) {
            forgotMode = false
            render()
        })
        root.addView(qCard)
    }

    // ---------- Setup guide ----------

    private fun copyText(text: String) {
        val cm = getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("cmd", text))
        toast(s("Copied to clipboard", "क्लिपबोर्ड पर कॉपी हो गया"))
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
        parent.addView(btn(s("Copy", "कॉपी करें"), colSecondaryBg(), colSecondaryText()) { copyText(text) })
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
                toast(s("Search for 'Termux' on Play Store", "प्ले स्टोर में 'Termux' खोजें"))
            }
        }
    }

    private fun openDevOptions() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (e: Exception) {
            toast(
                s(
                    "Go to Settings \u2192 About phone \u2192 tap Build number 7 times",
                    "सेटिंग्स \u2192 अबाउट फोन \u2192 बिल्ड नंबर पर 7 बार टैप करें"
                )
            )
        }
    }

    private fun guideScreen(optional: Boolean) {
        val c = card()
        if (optional) {
            c.addView(
                tv(
                    s(
                        "Device Owner setup (optional). On Android 8/9, Device Admin is sufficient. Setting Device Owner prevents uninstallation and provides stronger lock protection.",
                        "डिवाइस ओनर सेटअप (वैकल्पिक)। Android 8/9 में डिवाइस एडमिन पर्याप्त है। डिवाइस ओनर सेट करने से ऐप अनइंस्टॉल नहीं होगा और सुरक्षा अधिक मजबूत होगी।"
                    ),
                    14f
                )
            )
            c.addView(btn(s("Close Guide", "गाइड बंद करें"), colSecondaryBg(), colSecondaryText()) {
                showGuide = false
                render()
            })
        } else {
            c.addView(
                tv(
                    s(
                        "\u26A0 Setup is incomplete. Camera lock will not work until CamLock is set as Device Owner (one-time ADB setup required on Android 10–16).",
                        "\u26A0 सेटअप अधूरा है। Android 10–16 पर कैमरा लॉक काम करने के लिए CamLock को एक बार ADB से डिवाइस ओनर बनाना आवश्यक है।"
                    ),
                    15f,
                    bold = true,
                    color = colWarn()
                )
            )
        }
        c.addView(tv(s("Setup Guide", "सेटअप गाइड"), 19f, bold = true))
        c.addView(
            tv(
                s("This guide disappears automatically once setup is complete.", "सेटअप पूरा होते ही यह गाइड अपने आप हट जाएगी।"),
                13f,
                color = colSubText()
            )
        )

        c.addView(tv(s("Step 1: Remove all accounts from the device", "चरण 1: फोन से सभी खाते हटाएं"), 16f, bold = true))
        c.addView(
            tv(
                s(
                    "Go to Settings \u2192 Accounts and remove every account temporarily. Also remove any Dual Apps, Second Space, or Work Profile. You can sign back in after setup.",
                    "सेटिंग्स \u2192 खाते में जाकर सभी खाते अस्थायी रूप से हटा दें। साथ ही डुअल ऐप्स, सेकंड स्पेस या वर्क प्रोफाइल भी हटा दें। सेटअप के बाद आप फिर से लॉगिन कर सकते हैं।"
                ),
                13f,
                color = colSubText()
            )
        )

        if (Build.VERSION.SDK_INT >= 30) {
            c.addView(tv(s("Step 2: Install Termux", "चरण 2: Termux इंस्टॉल करें"), 16f, bold = true))
            c.addView(btn(s("Open Termux (Play Store)", "Termux खोलें (प्ले स्टोर)"), colSecondaryBg(), colSecondaryText()) { openTermux() })
            c.addView(
                tv(
                    s(
                        "If Play Store Termux does not work, download it from F-Droid or GitHub (termux/termux-app).",
                        "यदि प्ले स्टोर वाला Termux काम न करे, तो इसे F-Droid या GitHub (termux/termux-app) से डाउनलोड करें।"
                    ),
                    12f,
                    color = colSubText()
                )
            )

            c.addView(tv(s("Step 3: Enable Wireless Debugging", "चरण 3: वायरलेस डिबगिंग चालू करें"), 16f, bold = true))
            c.addView(
                tv(
                    s(
                        "Settings \u2192 About phone \u2192 tap Build number 7 times. Then open Developer options \u2192 enable Wireless debugging (Wi-Fi required).",
                        "सेटिंग्स \u2192 अबाउट फोन \u2192 बिल्ड नंबर पर 7 बार टैप करें। फिर डेवलपर विकल्प में जाकर वायरलेस डिबगिंग चालू करें (वाई-फाई आवश्यक है)।"
                    ),
                    13f,
                    color = colSubText()
                )
            )
            c.addView(btn(s("Open Developer Options", "डेवलपर विकल्प खोलें"), colSecondaryBg(), colSecondaryText()) { openDevOptions() })

            c.addView(tv(s("Step 4: Install ADB tools in Termux", "चरण 4: Termux में ADB टूल इंस्टॉल करें"), 16f, bold = true))
            cmd(c, "pkg update -y && pkg install -y android-tools")

            c.addView(tv(s("Step 5: Pair device", "चरण 5: डिवाइस पेयर करें"), 16f, bold = true))
            c.addView(
                tv(
                    s(
                        "Tap 'Pair device with pairing code' in Wireless debugging. Open Termux in split-screen and run:",
                        "वायरलेस डिबगिंग में 'Pair device with pairing code' पर टैप करें। स्प्लिट-स्क्रीन में Termux खोलकर यह चलाएं:"
                    ),
                    13f,
                    color = colSubText()
                )
            )
            cmd(c, "adb pair localhost:PAIR_PORT")

            c.addView(tv(s("Step 6: Connect ADB", "चरण 6: ADB कनेक्ट करें"), 16f, bold = true))
            c.addView(
                tv(
                    s(
                        "Connect using the port shown under 'IP address & Port' on the main Wireless debugging screen:",
                        "वायरलेस डिबगिंग की मुख्य स्क्रीन पर 'IP address & Port' में दिखने वाले पोर्ट से कनेक्ट करें:"
                    ),
                    13f,
                    color = colSubText()
                )
            )
            cmd(c, "adb connect localhost:CONNECT_PORT")

            c.addView(tv(s("Step 7: Set CamLock as Device Owner", "चरण 7: CamLock को डिवाइस ओनर बनाएं"), 16f, bold = true))
            cmd(c, "adb shell dpm set-device-owner $packageName/.AdminReceiver")
        } else {
            c.addView(tv(s("Step 2: Run ADB from PC (Android 10 or older)", "चरण 2: पीसी से ADB चलाएं (Android 10 या पुराना)"), 16f, bold = true))
            c.addView(
                tv(
                    s(
                        "Enable USB debugging in Developer options, connect your phone to a PC, and run:",
                        "डेवलपर विकल्प में USB डिबगिंग चालू करें, फोन को पीसी से जोड़ें और यह कमांड चलाएं:"
                    ),
                    13f,
                    color = colSubText()
                )
            )
            c.addView(btn(s("Open Developer Options", "डेवलपर विकल्प खोलें"), colSecondaryBg(), colSecondaryText()) { openDevOptions() })
            cmd(c, "adb shell dpm set-device-owner $packageName/.AdminReceiver")
        }

        c.addView(tv(s("Final step: Verify setup", "अंतिम चरण: सेटअप सत्यापित करें"), 16f, bold = true))
        c.addView(btn(s("Verify Setup", "सेटअप जांचें")) {
            val isNowOwner = Policy.isOwner(this)
            if (isNowOwner) Policy.releaseTimeLock(this)
            toast(
                if (isNowOwner) s("Setup completed successfully", "सेटअप सफलतापूर्वक पूरा हो गया")
                else s("Setup is not complete yet", "सेटअप अभी पूरा नहीं हुआ है")
            )
            render()
        })

        c.addView(tv(s("Troubleshooting:", "समस्या निवारण:"), 15f, bold = true))
        c.addView(
            tv(
                s(
                    "\u2022 \"already some accounts\" \u2192 Remove all remaining accounts.\n" +
                    "\u2022 \"already several users\" \u2192 Remove Second Space, Dual Apps, or Work Profile.\n" +
                    "\u2022 \"MANAGE_DEVICE_ADMINS\" on Xiaomi/Redmi/Poco \u2192 Enable 'USB debugging (Security settings)'.\n" +
                    "\u2022 \"adb: command not found\" \u2192 Re-run Step 4.",
                    "\u2022 \"already some accounts\" \u2192 बचे हुए सभी खाते हटाएं।\n" +
                    "\u2022 \"already several users\" \u2192 सेकंड स्पेस, डुअल ऐप्स या वर्क प्रोफाइल हटाएं।\n" +
                    "\u2022 Xiaomi/Redmi/Poco पर \"MANAGE_DEVICE_ADMINS\" \u2192 'USB debugging (Security settings)' चालू करें।\n" +
                    "\u2022 \"adb: command not found\" \u2192 चरण 4 फिर से चलाएं।"
                ),
                12f,
                color = colSubText()
            )
        )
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

        outer.addView(buildTopBar())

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

        // 1) Setup guide
        if (!owner && (!adminEnough || showGuide)) {
            guideScreen(optional = adminEnough)
            return
        }

        // 1b) Android 8/9: Device Admin permission
        if (!Policy.isAdmin(this)) {
            val c = card()
            c.addView(
                tv(
                    s("Device Admin permission is required to lock the camera.", "कैमरा लॉक करने के लिए डिवाइस एडमिन अनुमति आवश्यक है।"),
                    15f,
                    bold = true
                )
            )
            c.addView(btn(s("Activate Device Admin", "डिवाइस एडमिन सक्रिय करें")) {
                val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, Policy.admin(this@MainActivity))
                    putExtra(
                        DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        s("Required to lock and unlock the camera", "कैमरा लॉक और अनलॉक करने के लिए आवश्यक")
                    )
                }
                startActivity(intent)
            })
            c.addView(btn(s("Device Owner Setup Guide (Optional)", "डिवाइस ओनर सेटअप गाइड (वैकल्पिक)"), colSecondaryBg(), colSecondaryText()) {
                showGuide = true
                render()
            })
            root.addView(c)
            return
        }

        // 2) Password setup / reset / forgot / security question screens
        if (resetMode) {
            passwordSetupScreen(s("Verified. Set a new password.", "सत्यापित। नया पासवर्ड सेट करें।"), false)
            return
        }
        if (!Policy.hasPassword(this)) {
            Policy.setCamera(this, false)
            passwordSetupScreen(
                s("Create a CamLock password first (minimum 4 characters).", "पहले CamLock पासवर्ड बनाएं (कम से कम 4 अक्षर)।"),
                true
            )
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

        // 3) Main screen — Clean Card Layout
        val on = Policy.isOn(this)

        // Card 1: Status + Live Timers (no extra info subtitle line)
        val statusCard = card()
        statusCard.addView(tv(
            if (on) s("Camera: ON", "कैमरा: चालू")
            else s("Camera: OFF (Blocked)", "कैमरा: बंद (लॉक्ड)"),
            20f,
            bold = true,
            color = if (on) colWarn() else colSafe()
        ))

        val camLeft = if (on) Policy.cameraSessionLeftMs(this) else 0L
        val camTimerTv = if (on && camLeft > 0L) {
            val d = Lang.formatDuration(this, camLeft)
            tv(
                s("Auto OFF timer: $d remaining", "ऑटो बंद टाइमर: $d शेष"),
                15f,
                bold = true,
                color = colText()
            ).also { statusCard.addView(it) }
        } else null

        val activeLock = Policy.peekLockLeftMs(this)
        val lockTv = if (activeLock > 0L) {
            val d = Lang.formatDuration(this, activeLock)
            tv(
                s("Security Lockout: $d remaining", "सुरक्षा लॉकआउट: $d शेष"),
                14f,
                bold = true,
                color = colDanger()
            ).also { statusCard.addView(it) }
        } else null

        if (!Policy.hasQuestion(this)) {
            statusCard.addView(
                tv(
                    s(
                        "Tip: Set a security question from the top-right (\u22EE) menu.",
                        "सुझाव: ऊपर दाईं ओर (\u22EE) मेनू से सुरक्षा प्रश्न सेट करें।"
                    ),
                    12f,
                    color = colWarn()
                )
            )
        }
        root.addView(statusCard)

        if (camTimerTv != null || lockTv != null) {
            val mainTicker = object : Runnable {
                override fun run() {
                    var keepRunning = false
                    if (camTimerTv != null) {
                        val remCam = Policy.cameraSessionLeftMs(this@MainActivity)
                        if (remCam > 0L && Policy.isOn(this@MainActivity)) {
                            val d = Lang.formatDuration(this@MainActivity, remCam)
                            camTimerTv.text = s("Auto OFF timer: $d remaining", "ऑटो बंद टाइमर: $d शेष")
                            keepRunning = true
                        } else {
                            render()
                            return
                        }
                    }
                    if (lockTv != null) {
                        val remLock = Policy.peekLockLeftMs(this@MainActivity)
                        if (remLock > 0L) {
                            val d = Lang.formatDuration(this@MainActivity, remLock)
                            lockTv.text = s("Security Lockout: $d remaining", "सुरक्षा लॉकआउट: $d शेष")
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
        ctrlCard.addView(tv(s("Camera Control", "कैमरा नियंत्रण"), 16f, bold = true))

        val pw = edit(s("Password", "पासवर्ड"), true)
        val mins = edit(s("Duration in minutes (1 to 240)", "समय मिनट में (1 से 240)"), false)
        mins.setText("5")
        ctrlCard.addView(pw)
        ctrlCard.addView(mins)

        // Quick preset minute chips: 1m, 2m, 3m, 5m, 15m, 30m
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }
        val presets = listOf(1, 2, 3, 5, 15, 30)
        presets.forEachIndexed { idx, mVal ->
            val chip = TextView(this).apply {
                text = s("${mVal}m", "${mVal} मि")
                textSize = 12.5f
                isSingleLine = true
                setTypeface(null, Typeface.BOLD)
                setTextColor(colSecondaryText())
                gravity = Gravity.CENTER
                background = roundedBg(colSecondaryBg(), 8, colBorder(), 1)
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < presets.size - 1) rightMargin = dp(5)
                }
                setOnClickListener { mins.setText(mVal.toString()) }
            }
            chipRow.addView(chip)
        }
        ctrlCard.addView(chipRow)

        fun minutes() = (mins.text.toString().toIntOrNull() ?: 5).coerceIn(1, 240)

        ctrlCard.addView(btn(s("Turn Camera ON (Password)", "कैमरा चालू करें (पासवर्ड)"), colPrimary(), Color.WHITE) {
            if (!Policy.check(this, pw.text.toString())) {
                toast(s("Incorrect password", "गलत पासवर्ड"))
                return@btn
            }
            pw.setText("")
            startSession(minutes())
        })

        ctrlCard.addView(btn(s("Turn Camera ON (Fingerprint)", "कैमरा चालू करें (फिंगरप्रिंट)"), colSecondaryBg(), colSecondaryText()) {
            val m = minutes()
            bioAuth(s("Scan fingerprint to turn ON camera", "कैमरा चालू करने के लिए फिंगरप्रिंट स्कैन करें")) { startSession(m) }
        })

        ctrlCard.addView(
            btn(
                s("Turn Camera OFF Now", "कैमरा अभी बंद करें"),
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
        histHeader.addView(tv(s("Activity History", "गतिविधि इतिहास"), 16f, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        histHeader.addView(TextView(this).apply {
            text = s("Clear", "साफ करें")
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colDanger())
            background = roundedBg(colInputBg(), 8, colBorder(), 1)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                Policy.clearLog(this@MainActivity)
                toast(s("History cleared", "इतिहास साफ हो गया"))
                render()
            }
        })
        histCard.addView(histHeader)
        histCard.addView(tv(
            Policy.logText(this).ifBlank { s("No activity yet", "अभी कोई गतिविधि नहीं है") },
            12.5f,
            color = colSubText()
        ).apply {
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(8), 0, dp(2))
        })
        root.addView(histCard)
    }
}
