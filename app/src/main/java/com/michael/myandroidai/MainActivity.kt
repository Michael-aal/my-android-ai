package com.michael.myandroidai

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.provider.ContactsContract
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Android-native front end for the original my_ai intent/action architecture. */
class MainActivity : Activity() {
    private lateinit var transcript: TextView
    private lateinit var commandInput: EditText
    private var textToSpeech: TextToSpeech? = null
    private val speechRequestCode = 41
    private val audioPermissionRequestCode = 42
    private val contactsPermissionRequestCode = 86
    private var pendingWhatsAppDraft: WhatsAppContactDraft? = null

    private val knownPackages = mapOf(
        "whatsapp" to "com.whatsapp",
        "telegram" to "org.telegram.messenger",
        "youtube" to "com.google.android.youtube",
        "chrome" to "com.android.chrome",
        "gmail" to "com.google.android.gm",
        "maps" to "com.google.android.apps.maps",
        "google maps" to "com.google.android.apps.maps",
        "instagram" to "com.instagram.android",
        "facebook" to "com.facebook.katana",
        "spotify" to "com.spotify.music",
        "settings" to "com.android.settings",
        "phone" to "com.google.android.dialer",
        "messages" to "com.google.android.apps.messaging",
        "camera" to "com.android.camera2",
        "play store" to "com.android.vending"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(7, 20, 38)
        window.navigationBarColor = android.graphics.Color.rgb(7, 20, 38)
        textToSpeech = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) textToSpeech?.language = Locale.getDefault()
        }
        buildInterface()
        handleCompanionIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleCompanionIntent(intent)
    }

    private fun handleCompanionIntent(source: Intent?) {
        when (source?.action) {
            "com.michael.myandroidai.ACTION_ROBOT_SETTINGS" -> showRobotSettingsDialog()
            "com.michael.myandroidai.ACTION_SEARCH" -> {
                val query = source.getStringExtra("search_query").orEmpty()
                if (query.isNotBlank()) SearchPreferences.showSearchChoice(this, query, rememberChoice = false)
            }
            Intent.ACTION_SEND -> receiveSharedText(
                source.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
                source.getStringExtra(Intent.EXTRA_SUBJECT)
            )
            Intent.ACTION_PROCESS_TEXT -> receiveSharedText(
                source.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString(),
                null
            )
        }
    }

    /**
     * Receives only text the user explicitly shares or selects in another app.
     * It is previewed locally and placed in the composer; no AI request or upload
     * happens until the user presses Send.
     */
    private fun receiveSharedText(sharedText: String?, subject: String?) {
        val body = sharedText.orEmpty().trim().take(12000)
        if (body.isBlank()) return

        val title = subject?.trim()?.takeIf { it.isNotBlank() }
        val preview = buildString {
            if (title != null) appendLine(title)
            append(body)
        }
        transcript.text = "Shared text received\n\n$preview\n\nNothing has been sent to an AI provider. Review the text, edit the prompt, and press Send when you're ready."
        commandInput.setText("Help me understand this message and suggest a suitable reply:\n\n$preview")
        commandInput.setSelection(commandInput.text.length)
        Toast.makeText(this, "Shared text is ready for your review.", Toast.LENGTH_SHORT).show()
    }

    private fun showRobotSettingsDialog() {
        val nameField = EditText(this).apply {
            setSingleLine(true)
            hint = "Robot name"
            setText(RobotPreferences.name(this@MainActivity))
            setSelection(text.length)
        }
        val moveToggle = android.widget.CheckBox(this).apply {
            text = "Move gently around the screen"
            isChecked = RobotPreferences.autoMove(this@MainActivity)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(TextView(this@MainActivity).apply {
                text = "Choose a name and movement style for your floating robot."
                setTextColor(android.graphics.Color.WHITE)
            })
            addView(nameField)
            addView(moveToggle)
        }
        AlertDialog.Builder(this)
            .setTitle("Robot companion")
            .setView(content)
            .setPositiveButton("Save") { _, _ ->
                RobotPreferences.setName(this, nameField.text.toString())
                RobotPreferences.setAutoMove(this, moveToggle.isChecked)
                AssistantAccessibilityService.activeService?.refreshRobotMovement()
                Toast.makeText(this, "Robot settings saved.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun buildInterface() {
        val background = android.graphics.Color.rgb(7, 20, 38)
        val panel = android.graphics.Color.rgb(12, 29, 52)
        val panelRaised = android.graphics.Color.rgb(19, 42, 72)
        val accent = android.graphics.Color.rgb(59, 130, 246)
        val blueAccent = android.graphics.Color.rgb(96, 165, 250)
        val white = android.graphics.Color.rgb(241, 247, 255)
        val muted = android.graphics.Color.rgb(159, 180, 207)
        val stroke = android.graphics.Color.rgb(39, 72, 112)

        fun rounded(color: Int, radius: Int, borderColor: Int = android.graphics.Color.TRANSPARENT) =
            android.graphics.drawable.GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(radius).toFloat()
                if (borderColor != android.graphics.Color.TRANSPARENT) {
                    setStroke(dp(1), borderColor)
                }
            }

        fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                setTypeface(android.graphics.Typeface.create("sans-serif", if (bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL))
            }

        window.statusBarColor = background
        window.navigationBarColor = background
        window.decorView.systemUiVisibility = 0

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(14))
            setBackgroundColor(background)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val brandMark = TextView(this).apply {
            text = "✦"
            textSize = 25f
            gravity = android.view.Gravity.CENTER
            setTextColor(background)
            this.background = rounded(accent, 15)
        }
        header.addView(brandMark, LinearLayout.LayoutParams(dp(48), dp(48)))
        val brandText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(label("J.A.R.V.I.S.", 15f, white, true))
            addView(label("PERSONAL AI ASSISTANT", 10f, muted, true).apply {
                letterSpacing = 0.12f
                setPadding(0, dp(3), 0, 0)
            })
        }
        header.addView(brandText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val online = TextView(this).apply {
            text = "● READY"
            textSize = 10f
            letterSpacing = 0.06f
            setTextColor(accent)
            gravity = android.view.Gravity.CENTER
            setPadding(dp(11), dp(8), dp(11), dp(8))
            this.background = rounded(panelRaised, 18, stroke)
        }
        header.addView(online)
        root.addView(header)

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            this.background = rounded(panel, 22, stroke)
        }
        hero.addView(label("YOUR PERSONAL INTELLIGENCE", 10f, blueAccent, true).apply {
            letterSpacing = 0.12f
        })
        hero.addView(label("Think beyond\nthe screen.", 29f, white, true).apply {
            setPadding(0, dp(8), 0, dp(7))
            setLineSpacing(dp(1).toFloat(), 1.0f)
        })
        hero.addView(label("Ask a question, speak naturally, or tell me what to do on your phone.", 13f, muted).apply {
            setLineSpacing(dp(4).toFloat(), 1.0f)
        })
        root.addView(hero, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(20) })

        root.addView(label("CONVERSATION", 11f, muted, true).apply {
            letterSpacing = 0.13f
            setPadding(dp(2), dp(20), 0, dp(9))
        })

        transcript = TextView(this).apply {
            text = if (BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) {
                "You're all set. ✦\n\nTry “open WhatsApp”, “open youtube.com”, “what time is it”, or “help”.\n\nCross-app assistance is included in this full-control build and requires explicit activation in Android Accessibility settings."
            } else {
                "You're all set. ✦\n\nTry “open WhatsApp”, “open youtube.com”, “what time is it”, or “help”.\n\nThis safer sideload build can open apps and websites, handle voice input, and use your configured AI."
            }
            textSize = 14f
            setTextColor(white)
            setLineSpacing(dp(5).toFloat(), 1.0f)
            setPadding(dp(16), dp(17), dp(16), dp(17))
            this.background = rounded(panel, 18, stroke)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(transcript, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { bottomMargin = dp(14) })

        commandInput = EditText(this).apply {
            hint = "Message your assistant…"
            setHintTextColor(muted)
            setTextColor(white)
            setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL))
            textSize = 15f
            minLines = 1
            maxLines = 4
            setPadding(dp(15), dp(12), dp(15), dp(12))
            this.background = rounded(panelRaised, 17, stroke)
            setSingleLine(false)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
        }
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        composer.addView(commandInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sendButton = Button(this).apply {
            text = "↑"
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            textSize = 25f
            isAllCaps = false
            setTextColor(background)
            this.background = rounded(accent, 17)
            contentDescription = "Send command"
            setPadding(0, 0, 0, dp(3))
            setOnClickListener { handleCommand(commandInput.text.toString().trim()) }
        }
        composer.addView(sendButton, LinearLayout.LayoutParams(dp(54), dp(54)).apply {
            leftMargin = dp(9)
        })
        root.addView(composer)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        fun actionButton(title: String, tint: Int, onClick: () -> Unit) = Button(this).apply {
            text = title
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            textSize = 12f
            isAllCaps = false
            setTextColor(tint)
            this.background = rounded(panelRaised, 15, stroke)
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { onClick() }
        }
        actions.addView(actionButton("◉  Speak", accent) { startVoiceInput() },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(6) })
        actions.addView(actionButton("⌕  Search settings", blueAccent) { configureSearch() },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(6) })
        actions.addView(actionButton("⚙  Configure AI", blueAccent) { configureAi() },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(6) })
        root.addView(actions, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(9) })

        root.addView(actionButton("Clear AI history", muted) {
            AlertDialog.Builder(this)
                .setTitle("Clear AI history?")
                .setMessage("This removes locally stored AI conversation history from this device. It cannot be recovered.")
                .setPositiveButton("Clear history") { _, _ ->
                    AssistantConversationStore.clear(this)
                    transcript.text = "Assistant: Local AI conversation history cleared."
                    Toast.makeText(this, "AI history cleared.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(42)
        ).apply { topMargin = dp(7) })

        if (BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) {
            root.addView(actionButton("Set up app assistance", muted) {
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)
            ).apply { topMargin = dp(8) })
        }

        root.addView(label("PRIVATE BY DESIGN  •  YOUR KEY STAYS ON THIS DEVICE", 9f, muted).apply {
            gravity = android.view.Gravity.CENTER
            letterSpacing = 0.04f
            setPadding(0, dp(12), 0, 0)
        })
        setContentView(root)
    }

    private fun handleCommand(raw: String) {
        val command = AssistantCommandRouter.parse(raw)
        if (command.action == "empty") {
            Toast.makeText(this, "Type or say a command first.", Toast.LENGTH_SHORT).show()
            return
        }
        if (command.action == "parallel_tasks") {
            val tasks = AssistantCommandRouter.splitParallelTasks(command.argument, maxTasks = 20)
            if (tasks.isEmpty()) {
                transcript.text = "Use: parallel: task one || task two || task three"
            } else if (!AiProviderClient.hasKey(this)) {
                transcript.text = "Assistant: No API key configured. Tap Configure AI and save a key before running parallel tasks."
            } else {
                transcript.text = "You: $raw\n\nStarting up to ${tasks.size.coerceAtMost(ParallelTaskRunner.MAX_CONCURRENT_TASKS)} independent AI tasks…"
                ParallelTaskRunner.run(this, tasks) { update, finished ->
                    runOnUiThread {
                        transcript.text = "You: $raw\n\n$update"
                        if (finished) textToSpeech?.speak("Your parallel tasks have finished.", TextToSpeech.QUEUE_ADD, null, "parallel-tasks-finished")
                    }
                }
                textToSpeech?.speak("Starting parallel tasks.", TextToSpeech.QUEUE_FLUSH, null, "parallel-tasks-started")
            }
            commandInput.text.clear()
            return
        }
        val accessibilityUnavailable = "Cross-app assistance isn't included in this safer sideload build."
        val response = when (command.action) {
            "help" -> if (BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED)
                "Try planning safe multi-step tasks, opening apps or websites, reminders, local memory, time, date, battery, back, home, reading visible screen text, tapping visible labels, or typing into a focused field."
            else
                "Try planning safe multi-step tasks, opening apps or websites, reminders, local memory, time, date, battery, voice input, or ask the configured AI."
            "open_app" -> openApp(command.argument)
            "open_url" -> openUrl(command.argument)
            "search" -> {
                if (command.argument.isBlank()) "What would you like me to search for?"
                else {
                    SearchPreferences.search(this, command.argument) { query ->
                        SearchPreferences.showSearchChoice(this, query, rememberChoice = false)
                    }
                    "Searching for: ${command.argument}"
                }
            }
            "settings" -> launchSettings(false)
            "accessibility_settings" -> if (BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) launchSettings(true) else accessibilityUnavailable
            "back" -> if (!BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) accessibilityUnavailable else if (AssistantAccessibilityService.activeService?.goBack() == true) "Back action sent." else "Accessibility assistance is not active. Enable My Android AI in Accessibility settings first."
            "home" -> if (!BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) accessibilityUnavailable else if (AssistantAccessibilityService.activeService?.goHome() == true) "Home action sent." else "Accessibility assistance is not active. Enable it in Accessibility settings first."
            "tap_text" -> if (!BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) accessibilityUnavailable else if (AssistantAccessibilityService.activeService?.clickVisibleText(command.argument) == true) "Tapped “${command.argument}”." else "I couldn't tap that label. Make sure the target app is visible and assistance is enabled."
            "type_text" -> if (!BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) accessibilityUnavailable else if (AssistantAccessibilityService.activeService?.setFocusedText(command.argument) == true) "Typed the requested text into the focused field." else "I couldn't type into a focused field. Select the destination text field first."
            "read_screen" -> if (!BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) accessibilityUnavailable else {
                val lines = AssistantAccessibilityService.activeService?.visibleTextSnapshot().orEmpty()
                if (lines.isEmpty()) "No visible text available. Make sure the target app is in the foreground and accessibility assistance is enabled."
                else "Visible screen text:\n" + lines.take(35).joinToString("\n")
            }
            "time" -> "The time is " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
            "date" -> "Today is " + DateFormat.getDateInstance(DateFormat.FULL).format(Date())
            "battery" -> batteryStatus()
            "greeting_enable" -> {
                DailyGreetingPreferences.setEnabled(this, true)
                if (android.os.Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 85)
                    "Daily greeting enabled. Please allow notifications when Android asks."
                } else "Daily greeting enabled. I'll notify you on your first unlock each day."
            }
            "greeting_disable" -> { DailyGreetingPreferences.setEnabled(this, false); "Daily greeting disabled." }
            "greeting_status" -> if (DailyGreetingPreferences.isEnabled(this)) "Daily greeting is enabled." else "Daily greeting is disabled. Say “enable daily greeting” to turn it on."
            "whatsapp_draft" -> draftWhatsAppMessage(command.argument)
            "whatsapp_contact_draft" -> {
                val draft = AssistantCommandRouter.parseWhatsAppContactDraft(command.argument)
                if (draft == null) "Use: WhatsApp to contact name say your message."
                else beginWhatsAppContactDraft(draft)
            }
            "plan_ai" -> { requestAiTaskPlan(command.argument); "Building a safe task plan with AI. Nothing will run until you review and confirm it." }
            "plan_create" -> createTaskPlan(command.argument)
            "plan_show" -> showTaskPlan()
            "plan_confirm" -> runNextPlanStep()
            "plan_next" -> runNextPlanStep()
            "plan_cancel" -> { AssistantTaskPlanner.clear(this); "Cancelled the pending plan." }
            "remember" -> if (AssistantMemoryStore.remember(this, command.argument)) "I saved that locally: ${command.argument}" else "I couldn't save an empty memory."
            "memory_list" -> formatMemories(AssistantMemoryStore.recall(this))
            "memory_search" -> formatMemories(AssistantMemoryStore.recall(this, command.argument))
            "memory_forget" -> "Removed ${AssistantMemoryStore.forget(this, command.argument)} matching memory item(s)."
            "memory_clear" -> { AssistantMemoryStore.clear(this); "Your saved assistant memory has been cleared from this device." }
            "reminder_create" -> createReminder(command.argument)
            "reminder_daily_create" -> createReminder(command.argument, 24L * 60L * 60L * 1000L)
            "reminder_weekly_create" -> createReminder(command.argument, 7L * 24L * 60L * 60L * 1000L)
            "reminder_list" -> formatReminders()
            "reminder_cancel" -> cancelReminder(command.argument)
            "reminder_snooze" -> snoozeReminder(command.argument)
            "stop" -> "Okay. You can close this screen whenever you're ready."
            else -> {
                if (!AiProviderClient.hasKey(this)) {
                    "No AI provider key is configured. Tap Configure AI and save a key for Gemini, Groq, or OpenRouter."
                } else {
                    askAi(command.argument)
                    "Thinking… I'll reply here when the AI responds."
                }
            }
        }
        transcript.text = "You: $raw\n\nAssistant: $response"
        textToSpeech?.speak(response, TextToSpeech.QUEUE_FLUSH, null, "assistant-response")
        commandInput.text.clear()
    }

    private fun beginWhatsAppContactDraft(draft: WhatsAppContactDraft): String {
        if (!BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) {
            return "Contact lookup is available in the opt-in full-control build. You can still use “draft WhatsApp message …” and choose a recipient yourself."
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            pendingWhatsAppDraft = draft
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), contactsPermissionRequestCode)
            return "Android will ask whether My Android AI may search your contacts. Nothing is sent."
        }
        showWhatsAppContactChoices(draft)
        return "Searching your contacts on this device for ${draft.contactName}."
    }

    private data class WhatsAppContact(val name: String, val number: String)

    private fun showWhatsAppContactChoices(draft: WhatsAppContactDraft) {
        val contacts = mutableListOf<WhatsAppContact>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%${draft.contactName}%")
        try {
            contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                selection,
                args,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext() && contacts.size < 20) {
                    val name = cursor.getString(nameIndex).orEmpty().trim()
                    val number = cursor.getString(numberIndex).orEmpty().trim()
                    if (name.isNotBlank() && number.isNotBlank() && contacts.none { it.number == number }) {
                        contacts += WhatsAppContact(name, number)
                    }
                }
            }
        } catch (_: SecurityException) {
            transcript.text = "Assistant: Contact permission was not available. No contact data was read."
            return
        }

        if (contacts.isEmpty()) {
            transcript.text = "Assistant: I couldn't find a saved contact matching “${draft.contactName}”. Check the name or use a WhatsApp message draft instead."
            return
        }
        val labels = contacts.map { "${it.name} — ${it.number}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Choose a contact")
            .setItems(labels) { _, index -> confirmWhatsAppNumberAndOpen(contacts[index], draft) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmWhatsAppNumberAndOpen(contact: WhatsAppContact, draft: WhatsAppContactDraft) {
        val numberInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_PHONE
            setSingleLine(true)
            hint = "+2348012345678"
            setText(contact.number)
        }
        AlertDialog.Builder(this)
            .setTitle("Confirm WhatsApp number")
            .setMessage("Confirm or edit the international number for ${contact.name}. The message opens as a draft; you must review and send it yourself.")
            .setView(numberInput)
            .setPositiveButton("Open WhatsApp draft") { _, _ ->
                val raw = numberInput.text.toString().trim()
                val digits = raw.filter { it.isDigit() }
                if (!raw.startsWith("+") || digits.length !in 8..15) {
                    Toast.makeText(this, "Enter the full international number starting with + and country code.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val uri = Uri.Builder()
                    .scheme("https")
                    .authority("wa.me")
                    .appendPath(digits)
                    .appendQueryParameter("text", draft.message)
                    .build()
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp"))
                    transcript.text = "Assistant: Opened WhatsApp for ${contact.name} with your message drafted. Review the chat and tap Send yourself."
                } catch (_: Exception) {
                    Toast.makeText(this, "Couldn't open WhatsApp. Make sure it is installed and try again.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun draftWhatsAppMessage(message: String): String {
        if (message.isBlank()) return "Tell me what you want to write. Try: draft WhatsApp message Hello, are you available?"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
            setPackage("com.whatsapp")
        }
        return try {
            if (intent.resolveActivity(packageManager) == null) "WhatsApp isn't installed or can't receive a message draft."
            else {
                startActivity(intent)
                "WhatsApp opened with your message drafted. Choose the recipient and review it; you must tap Send yourself."
            }
        } catch (_: Exception) { "I couldn't open WhatsApp to draft that message." }
    }

    private fun requestAiTaskPlan(request: String) {
        if (request.isBlank()) {
            transcript.text = "Assistant: Tell me what you want planned. Example: plan with AI open WhatsApp, check battery, then remind me to study in 30 minutes."
            return
        }
        if (!AiProviderClient.hasKey(this)) {
            transcript.text = "Assistant: Configure an AI provider before asking me to build an AI plan."
            return
        }
        val prompt = """
            Convert the user's request into a short sequence of Android assistant actions.
            Return JSON only in this exact shape: {"steps":[{"action":"open_app","argument":"WhatsApp"}]}.
            Allowed actions are only: open_app, open_url, time, date, battery, reminder_create.
            For time, date, and battery, use an empty argument.
            For reminder_create, argument must use: task name in 30 minutes OR task name in 2 hours.
            Never create actions for sending messages, payments, purchases, deleting data, reading private messages,
            tapping controls, typing into other apps, changing account settings, or bypassing permissions.
            Do not invent missing app names, websites, or reminder details. If the request needs an unsupported
            action or is ambiguous, return {"steps":[]} instead. Return no more than 8 steps.
            User request: $request
        """.trimIndent()
        AiProviderClient.ask(this, prompt) { result ->
            runOnUiThread {
                val response = result.getOrNull()
                val plan = response?.let { AssistantTaskPlanner.fromAiJson(request, it) }
                if (plan == null) {
                    transcript.text = "You: $request\n\nAssistant: I couldn't create a valid safe plan. Try making the request more specific or use a direct plan command."
                } else {
                    AssistantTaskPlanner.save(this, plan)
                    transcript.text = "You: $request\n\nAssistant: AI plan ready for review:\n" +
                        plan.actions.mapIndexed { index, step -> "${index + 1}. " + describePlannedAction(step) }
                            .joinToString("\n") +
                        "\n\nNothing has been executed. Say “confirm plan” to start, “next step” to continue, or “cancel plan” to discard it."
                }
            }
        }
    }

    private fun createTaskPlan(request: String): String {
        val plan = AssistantTaskPlanner.create(request)
            ?: return "I couldn't turn that into a safe plan. Use simple steps joined by “then”, such as: plan open WhatsApp then open YouTube. I only plan app launches, websites, time/date/battery checks, and reminders."
        AssistantTaskPlanner.save(this, plan)
        return "Plan ready for your review:\n" + plan.actions.mapIndexed { index, step ->
            "${index + 1}. " + describePlannedAction(step)
        }.joinToString("\n") + "\n\nNothing has been executed. Say “confirm plan” to start, “next step” to continue, or “cancel plan” to discard it."
    }

    private fun showTaskPlan(): String {
        val plan = AssistantTaskPlanner.load(this) ?: return "There is no pending plan."
        if (plan.nextIndex >= plan.actions.size) return "That plan is already complete."
        return "Pending plan (step ${plan.nextIndex + 1} of ${plan.actions.size}):\n" +
            plan.actions.mapIndexed { index, step ->
                (if (index == plan.nextIndex) "→ " else "  ") + "${index + 1}. " + describePlannedAction(step)
            }.joinToString("\n")
    }

    private fun describePlannedAction(step: PlannedAction): String = when (step.action) {
        "open_app" -> "Open app: ${step.argument}"
        "open_url" -> "Open website: ${step.argument}"
        "time" -> "Tell the current time"
        "date" -> "Tell today's date"
        "battery" -> "Check battery level"
        "reminder_create" -> "Create reminder: ${step.argument}"
        else -> "Unsupported action"
    }

    private fun runNextPlanStep(): String {
        val plan = AssistantTaskPlanner.load(this) ?: return "There is no pending plan. Create one with “plan …”."
        if (plan.nextIndex >= plan.actions.size) return "That plan is already complete."
        val step = plan.actions[plan.nextIndex]
        val result = when (step.action) {
            "open_app" -> openApp(step.argument)
            "open_url" -> openUrl(step.argument)
            "time" -> "The time is " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
            "date" -> "Today is " + DateFormat.getDateInstance(DateFormat.FULL).format(Date())
            "battery" -> batteryStatus()
            "reminder_create" -> createReminder(step.argument)
            else -> "This plan action is not allowed."
        }
        val failed = result.startsWith("I couldn't") || result.startsWith("Use:") || result.startsWith("That reminder")
        if (failed) return "Step ${plan.nextIndex + 1} wasn't completed: $result\nThe plan is paused on this step. Fix the issue, then say “next step” to retry."
        val updated = AssistantTaskPlanner.advance(this, plan)
        if (updated.nextIndex >= updated.actions.size) {
            AssistantTaskPlanner.clear(this)
            return "Step ${plan.nextIndex}: $result\nPlan complete."
        }
        return "Step ${plan.nextIndex}: $result\nNext: ${describePlannedAction(updated.actions[updated.nextIndex])}. Say “next step” when you're ready."
    }

    private fun formatMemories(items: List<String>): String =
        if (items.isEmpty()) "I don't have any saved memories matching that."
        else "Saved on this device:\n" + items.joinToString("\n") { "• $it" }

    private fun createReminder(raw: String, repeatIntervalMillis: Long = 0L): String {
        val parsed = ReminderTimeParser.parse(raw)
            ?: return "Use: remind me to <task> in 30 minutes, at 7pm, tomorrow at 7:30pm, or on 2026-12-06 at 19:00."
        val triggerAt = parsed.triggerAtMillis
        val reminder = ReminderScheduler.create(this, parsed.title, triggerAt, repeatIntervalMillis)
            ?: return "I couldn't create that reminder. Check the task and time."
        ReminderScheduler.ensureChannel(this)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 84)
        }
        val whenText = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(triggerAt))
        val repeatText = when (repeatIntervalMillis) {
            24L * 60L * 60L * 1000L -> " It repeats daily until cancelled."
            7L * 24L * 60L * 60L * 1000L -> " It repeats weekly until cancelled."
            else -> ""
        }
        return "Reminder saved for $whenText: ${reminder.title}.$repeatText Android may deliver it a little later because reminders use battery-friendly scheduling."
    }

    private fun formatReminders(): String {
        val items = ReminderScheduler.pending(this)
        return if (items.isEmpty()) "You have no pending reminders."
        else "Pending reminders:\n" + items.joinToString("\n") {
            (if (it.triggerAt <= System.currentTimeMillis()) "OVERDUE • " else "") +
                "${it.title} — " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it.triggerAt)) +
                " (ID ${it.id.take(8)})"
        }
    }

    private fun cancelReminder(query: String): String {
        val items = ReminderScheduler.pending(this)
        val match = items.firstOrNull { it.id.startsWith(query, true) || it.title.contains(query, true) }
            ?: return "I couldn't find a pending reminder matching “$query”. Say “list reminders” to see them."
        return if (ReminderScheduler.cancel(this, match.id)) "Cancelled reminder: ${match.title}." else "I couldn't cancel that reminder."
    }

    private fun configureSearch() {
        val options = SearchPreferences.options
        val current = SearchPreferences.selectedEngine(this)
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                options.map { it.label }
            )
            setSelection(options.indexOfFirst { it.id == current }.coerceAtLeast(0))
        }
        AlertDialog.Builder(this)
            .setTitle("Search preferences")
            .setMessage("Choose where web searches should open. Browser options use your Android default browser.")
            .setView(spinner)
            .setPositiveButton("Save") { _, _ ->
                val option = options[spinner.selectedItemPosition.coerceIn(0, options.lastIndex)]
                SearchPreferences.saveEngine(this, option.id)
                Toast.makeText(this, "Search preference saved: ${option.label}", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun snoozeReminder(raw: String): String {
        val match = Regex("^(.+?) for (\\d+) minutes?$", RegexOption.IGNORE_CASE).matchEntire(raw.trim())
            ?: return "Use: snooze reminder <name or ID> for 10 minutes."
        val query = match.groupValues[1].trim()
        val minutes = match.groupValues[2].toLongOrNull() ?: return "That snooze time is invalid."
        if (minutes !in 1..60L * 24L * 30L) return "Choose a snooze from 1 minute up to 30 days."
        val reminder = ReminderScheduler.pending(this).firstOrNull {
            it.id.startsWith(query, true) || it.title.contains(query, true)
        } ?: return "I couldn't find a pending reminder matching “$query”."
        val updated = ReminderScheduler.snooze(this, reminder.id, minutes)
            ?: return "I couldn't snooze that reminder."
        return "Snoozed ${updated.title} for $minutes minutes."
    }

    private fun configureAi() {
        val providers = AiProviderClient.providers
        val activeId = AiProviderClient.activeProviderId(this)
        val providerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                providers.map { it.label }
            )
            setSelection(providers.indexOfFirst { it.id == activeId }.coerceAtLeast(0))
        }
        val keyInput = EditText(this).apply {
            hint = "Paste API key for selected provider"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val includeMemoriesToggle = android.widget.CheckBox(this).apply {
            text = "Include saved memories in AI requests"
            isChecked = AssistantMemoryStore.isAiContextEnabled(this@MainActivity)
        }
        val memoryPrivacyNote = TextView(this).apply {
            text = "When enabled, up to 8 saved memory items may be sent to your selected AI provider with each request. This is off by default."
            textSize = 12f
            setTextColor(android.graphics.Color.rgb(159, 180, 207))
            setPadding(0, dp(2), 0, dp(8))
        }
        val includeConversationToggle = android.widget.CheckBox(this).apply {
            text = "Include recent conversation in AI requests"
            isChecked = AssistantConversationStore.isAiContextEnabled(this@MainActivity)
        }
        val conversationPrivacyNote = TextView(this).apply {
            text = "Recent AI exchanges are stored locally. When enabled, up to 12 messages (6,000 characters) may be sent to your selected provider for continuity. This is off by default. Use Clear AI history to erase local history."
            textSize = 12f
            setTextColor(android.graphics.Color.rgb(159, 180, 207))
            setPadding(0, dp(2), 0, dp(8))
        }
        val status = TextView(this).apply {
            val provider = providers.first { it.id == activeId }
            text = if (SecureKeyStore.getProviderKey(this@MainActivity, provider.id).isNullOrBlank()) {
                "No key saved for ${provider.label}. Keys are stored separately for each provider."
            } else {
                "A key is saved for ${provider.label}. Enter a new key only if you want to replace it."
            }
            textSize = 13f
            setPadding(0, dp(8), 0, dp(8))
        }
        providerSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: android.view.View?,
                position: Int,
                id: Long
            ) {
                val provider = providers[position]
                status.text = if (SecureKeyStore.getProviderKey(this@MainActivity, provider.id).isNullOrBlank()) {
                    "No key saved for ${provider.label}. Keys are stored separately for each provider."
                } else {
                    "A key is saved for ${provider.label}. Enter a new key only if you want to replace it."
                }
            }
        }
        val dialogContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(TextView(this@MainActivity).apply {
                text = "AI provider"
                textSize = 14f
            })
            addView(providerSpinner, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(status, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(keyInput, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(includeMemoriesToggle, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(memoryPrivacyNote, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(includeConversationToggle, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(conversationPrivacyNote, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        AlertDialog.Builder(this)
            .setTitle("Configure AI")
            .setMessage("Choose the provider that matches your API key. A Groq key will not work with Gemini, and a Gemini key will not work with Groq. Keys are encrypted with Android Keystore and stored on this device.")
            .setView(dialogContent)
            .setPositiveButton("Save / use provider") { _, _ ->
                val provider = providers[providerSpinner.selectedItemPosition.coerceIn(0, providers.lastIndex)]
                val key = keyInput.text.toString().trim()
                try {
                    if (key.isNotBlank()) SecureKeyStore.saveProviderKey(this, provider.id, key)
                    AiProviderClient.setActiveProvider(this, provider.id)
                    AssistantMemoryStore.setAiContextEnabled(this, includeMemoriesToggle.isChecked)
                    AssistantConversationStore.setAiContextEnabled(this, includeConversationToggle.isChecked)
                    if (SecureKeyStore.getProviderKey(this, provider.id).isNullOrBlank()) {
                        Toast.makeText(this, "Selected ${provider.label}. Add its API key before sending AI requests.", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(this, "${provider.label} is selected. Its API key is stored securely on this device.", Toast.LENGTH_LONG).show()
                    }
                } catch (_: Exception) {
                    Toast.makeText(this, "Couldn't securely save or select this provider.", Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("Remove selected key") { _, _ ->
                val provider = providers[providerSpinner.selectedItemPosition.coerceIn(0, providers.lastIndex)]
                SecureKeyStore.clearProviderKey(this, provider.id)
                Toast.makeText(this, "Saved key for ${provider.label} removed.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askAi(prompt: String) {
        if (!AiProviderClient.hasKey(this)) {
            runOnUiThread {
                transcript.text = "Assistant: No AI provider key is configured. Tap Configure AI and save a key for Gemini, Groq, or OpenRouter."
            }
            return
        }
        val history = if (AssistantConversationStore.isAiContextEnabled(this)) {
            AssistantConversationStore.recall(this)
        } else {
            emptyList()
        }
        val requestPrompt = AssistantConversationContext.withHistory(prompt, history)
        AiProviderClient.ask(this, requestPrompt) { result ->
            runOnUiThread {
                val answer = result.getOrElse { "AI request failed: ${it.message ?: "unknown error"}" }
                if (result.isSuccess) {
                    AssistantConversationStore.append(this, "user", prompt)
                    AssistantConversationStore.append(this, "assistant", answer)
                }
                transcript.text = "You: $prompt\n\nAssistant: $answer"
                textToSpeech?.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "assistant-ai-response")
            }
        }
    }

    private fun openApp(rawName: String): String {
        val name = rawName.trim()
        if (name.isBlank()) return "Tell me which app to open."
        val packageName = knownPackages[name.lowercase(Locale.ROOT)]
        if (packageName != null) {
            val intent = packageManager.getLaunchIntentForPackage(packageName)
            if (intent != null) {
                startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opening $name."
            }
        }
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val matches = packageManager.queryIntentActivities(launcherIntent, 0)
        val match = matches.firstOrNull {
            it.loadLabel(packageManager).toString().equals(name, ignoreCase = true)
        } ?: matches.firstOrNull {
            it.loadLabel(packageManager).toString().contains(name, ignoreCase = true)
        }
        val launch = match?.let { packageManager.getLaunchIntentForPackage(it.activityInfo.packageName) }
        if (launch != null) {
            startActivity(launch)
            return "Opening ${match?.loadLabel(packageManager) ?: name}."
        }
        return "I couldn't find an installed app named “$name”. Check the app name or install it first."
    }

    private fun openUrl(rawUrl: String): String {
        val url = if (rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true)) rawUrl else "https://$rawUrl"
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            "Opening $url."
        } catch (_: Exception) {
            "I couldn't open that link: $url"
        }
    }

    private fun launchSettings(accessibility: Boolean): String {
        startActivity(Intent(if (accessibility) android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS else android.provider.Settings.ACTION_SETTINGS))
        return if (accessibility) "Opening Accessibility settings. You decide whether to enable app assistance." else "Opening Android Settings."
    }

    private fun batteryStatus(): String {
        val manager = getSystemService(BATTERY_SERVICE) as BatteryManager
        val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (level in 0..100) "Battery is at $level%." else "Battery level is unavailable."
    }

    private fun startVoiceInput() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), audioPermissionRequestCode)
            return
        }
        launchSpeechRecognizer()
    }

    private fun launchSpeechRecognizer() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to My Android AI")
        }
        try {
            startActivityForResult(intent, speechRequestCode)
        } catch (_: Exception) {
            Toast.makeText(this, "No speech recognition service is available on this device.", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Uses Android speech recognition activity for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == speechRequestCode && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            commandInput.setText(spoken)
            handleCommand(spoken)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == audioPermissionRequestCode && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            launchSpeechRecognizer()
        } else if (requestCode == audioPermissionRequestCode) {
            Toast.makeText(this, "Microphone permission is needed for voice input. Text input still works.", Toast.LENGTH_LONG).show()
        } else if (requestCode == 84 && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Reminder saved, but notifications are blocked. Enable notifications for My Android AI in Android Settings.", Toast.LENGTH_LONG).show()
        } else if (requestCode == 85 && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            DailyGreetingPreferences.setEnabled(this, false)
            Toast.makeText(this, "Daily greeting remains off because notification permission was not granted.", Toast.LENGTH_LONG).show()
        } else if (requestCode == contactsPermissionRequestCode) {
            val pending = pendingWhatsAppDraft
            pendingWhatsAppDraft = null
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && pending != null) {
                showWhatsAppContactChoices(pending)
            } else {
                Toast.makeText(this, "Contacts permission was denied. No contacts were accessed.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroy() {
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        super.onDestroy()
    }

    private fun fullWidthButton() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(7) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
