package com.example.atomicclockapp

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

/**
 * Step-by-step setup (and re-pairing) for setting the phone's clock, written for
 * someone who has never opened Developer options. Each step ticks itself off as the
 * phone's settings change, checked every second and whenever the user comes back.
 */
class SetupActivity : AppCompatActivity() {

    private class Step(
        val title: String,
        /** Instructions; text between ** is shown in bold. */
        val how: String,
        val button: String?,
        val isDone: () -> Boolean,
        val action: (() -> Unit)?,
    )

    private val dp by lazy { resources.displayMetrics.density }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var stepsBox: LinearLayout
    private lateinit var steps: List<Step>
    private var startedAt = 0L
    private var lastState = ""
    private var notificationPosted = false

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) openAppNotificationSettings()
            refresh()
        }

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startedAt = savedInstanceState?.getLong("startedAt") ?: System.currentTimeMillis()
        val repairing = SystemClockSetter.isSetUp(this)

        steps = listOf(
            Step(
                "Connect to Wi-Fi",
                "Wireless debugging only works on Wi-Fi. Any network is fine, including a hotspot from another phone.",
                "Open Wi-Fi settings",
                { PairingSetup.isOnWifi(this) },
                { open(Intent(Settings.ACTION_WIFI_SETTINGS)) },
            ),
            Step(
                "Unlock Developer options",
                "Developer options is a hidden part of Settings. To show it:\n\n" +
                    "1. Tap **Open About phone** below.\n" +
                    "2. Scroll to **Build number**. On some phones it's inside **Software information** " +
                    "or **Version**.\n" +
                    "3. Tap **Build number** 7 times in a row. The phone counts down " +
                    "(\"You are now 3 steps away…\") and may ask for your PIN.\n" +
                    "4. When it says **\"You are now a developer!\"**, come back to this app.",
                "Open About phone",
                { PairingSetup.isDeveloperOptionsOn(this) },
                { open(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) },
            ),
            Step(
                "Allow notifications",
                "In step 5 you'll type a code into a notification from Atomic Clock, so it needs to be " +
                    "allowed to show one. Tap below and choose **Allow**.",
                "Allow notifications",
                { PairingSetup.notificationsAllowed(this) },
                {
                    if (Build.VERSION.SDK_INT >= 33 && PairingSetup.needsNotificationPermission(this)) {
                        notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        openAppNotificationSettings()
                    }
                },
            ),
            Step(
                "Turn on Wireless debugging",
                if (repairing) {
                    "Atomic Clock can switch this on for you. Tap below."
                } else {
                    "1. Tap **Open Developer options** below.\n" +
                        "2. Scroll down to the **Debugging** section and find **Wireless debugging**.\n" +
                        "3. Tap the **switch** next to it to turn it on.\n" +
                        "4. If the phone asks **\"Allow wireless debugging on this network?\"**, tick " +
                        "**Always allow on this network** and tap **Allow**.\n" +
                        "5. Come back to this app."
                },
                if (repairing) "Turn it on" else "Open Developer options",
                { PairingSetup.isWifiDebuggingOn(this) || pairedNow() },
                {
                    if (repairing) {
                        SystemClockSetter.setWifiDebugging(this, true)
                        refresh()
                    } else {
                        PairingSetup.openDeveloperOptions(this)
                    }
                },
            ),
            Step(
                "Pair Atomic Clock",
                "This connects the app to Wireless debugging. You'll do it from the notification so the " +
                    "code box can stay open.\n\n" +
                    "1. Tap **Open Developer options** below, scroll to **Wireless debugging** and tap its " +
                    "**name** (not the switch) to open it.\n" +
                    "2. Tap **Pair device with pairing code**. A box shows a **6-digit code**. " +
                    "Leave it open.\n" +
                    "3. Swipe down from the top of the screen. Find the **Atomic Clock** notification " +
                    "(tap its arrow ⌄ to expand it if needed) and tap **Enter code**.\n" +
                    "4. Type the 6 digits and tap **send ➤**.\n" +
                    "5. Wait a few seconds for **\"Atomic Clock is set up ✓\"**, then come back here.",
                "Open Developer options",
                { pairedNow() },
                {
                    PairingSetup.postCodeNotification(this)
                    notificationPosted = true
                    PairingSetup.openDeveloperOptions(this)
                },
            ),
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.bg))
            fitsSystemWindows = true
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(8), px(8), px(16), px(8))
        }
        header.addView(TextView(this).apply {
            text = "←"
            setTextColor(getColor(R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setPadding(px(12), px(4), px(16), px(4))
            contentDescription = "Back"
            setOnClickListener { finish() }
        })
        header.addView(TextView(this).apply {
            text = if (repairing) "Pair again" else "Set up clock setting"
            setTextColor(getColor(R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        })
        root.addView(header)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(4), px(16), px(32))
        }
        content.addView(body(
            if (repairing) {
                "Wireless debugging no longer accepts Atomic Clock. That happens if its pairing was " +
                    "removed, after \"Revoke USB debugging authorisations\", or after some updates. " +
                    "Pairing again takes about a minute."
            } else {
                "Android doesn't let apps change the clock. Atomic Clock gets round this with a " +
                    "built-in Android feature called **Wireless debugging**, which you connect it to " +
                    "once. It takes about 2 minutes and needs no computer. Each step below ticks itself " +
                    "off when it's done."
            }
        ).apply { setPadding(px(4), 0, px(4), px(16)) })
        stepsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(stepsBox)
        root.addView(ScrollView(this).apply { addView(content) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("startedAt", startedAt)
    }

    override fun onResume() {
        super.onResume()
        lastState = ""
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    /** Paired since this screen opened (a re-pair must be a fresh one). */
    private fun pairedNow() = PairingSetup.pairedAt(this) >= startedAt && SystemClockSetter.isSetUp(this)

    private fun refresh() {
        val done = steps.map { it.isDone() }
        val current = done.indexOfFirst { !it }
        val error = PairingSetup.lastError(this)?.takeIf { it.first >= startedAt }?.second
        val state = done.joinToString() + current + error
        if (state == lastState) return
        lastState = state
        // Keep the code notification ready once the user reaches the pairing step.
        if (current == steps.lastIndex && !notificationPosted && PairingSetup.notificationsAllowed(this)) {
            PairingSetup.postCodeNotification(this)
            notificationPosted = true
        }

        stepsBox.removeAllViews()
        steps.forEachIndexed { i, step -> stepsBox.addView(stepCard(i, step, done[i], i == current, error)) }
        if (current == -1) stepsBox.addView(doneCard())
    }

    private fun stepCard(index: Int, step: Step, done: Boolean, current: Boolean, error: String?): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(px(20), px(16), px(20), px(16))
            alpha = if (done || current) 1f else 0.45f
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = if (done) "✓" else "${index + 1}"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(getColor(if (done || current) R.color.on_accent else R.color.text_secondary))
            setBackgroundResource(R.drawable.bg_pill)
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                getColor(if (done || current) R.color.accent else R.color.surface_high))
            layoutParams = LinearLayout.LayoutParams(px(28), px(28)).apply { marginEnd = px(14) }
        })
        titleRow.addView(TextView(this).apply {
            text = step.title
            setTextColor(getColor(R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        })
        card.addView(titleRow)
        if (current) {
            card.addView(body(step.how).apply { setPadding(px(42), px(10), 0, 0) })
            if (index == steps.lastIndex && error != null) {
                card.addView(TextView(this).apply {
                    text = "Last try didn't work: $error Get a new code with **Pair device with pairing code** and try again."
                        .let { bold(it) }
                    setTextColor(getColor(R.color.status_bad))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(px(42), px(10), 0, 0)
                })
            }
            if (step.button != null && step.action != null) {
                card.addView(MaterialButton(this).apply {
                    text = step.button
                    setOnClickListener { step.action.invoke() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52)).apply {
                    topMargin = px(14)
                    marginStart = px(42)
                })
            }
        }
        return card.also {
            it.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = px(10) }
        }
    }

    private fun doneCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(px(20), px(18), px(20), px(18))
        }
        card.addView(TextView(this).apply {
            text = "All set ✓"
            setTextColor(getColor(R.color.accent))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        })
        card.addView(body("Wireless debugging was switched off again. Atomic Clock turns it on for a few " +
            "seconds whenever it sets the clock, and keeps the clock accurate in the background while " +
            "you're on Wi-Fi. You can leave Developer options as they are.").apply { setPadding(0, px(8), 0, 0) })
        card.addView(MaterialButton(this).apply {
            text = "Set phone clock now"
            setOnClickListener {
                getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean(KEY_SET_AFTER_SETUP, true).apply()
                startActivity(Intent(this@SetupActivity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                finish()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52)).apply { topMargin = px(14) })
        return card
    }

    private fun body(text: String) = TextView(this).apply {
        this.text = bold(text)
        setTextColor(getColor(R.color.text_secondary))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setLineSpacing(0f, 1.2f)
    }

    /** Shows text between ** as bold. */
    private fun bold(text: String): CharSequence {
        val out = SpannableStringBuilder()
        text.split("**").forEachIndexed { i, part ->
            val start = out.length
            out.append(part)
            if (i % 2 == 1) out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun openAppNotificationSettings() {
        val intent = if (Build.VERSION.SDK_INT >= 26) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        }
        open(intent)
    }

    private fun px(v: Int) = (v * dp).toInt()

    companion object {
        const val KEY_SET_AFTER_SETUP = "set_clock_after_setup"
    }
}
