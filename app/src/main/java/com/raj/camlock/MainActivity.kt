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
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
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

    override fun onCreate(savedInstanceState: Bundle?) {
        // Theme sirf do: Light ya Dark (super.onCreate se pehle set hona chahiye)
        setTheme(
            if (Policy.isDark(this)) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        if (Policy.isOwner(this)) {
            Policy.enforceTimeLock(this)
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

    private fun tv(t: String, size: Float = 16f) = TextView(this).apply {
        text = t
        textSize = size
        setPadding(0, dp(8), 0, dp(8))
    }

    private fun btn(t: String, f: () -> Unit) = Button(this).apply {
        text = t
        setOnClickListener { f() }
    }

    private fun edit(h: String, pw: Boolean) = EditText(this).apply {
        hint = h
        inputType = if (pw)
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_NUMBER
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---------- Fingerprint (sirf fingerprint, face nahi) ----------
    // Camera lock hone par face unlock bharosemand nahi, aur face weak biometric hai,
    // isliye reset / camera ON ke liye sirf fingerprint rakha hai.

    // Android 11+: fingerprint wala authenticator dhundo. 0 = available nahi.
    private fun fingerprintAuthenticator(bm: BiometricManager): Int {
        // Fingerprint "strong" hota hai, face aam taur par "weak" -> STRONG se face bahar
        val strong = BiometricManager.Authenticators.BIOMETRIC_STRONG
        if (bm.canAuthenticate(strong) == BiometricManager.BIOMETRIC_SUCCESS) return strong

        // Fallback: agar phone mein face/iris hai hi nahi to WEAK ka matlab fingerprint hi hoga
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

    // Android 8 / 9: purana FingerprintManager (ye sirf fingerprint hi hota hai)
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

    // Android 10+: BiometricPrompt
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
        startForegroundService(
            Intent(this, CamService::class.java)
                .putExtra("durationMs", durationMs)
                .putExtra("endAt", System.currentTimeMillis() + durationMs)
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

    // Fixed list + "Apna question" (custom) wala form
    private fun addQuestionForm(): QuestionForm {
        root.addView(tv("Security question (password bhool jaao to reset ke liye)", 16f))
        root.addView(tv("Aisa jawab rakho jo doosre na jaan sakein aur guess na kar sakein.", 13f))
        val items = fixedQuestions + "Apna question likho (custom)"
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, items)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        val spinner = Spinner(this)
        spinner.adapter = adapter
        val custom = EditText(this).apply {
            hint = "Apna question yahan likho"
            visibility = View.GONE
        }
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                custom.visibility = if (pos == fixedQuestions.size) View.VISIBLE else View.GONE
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        val answer = EditText(this).apply {
            hint = "Jawab"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        root.addView(spinner)
        root.addView(custom)
        root.addView(answer)
        return QuestionForm(spinner, custom, answer)
    }

    // Form se (question, jawab) nikalo. Galti ho to toast dikha kar null.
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

    // withQuestion = true: pehli baar password banate waqt security question bhi zaruri
    private fun passwordSetupScreen(title: String, withQuestion: Boolean) {
        root.addView(tv(title))
        val p1 = edit("Naya password", true)
        val p2 = edit("Password dobara", true)
        root.addView(p1)
        root.addView(p2)
        val form = if (withQuestion) addQuestionForm() else null
        root.addView(btn("Password save karo") {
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
    }

    // Main screen se security question set / badalna
    private fun questionScreen() {
        root.addView(tv("Security question set / badlo", 20f))
        val form = addQuestionForm()
        root.addView(btn("Save karo") {
            val qa = readQuestionForm(form) ?: return@btn
            Policy.setQuestion(this, qa.first, qa.second)
            Policy.log(this, "Security question set/badla gaya")
            questionMode = false
            toast("Security question save ho gaya")
            render()
        })
        root.addView(btn("Wapas") {
            questionMode = false
            render()
        })
    }

    // Password bhool gaye: fingerprint ya security question se reset
    private fun forgotScreen() {
        root.addView(tv("Password reset", 20f))
        root.addView(tv("Fingerprint ya security question, dono mein se kisi se reset kar sakte ho."))
        root.addView(btn("Fingerprint se reset") {
            bioAuth("Password reset karne ke liye fingerprint scan karein") {
                forgotMode = false
                resetMode = true
                render()
            }
        })

        if (Policy.hasQuestion(this)) {
            root.addView(tv("\nYa security question se:", 16f))
            root.addView(tv(Policy.question(this), 18f))
            val ans = EditText(this).apply {
                hint = "Jawab"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            root.addView(ans)
            val left = Policy.answerLockLeftMs(this)
            if (left > 0L) {
                val lockTv = tv(
                    "Bahut galat jawab ho gaye. ${Policy.formatDuration(left)} baad dobara try karo.",
                    14f
                )
                root.addView(lockTv)
                val ticker = object : Runnable {
                    override fun run() {
                        if (!forgotMode) return
                        val rem = Policy.answerLockLeftMs(this@MainActivity)
                        if (rem > 0L) {
                            lockTv.text = "Bahut galat jawab ho gaye. ${Policy.formatDuration(rem)} baad dobara try karo."
                            uiHandler.postDelayed(this, 1000L)
                        } else {
                            render()
                        }
                    }
                }
                lockTickRunnable = ticker
                uiHandler.postDelayed(ticker, 1000L)
            }
            root.addView(btn("Jawab check karo") {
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
            root.addView(tv("\nSecurity question abhi set nahi hai. Password yaad ho to main screen par se set kar lo.", 14f))
        }

        root.addView(btn("Wapas") {
            forgotMode = false
            render()
        })
    }

    // ---------- Theme: sirf Light ya Dark ----------

    private fun themeRow(): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        row.addView(tv("\nTheme:", 16f))
        val group = RadioGroup(this)
        val light = RadioButton(this).apply { text = "Light"; id = 101 }
        val dark = RadioButton(this).apply {
            text = "Dark (raat ke liye, AMOLED screen par battery bachata hai)"
            id = 102
        }
        group.addView(light)
        group.addView(dark)
        group.check(if (Policy.isDark(this)) 102 else 101)
        group.setOnCheckedChangeListener { _, checked ->
            val wantDark = checked == 102
            if (wantDark != Policy.isDark(this)) {
                Policy.setDark(this, wantDark)
                recreate()
            }
        }
        row.addView(group)
        return row
    }

    // ---------- Setup guide ----------

    private fun copyText(text: String) {
        val cm = getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("cmd", text))
        toast("Copy ho gaya")
    }

    // Command dikhao + copy button
    private fun cmd(text: String) {
        root.addView(TextView(this).apply {
            this.text = text
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        })
        root.addView(btn("Copy") { copyText(text) })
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
            toast("Settings → About phone → Build number 7 baar tap karo")
        }
    }

    // Jab tak Device Owner set nahi hota tab tak sirf ye screen dikhti hai.
    // Android 10 se 16 sab par camera lock ke liye Device Owner zaruri hai.
    private fun guideScreen(optional: Boolean) {
        if (optional) {
            root.addView(tv(
                "Device Owner setup (optional). Android 8/9 mein Device Admin se bhi camera lock chalta hai. " +
                "Device Owner banane par app uninstall nahi ho sakti aur lock zyada pakka rehta hai.",
                16f
            ))
            root.addView(btn("Guide band karo") {
                showGuide = false
                render()
            })
        } else {
            root.addView(tv(
                "⚠ Warning: Setup poora nahi hua, isliye abhi Camera lock kaam NAHI karega. " +
                "Android 10 se 16 sab par CamLock ko Device Owner banana zaruri hai (ADB se, sirf ek baar).",
                16f
            ))
        }
        root.addView(tv("Setup guide", 20f))
        root.addView(tv("Setup poora hote hi ye guide apne aap hat jayega."))

        root.addView(tv("Step 1: Phone se saare accounts hatao", 18f))
        root.addView(tv(
            "Settings → Accounts (ya Passwords & accounts) → har account (Google, Samsung, Mi, jo bhi ho) → Remove account.\n" +
            "Dual apps / Second space / Work profile / extra user ho to wo bhi hatao.\n" +
            "Device owner tabhi set hota hai jab phone mein koi account na ho. Setup ke baad accounts wapas jod sakte ho.\n" +
            "Dhyan: account hatane par phone mein sync hua data (jaise contacts) hat sakta hai, cloud mein safe rehta hai. WhatsApp/photos ka backup pehle le lo."
        ))

        if (Build.VERSION.SDK_INT >= 30) {
            // Android 11 ya upar: Wireless debugging hai, phone mein Termux se hi ho jayega
            root.addView(tv("Step 2: Termux download karo", 18f))
            root.addView(btn("Termux kholo (Play Store)") { openTermux() })
            root.addView(tv("Play Store wala Termux na chale ya pkg install fail ho to F-Droid ya GitHub (termux/termux-app) se download karo."))

            root.addView(tv("Step 3: Wireless debugging ON karo", 18f))
            root.addView(tv("Settings → About phone → Build number 7 baar tap. Phir Developer options → Wireless debugging ON. Wi-Fi se connected rehna zaroori hai."))
            root.addView(btn("Developer options kholo") { openDevOptions() })

            root.addView(tv("Step 4: Termux mein ADB tool install karo", 18f))
            cmd("pkg update -y && pkg install -y android-tools")

            root.addView(tv("Step 5: Pair karo", 18f))
            root.addView(tv("Wireless debugging → \"Pair device with pairing code\" dabao. Pairing code aur port dikhega. Termux ko split-screen ya popup mein kholo (warna ye dialog band ho jata hai) aur chalao:"))
            cmd("adb pair localhost:PAIR_PORT")
            root.addView(tv("PAIR_PORT ki jagah wo port likho, phir pairing code daalo."))

            root.addView(tv("Step 6: Connect karo", 18f))
            root.addView(tv("Wireless debugging ki main screen par \"IP address & Port\" dikhta hai (ye port pair wale se alag hota hai):"))
            cmd("adb connect localhost:CONNECT_PORT")

            root.addView(tv("Step 7: CamLock ko Device Owner banao", 18f))
            cmd("adb shell dpm set-device-owner $packageName/.AdminReceiver")
            root.addView(tv("Success dikhna chahiye: \"Success. Device owner set to package ...\""))
        } else {
            // Android 10 ya usse purana: Wireless debugging nahi hota, isliye PC chahiye
            root.addView(tv("Step 2: PC se ADB chalao (Android 10 ya usse purana)", 18f))
            root.addView(tv(
                "Android 10 ya usse purane mein Wireless debugging nahi hota, isliye sirf phone aur Termux se ye setup nahi hoga. PC (ADB tools ke saath) chahiye.\n" +
                "Settings → About phone → Build number 7 baar tap. Developer options → USB debugging ON. Phone ko USB se PC se jodo, phir PC par ye chalao:"
            ))
            root.addView(btn("Developer options kholo") { openDevOptions() })
            cmd("adb shell dpm set-device-owner $packageName/.AdminReceiver")
            root.addView(tv("Success dikhna chahiye: \"Success. Device owner set to package ...\""))
        }

        root.addView(tv("Aakhri step: Is app par wapas aao", 18f))
        root.addView(btn("Setup check karo") {
            val isNowOwner = Policy.isOwner(this)
            if (isNowOwner) Policy.enforceTimeLock(this)
            toast(if (isNowOwner) "Setup poora ho gaya" else "Abhi setup poora nahi hua")
            render()
        })

        root.addView(tv("Agar error aaye:", 18f))
        root.addView(tv(
            "• \"already some accounts\" → koi account bacha hai, hatao.\n" +
            "• \"already several users\" → second space / dual apps / work profile / extra user hatao.\n" +
            "• Xiaomi/Redmi/Poco par \"MANAGE_DEVICE_ADMINS\" wala error aaye to Developer options mein \"USB debugging (Security settings)\" ON karo.\n" +
            "• \"adb: command not found\" → Step 4 dobara chalao."
        ))
    }

    private fun render() {
        stopLockTicker()
        val sv = ScrollView(this)
        if (Policy.isDark(this)) sv.setBackgroundColor(Color.BLACK)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(48), dp(20), dp(20))
        }
        sv.addView(root)
        setContentView(sv)
        root.addView(tv("CamLock", 28f))
        buildScreen()
        root.addView(themeRow())
    }

    private fun buildScreen() {
        val owner = Policy.isOwner(this)
        // Android 8/9 (API 28 tak): plain Device Admin se camera lock chalta hai.
        // Android 10+ (API 29+): sirf Device Owner se chalta hai.
        val adminEnough = Build.VERSION.SDK_INT < 29

        // 1) Setup guide: Android 10+ par zaruri, Android 8/9 par sirf optional
        if (!owner && (!adminEnough || showGuide)) {
            guideScreen(optional = adminEnough)
            return
        }

        // 1b) Android 8/9: Device Admin permission
        if (!Policy.isAdmin(this)) {
            root.addView(tv("Camera lock karne ke liye Device Admin permission chahiye."))
            root.addView(btn("Device Admin Activate Karo") {
                val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, Policy.admin(this@MainActivity))
                    putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Camera lock/unlock karne ke liye zaruri hai")
                }
                startActivity(intent)
            })
            root.addView(btn("Device Owner setup guide (optional, zyada pakka lock)") {
                showGuide = true
                render()
            })
            return
        }

        // 2) Password setup ya reset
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

        // 3) Main screen
        val on = Policy.isOn(this)
        root.addView(tv(if (on) "Camera: ON (Khula hai)" else "Camera: OFF (Blocked)", 22f))
        if (owner) {
            val timeLocked = Policy.isTimeLockActive(this)
            root.addView(
                tv(
                    if (timeLocked) "Time/Date lock: ON (Settings se time badalna blocked)"
                    else "Lockout timer: Clock-change & restart safe",
                    12f
                )
            )
        } else {
            root.addView(tv("Lockout timer: Clock-change & restart safe", 12f))
        }

        val pw = edit("Password", true)
        val mins = edit("Kitne minute kholna hai (1 se 240)", false)
        mins.setText("5")
        root.addView(pw)
        root.addView(mins)

        fun minutes() = (mins.text.toString().toIntOrNull() ?: 5).coerceIn(1, 240)

        root.addView(btn("Camera ON karo (password)") {
            if (!Policy.check(this, pw.text.toString())) {
                toast("Galat password")
                return@btn
            }
            pw.setText("")
            startSession(minutes())
        })

        root.addView(btn("Camera ON karo (fingerprint)") {
            val m = minutes()
            bioAuth("Camera kholne ke liye fingerprint scan karein") { startSession(m) }
        })

        root.addView(btn("Camera Abhi OFF karo") {
            Policy.setCamera(this, false)
            startService(Intent(this, CamService::class.java).setAction(CamService.ACTION_STOP))
            render()
        })

        // Password bhool jao to fingerprint ya security question se reset (jitni baar chahiye)
        root.addView(btn("Password bhool gaye? Reset karo") {
            forgotMode = true
            render()
        })

        if (!Policy.hasQuestion(this)) {
            root.addView(tv("Security question set nahi hai. Fingerprint kharab ho gaya to password reset nahi ho payega, abhi set kar lo.", 14f))
        }
        root.addView(btn(if (Policy.hasQuestion(this)) "Security question badlo" else "Security question set karo") {
            val typed = pw.text.toString()
            if (typed.isNotEmpty()) {
                if (Policy.check(this, typed)) {
                    pw.setText("")
                    questionMode = true
                    render()
                } else {
                    toast("Galat password")
                }
            } else {
                bioAuth("Security question badalne ke liye fingerprint scan karein") {
                    questionMode = true
                    render()
                }
            }
        })
        root.addView(tv("(Upar Password box mein password likho, ya khali chhodo to fingerprint maangega)", 12f))

        if (!owner) {
            root.addView(tv("\nAbhi sirf Device Admin se chal raha hai (Android 8/9 mein theek hai). Zyada pakka lock chahiye to Device Owner bana sakte ho (tab app uninstall nahi ho payegi).", 14f))
            root.addView(btn("Device Owner setup guide (optional)") {
                showGuide = true
                render()
            })
        }

        root.addView(tv("\nActivity History:", 16f))
        root.addView(tv(Policy.logText(this).ifBlank { "Khali hai" }, 13f))
        root.addView(btn("Clear History") {
            Policy.clearLog(this)
            toast("History clear ho gayi")
            render()
        })
    }
}
