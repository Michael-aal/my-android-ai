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
import android.view.View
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
    private lateinit var rootFrame: android.widget.FrameLayout
    private lateinit var pageHost: android.widget.FrameLayout
    private lateinit var menuButton: TextView
    private var greetingTitle: TextView? = null
    private var popupMenu: android.widget.PopupWindow? = null
    private var currentPage: String = "home"
    private lateinit var commandInput: EditText
    private var textToSpeech: TextToSpeech? = null
    private val speechRequestCode = 41
    private val audioPermissionRequestCode = 42
    private val contactsPermissionRequestCode = 86
    private val knowledgeImportRequestCode = 87
    private var pendingWhatsAppDraft: WhatsAppContactDraft? = null
    private var backgroundScene: SpaceSceneView? = null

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

    override fun onResume() {
        super.onResume()
        backgroundScene?.setAnimationEnabled(true)
        greetingTitle?.text = currentGreeting()
        if (currentPage == "home" && ::pageHost.isInitialized) {
            // Rebuild the home status when the app returns to the foreground.
            renderHomePage()
        }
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
     * Receives only text explicitly shared or selected by the user.
     * It remains local until the user reviews the prompt and presses Send.
     */
    private fun receiveSharedText(sharedText: String?, subject: String?) {
        val body = sharedText.orEmpty().trim().take(12_000)
        if (body.isBlank()) {
            Toast.makeText(this, "No text was shared.", Toast.LENGTH_SHORT).show()
            return
        }

        val replyGroups = WhatsAppTargetStore.list(this).filter {
            it.kind == "group" && WhatsAppGroupAssistantPreferences.repliesEnabled(this, it.name)
        }
        if (replyGroups.isNotEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Choose an approved WhatsApp group")
                .setMessage("You explicitly shared this text with J.A.R.V.I.S. Choose the group this context belongs to. Only the selected text will be used; no chat history or notifications are read.")
                .setItems(replyGroups.map { it.name }.toTypedArray()) { _, which ->
                    prepareSharedGroupReply(replyGroups[which].name, body, subject)
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }

        val title = subject?.trim()?.take(200)?.takeIf { it.isNotBlank() }
        val preview = buildString {
            if (title != null) appendLine(title)
            append(body)
        }
        showPage("chat")
        transcript.text = "Shared text received\n\n$preview\n\nNothing has been sent to an AI provider. Review the text, edit the prompt, and press Send when you're ready."
        commandInput.setText("Help me understand this message and suggest a suitable reply:\n\n$preview")
        commandInput.setSelection(commandInput.text.length)
        Toast.makeText(this, "Shared text is ready for your review.", Toast.LENGTH_SHORT).show()
    }

    private fun prepareSharedGroupReply(groupName: String, sharedText: String, subject: String?) {
        if (!WhatsAppGroupAssistantPreferences.repliesEnabled(this, groupName)) {
            Toast.makeText(this, "Group reply assistance is not approved for this group.", Toast.LENGTH_LONG).show()
            return
        }
        val quoted = buildString {
            if (!subject.isNullOrBlank()) appendLine("Shared subject: " + subject.trim().take(200))
            append(sharedText.take(1_500))
        }
        val prompt = "Prepare a suggested WhatsApp group reply for the approved group \"$groupName\". " +
            "This is a draft only. Do not send anything. Consider the shared message and return one concise, respectful reply. " +
            "If a reply needs private information, a promise, or my personal judgment, say NEEDS_OWNER_REVIEW.\n\n" +
            WhatsAppReplyPromptPolicy.buildPrompt(quoted)
        showPage("chat")
        transcript.text = "Group reply draft · $groupName\n\nThe selected text is ready for AI review. It stays on this device until you press Send to request a suggestion. The assistant cannot see the rest of the group chat and will not send anything.\n\nShared text:\n$quoted"
        commandInput.setText(prompt)
        commandInput.setSelection(commandInput.text.length)
        Toast.makeText(this, "Group context prepared. Review the prompt, then request a draft.", Toast.LENGTH_LONG).show()
    }

    private fun showWhatsAppContactAssistantSettings(contactName: String) {
        val enabled = android.widget.CheckBox(this).apply {
            text = "Allow AI reply assistance for this contact"
            setTextColor(android.graphics.Color.WHITE)
            isChecked = WhatsAppAutonomyPreferences.allowedContacts(this@MainActivity)
                .any { it.equals(contactName, ignoreCase = true) }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(uiLabel("Contact: $contactName", 14f, android.graphics.Color.WHITE, true))
            addView(enabled)
            addView(uiLabel(
                "Approval applies only when the visible WhatsApp chat title exactly matches this saved contact. It does not prove the contact uses WhatsApp or grant access to other chats.",
                11f, 0xFF9CB4DC.toInt()
            ).apply { setPadding(0, dp(8), 0, 0) })
        }
        AlertDialog.Builder(this)
            .setTitle("Contact AI permissions")
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val current = WhatsAppAutonomyPreferences.allowedContacts(this).toMutableSet()
                current.removeAll { it.equals(contactName, ignoreCase = true) }
                if (enabled.isChecked) current.add(contactName)
                WhatsAppAutonomyPreferences.setAllowedContacts(this, current)
                renderWhatsAppPage()
            }
            .show()
    }

    private fun showWhatsAppGroupAssistantSettings(groupName: String) {
        val replies = android.widget.CheckBox(this).apply {
            text = "Help draft replies from text I explicitly share"
            setTextColor(android.graphics.Color.WHITE)
            isChecked = WhatsAppGroupAssistantPreferences.repliesEnabled(this@MainActivity, groupName)
        }
        val announcements = android.widget.CheckBox(this).apply {
            text = "Allow me to prepare group announcements"
            setTextColor(android.graphics.Color.WHITE)
            isChecked = WhatsAppGroupAssistantPreferences.announcementsEnabled(this@MainActivity, groupName)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(uiLabel("Group: $groupName", 14f, android.graphics.Color.WHITE, true))
            addView(replies)
            addView(announcements)
            addView(uiLabel(
                "Approval is stored on this device. J.A.R.V.I.S. does not read complete group history, private databases, or notification bodies. In the Full Control build, it may inspect text currently visible on this approved group's screen only when you explicitly request help; you can also share selected text. You review every draft and send manually.",
                11f, 0xFF9CB4DC.toInt()
            ).apply { setPadding(0, dp(8), 0, 0) })
        }
        AlertDialog.Builder(this)
            .setTitle("Approve group assistant")
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Revoke approval") { _, _ ->
                WhatsAppGroupAssistantPreferences.revoke(this, groupName)
                renderWhatsAppPage()
            }
            .setPositiveButton("Save approval") { _, _ ->
                val approved = replies.isChecked || announcements.isChecked
                WhatsAppGroupAssistantPreferences.setApproval(
                    this, groupName, approved, replies.isChecked, announcements.isChecked
                )
                Toast.makeText(this,
                    if (approved) "Group assistant approval saved." else "Group assistant approval disabled.",
                    Toast.LENGTH_SHORT).show()
                renderWhatsAppPage()
            }
            .show()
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
        val background = android.graphics.Color.rgb(2, 5, 19)
        window.statusBarColor = background
        window.navigationBarColor = background
        window.decorView.systemUiVisibility = 0

        rootFrame = android.widget.FrameLayout(this)
        backgroundScene = SpaceSceneView(this)
        rootFrame.addView(backgroundScene, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val brandMark = TextView(this).apply {
            text = "A"
            textSize = 28f
            gravity = android.view.Gravity.CENTER
            setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD))
            setTextColor(android.graphics.Color.rgb(93, 177, 255))
            this.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(android.graphics.Color.argb(35, 25, 105, 255))
                setStroke(dp(2), android.graphics.Color.rgb(45, 133, 255))
            }
        }
        header.addView(brandMark, LinearLayout.LayoutParams(dp(52), dp(52)))
        val brandText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(uiLabel("J.A.R.V.I.S.", 20f, android.graphics.Color.WHITE, true))
            addView(uiLabel("PERSONAL AI ASSISTANT", 9f, 0xFF9DB9E8.toInt(), true).apply {
                letterSpacing = 0.14f
                setPadding(0, dp(3), 0, 0)
            })
        }
        header.addView(brandText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val notificationsButton = headerIconButton("♧", "Notifications") {
            showNotifications()
        }
        header.addView(notificationsButton, LinearLayout.LayoutParams(dp(42), dp(44)).apply {
            rightMargin = dp(8)
        })
        menuButton = headerIconButton("☰", "Open menu") { showDashboardMenu(menuButton) }
        header.addView(menuButton, LinearLayout.LayoutParams(dp(48), dp(44)))
        shell.addView(header)

        pageHost = android.widget.FrameLayout(this)
        shell.addView(pageHost, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { topMargin = dp(8) })

        val bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            this.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(android.graphics.Color.argb(185, 3, 10, 31))
                setStroke(dp(1), android.graphics.Color.argb(100, 37, 104, 230))
            }
            setPadding(dp(4), dp(5), dp(4), dp(5))
        }
        val navItems = listOf(
            Triple("⌂", "Home", "home"),
            Triple("▦", "AI Tools", "tools"),
            Triple("◉", "Voice", "voice"),
            Triple("★", "What's New", "news"),
            Triple("☰", "Menu", "menu")
        )
        navItems.forEach { (icon, title, page) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(0, dp(5), 0, dp(5))
                setOnClickListener {
                    if (page == "menu") showDashboardMenu(this) else showPage(page)
                }
            }
            item.addView(uiLabel(icon, 22f, 0xFF63A9FF.toInt(), true).apply {
                gravity = android.view.Gravity.CENTER
            })
            item.addView(uiLabel(title, 10f, 0xFFD8E5FF.toInt()).apply {
                gravity = android.view.Gravity.CENTER
                setPadding(0, dp(2), 0, 0)
            })
            bottomNav.addView(item, LinearLayout.LayoutParams(0, dp(54), 1f))
        }
        shell.addView(bottomNav, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        rootFrame.addView(shell, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        setContentView(rootFrame)
        showPage("home")
    }

    private fun uiLabel(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = android.graphics.Typeface.create(
                "sans-serif", if (bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            )
        }

    private fun headerIconButton(symbol: String, description: String, onClick: () -> Unit): TextView =
        uiLabel(symbol, 25f, android.graphics.Color.WHITE, true).apply {
            gravity = android.view.Gravity.CENTER
            contentDescription = description
            isClickable = true
            isFocusable = true
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(android.graphics.Color.argb(55, 17, 49, 112))
                setStroke(dp(1), android.graphics.Color.argb(170, 40, 120, 255))
            }
            setOnClickListener { onClick() }
        }

    private fun glassPanel(): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(android.graphics.Color.argb(178, 4, 13, 38))
            setStroke(dp(1), android.graphics.Color.argb(95, 43, 111, 230))
        }

    private fun showPage(page: String) {
        currentPage = page
        pageHost.removeAllViews()
        when (page) {
            "home" -> renderHomePage()
            "chat" -> renderChatPage()
            "voice" -> renderVoicePage()
            "tools" -> renderToolsPage()
            "news" -> renderNewsPage()
            "control" -> renderControlAppsPage()
            "whatsapp" -> renderWhatsAppPage()
            "quick" -> renderQuickStartPage()
            "knowledge" -> renderKnowledgePage()
            else -> renderHomePage()
        }
    }

    private fun renderHomePage() {
        val scrollContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(22), dp(2), dp(18))
        }

        greetingTitle = uiLabel(currentGreeting(), 32f, android.graphics.Color.WHITE, false).apply {
            setShadowLayer(dp(12).toFloat(), 0f, 0f, 0xAA287CFF.toInt())
        }
        scrollContent.addView(greetingTitle)
        scrollContent.addView(uiLabel("Michael", 39f, 0xFF55B9FF.toInt(), true).apply {
            setPadding(0, dp(1), 0, 0)
            setShadowLayer(dp(18).toFloat(), 0f, 0f, 0xAA185CFF.toInt())
        })
        scrollContent.addView(uiLabel("Your assistant is ready.", 15f, 0xFFB9CCF6.toInt()).apply {
            setPadding(0, dp(12), 0, dp(30))
        })

        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassPanel()
            setPadding(dp(17), dp(16), dp(17), dp(15))
        }
        val statusHeading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(uiLabel("◉", 22f, 0xFF35B7FF.toInt(), true))
            addView(uiLabel("  System Status", 17f, android.graphics.Color.WHITE, true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(uiLabel("● ONLINE", 10f, 0xFF4BE6B2.toInt(), true))
        }
        statusCard.addView(statusHeading)
        statusCard.addView(uiLabel(systemStatusSummary(), 13f, 0xFFB7C9EB.toInt()).apply {
            setPadding(0, dp(13), 0, 0)
        })
        statusCard.addView(uiLabel(systemStatusDetails(), 12f, 0xFF86A7DA.toInt()).apply {
            setPadding(0, dp(7), 0, 0)
        })
        scrollContent.addView(statusCard)

        if (BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) {
            val phoneControlButton = Button(this).apply {
                text = "Open Phone Control Center"
                setOnClickListener {
                    startActivity(Intent(this@MainActivity, ControlCenterActivity::class.java))
                }
            }
            scrollContent.addView(phoneControlButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) })
        }

        val notifications = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassPanel()
            setPadding(dp(17), dp(15), dp(17), dp(16))
        }
        val notificationHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(uiLabel("♧  Notifications", 17f, android.graphics.Color.WHITE, true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(uiLabel("VIEW ALL  ›", 11f, 0xFF55B9FF.toInt(), true).apply {
                isClickable = true
                setOnClickListener { showNotifications() }
            })
        }
        notifications.addView(notificationHeader)
        notifications.addView(uiLabel("No new J.A.R.V.I.S. alerts", 13f, 0xFFB7C9EB.toInt()).apply {
            setPadding(0, dp(12), 0, 0)
        })
        scrollContent.addView(notifications, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) })

        val hint = uiLabel("Tap the menu to explore your assistant.", 12f, 0xFF8DA9D8.toInt()).apply {
            gravity = android.view.Gravity.CENTER
            setPadding(0, dp(26), 0, dp(10))
        }
        scrollContent.addView(hint)
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            addView(scrollContent)
            overScrollMode = ViewGroup.OVER_SCROLL_NEVER
        }
        pageHost.addView(scroll, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun currentGreeting(): String {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return when (hour) {
            in 5..11 -> "Good morning,"
            in 12..16 -> "Good afternoon,"
            in 17..21 -> "Good evening,"
            else -> "Good night,"
        }
    }

    private fun systemStatusSummary(): String {
        val manager = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        val memory = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val battery = (getSystemService(BATTERY_SERVICE) as android.os.BatteryManager)
            .getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        val connectivity = getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val network = connectivity.activeNetwork
        val online = network != null && connectivity.getNetworkCapabilities(network)
            ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        return "Battery $battery%   •   Network " + if (online) "connected" else "offline"
    }

    private fun systemStatusDetails(): String {
        val manager = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        val memory = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val usedPercent = if (memory.totalMem > 0L)
            (((memory.totalMem - memory.availMem).toDouble() / memory.totalMem) * 100).toInt()
        else 0
        val uptimeMinutes = android.os.SystemClock.elapsedRealtime() / 60_000L
        val hours = uptimeMinutes / 60L
        val minutes = uptimeMinutes % 60L
        return "Memory use $usedPercent%   •   Uptime ${hours}h ${minutes}m"
    }

    private fun showNotifications() {
        android.app.AlertDialog.Builder(this)
            .setTitle("Notifications")
            .setMessage("No new J.A.R.V.I.S. alerts. Assistant alerts and reminders will appear here.")
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showDashboardMenu(anchor: View) {
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassPanel()
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val entries = listOf(
            "▦   Control Apps" to "control",
            "◉   WhatsApp Assistant" to "whatsapp",
            "ϟ   Quick Start" to "quick",
            "⚙   Settings" to "settings",
            "✦   Configure AI" to "configure",
            "◈   AI Engine Modes" to "engine",
            "▤   Chat with J.A.R.V.I.S." to "chat",
            "✧   Knowledge Library" to "knowledge"
        ) + if (BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) {
            listOf("▣   File Control" to "files")
        } else {
            emptyList()
        }
        entries.forEach { (title, destination) ->
            val row = uiLabel(title, 14f, android.graphics.Color.WHITE).apply {
                setPadding(dp(12), dp(13), dp(12), dp(13))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    popupMenu?.dismiss()
                    when (destination) {
                        "settings" -> launchSettings(false)
                        "configure" -> configureAi()
                        "engine" -> AiEngineSettingsDialog.show(this@MainActivity)
                        "files" -> startActivity(Intent(this@MainActivity, FileControlActivity::class.java))
                        else -> showPage(destination)
                    }
                }
            }
            menu.addView(row)
        }
        popupMenu?.dismiss()
        popupMenu = android.widget.PopupWindow(menu, dp(252), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            elevation = dp(18).toFloat()
            isOutsideTouchable = true
            showAsDropDown(anchor, -dp(205), dp(7), android.view.Gravity.END)
        }
    }

    private fun formattedConversationHistory(): String =
        AssistantConversationStore.recall(this).joinToString("\n\n") { turn ->
            (if (turn.role == "user") "You" else "J.A.R.V.I.S.") + ": " + turn.content
        }.ifBlank { "J.A.R.V.I.S.: Hello. What would you like to work on?" }

    private fun renderChatPage() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(18), 0, dp(8))
        }
        page.addView(uiLabel("Chat with J.A.R.V.I.S.", 25f, android.graphics.Color.WHITE, true))
        page.addView(uiLabel("Text conversation", 13f, 0xFF9EB8E8.toInt()).apply {
            setPadding(0, dp(5), 0, dp(15))
        })
        transcript = uiLabel(formattedConversationHistory(), 14f, android.graphics.Color.WHITE).apply {
            setLineSpacing(dp(6).toFloat(), 1f)
            setPadding(dp(15), dp(15), dp(15), dp(15))
            background = glassPanel()
        }
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(transcript)
        }
        page.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { bottomMargin = dp(12) })

        commandInput = EditText(this).apply {
            hint = "Write a message…"
            setHintTextColor(0xFF8FAAD8.toInt())
            setTextColor(android.graphics.Color.WHITE)
            textSize = 15f
            maxLines = 4
            setPadding(dp(15), dp(12), dp(15), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(android.graphics.Color.argb(205, 8, 25, 58))
                setStroke(dp(1), 0xFF2867C7.toInt())
            }
        }
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        composer.addView(commandInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        composer.addView(headerIconButton("➤", "Send message") {
            val text = commandInput.text.toString().trim()
            if (text.isNotBlank()) handleCommand(text)
        }, LinearLayout.LayoutParams(dp(52), dp(52)).apply { leftMargin = dp(8) })
        page.addView(composer)
        pageHost.addView(page, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }


    private fun renderKnowledgePage() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(18), 0, dp(8))
        }
        page.addView(uiLabel("Knowledge Library", 25f, android.graphics.Color.WHITE, true))
        page.addView(uiLabel(
            "Save notes and text files here. J.A.R.V.I.S. retrieves relevant passages when answering.",
            13f, 0xFF9EB8E8.toInt()
        ).apply { setPadding(0, dp(6), 0, dp(14)) })

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val addNote = android.widget.Button(this).apply {
            text = "Add note"
            setOnClickListener { showKnowledgeNoteDialog() }
        }
        val importFile = android.widget.Button(this).apply {
            text = "Import TXT / MD"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "text/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "text/markdown", "text/x-markdown"))
                }
                try { startActivityForResult(intent, knowledgeImportRequestCode) }
                catch (_: Exception) { Toast.makeText(this@MainActivity, "No file picker is available.", Toast.LENGTH_LONG).show() }
            }
        }
        actions.addView(addNote, LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(8) })
        actions.addView(importFile, LinearLayout.LayoutParams(0, dp(48), 1f))
        page.addView(actions)

        val docs = KnowledgeLibrary.all(this)
        page.addView(uiLabel("${docs.size} saved source(s)", 13f, 0xFF75B9FF.toInt(), true).apply {
            setPadding(0, dp(16), 0, dp(8))
        })
        if (docs.isEmpty()) {
            page.addView(uiLabel("Your library is empty. Add a note or import a TXT/Markdown file to get started.",
                13f, 0xFFB3C7EC.toInt()).apply { setPadding(0, dp(8), 0, 0) })
        } else {
            val list = android.widget.ScrollView(this)
            val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            docs.forEach { doc ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = glassPanel()
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }
                val heading = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    addView(uiLabel(doc.title, 15f, android.graphics.Color.WHITE, true).apply {
                        isClickable = true
                        setOnClickListener { showKnowledgeNoteDialog(doc) }
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(uiLabel("DELETE", 11f, 0xFFFF9A9A.toInt(), true).apply {
                        isClickable = true
                        setOnClickListener {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Delete source?")
                                .setMessage("J.A.R.V.I.S. will no longer retrieve information from \"${doc.title}\".")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Delete") { _, _ ->
                                    KnowledgeLibrary.delete(this@MainActivity, doc.id)
                                    showPage("knowledge")
                                }.show()
                        }
                    })
                }
                card.addView(heading)
                card.addView(uiLabel("${doc.content.length} characters • updated " +
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(doc.updatedAt)),
                    11f, 0xFF8FAAD8.toInt()).apply { setPadding(0, dp(6), 0, 0) })
                rows.addView(card, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(9) })
            }
            list.addView(rows)
            page.addView(list, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ).apply { topMargin = dp(4) })
        }
        pageHost.addView(page, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun showKnowledgeNoteDialog(existing: KnowledgeLibrary.Document? = null) {
        val titleField = EditText(this).apply {
            hint = "Note title"
            setSingleLine(true)
            setText(existing?.title.orEmpty())
        }
        val bodyField = EditText(this).apply {
            hint = "Write knowledge for J.A.R.V.I.S.…"
            minLines = 6
            gravity = android.view.Gravity.TOP
            setText(existing?.content.orEmpty())
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(6), dp(18), 0)
            addView(titleField)
            addView(bodyField, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(180)
            ).apply { topMargin = dp(8) })
        }
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Add knowledge note" else "Edit knowledge source")
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                try {
                    KnowledgeLibrary.save(this, titleField.text.toString(), bodyField.text.toString(), existing?.id)
                    Toast.makeText(this, "Knowledge saved on this device.", Toast.LENGTH_SHORT).show()
                    showPage("knowledge")
                } catch (error: Exception) {
                    Toast.makeText(this, error.message ?: "Could not save note.", Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun renderVoicePage() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding(dp(18), dp(28), dp(18), dp(28))
        }
        page.addView(uiLabel("J.A.R.V.I.S. VOICE", 12f, 0xFF68B8FF.toInt(), true).apply {
            letterSpacing = 0.18f
        })
        page.addView(uiLabel("Talk naturally.", 30f, android.graphics.Color.WHITE, true).apply {
            setPadding(0, dp(10), 0, dp(8))
        })
        page.addView(uiLabel("Start voice mode when you're ready. Your microphone is not used until you tap the button.",
            14f, 0xFFB3C7EC.toInt()).apply {
            gravity = android.view.Gravity.CENTER
            setPadding(dp(10), 0, dp(10), dp(28))
        })
        val mic = headerIconButton("◉", "Start voice assistant") { startVoiceInput() }
        page.addView(mic, LinearLayout.LayoutParams(dp(116), dp(116)))
        page.addView(uiLabel("TAP TO SPEAK", 11f, 0xFF83B8FF.toInt(), true).apply {
            gravity = android.view.Gravity.CENTER
            setPadding(0, dp(18), 0, dp(10))
        })
        page.addView(uiLabel(
            if (BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED)
                "Your floating assistant can be enabled through the app-assistance settings."
            else "Floating cross-app assistance is available only in the full-control build and requires explicit Android Accessibility activation.",
            12f, 0xFF91A9D1.toInt()
        ).apply { gravity = android.view.Gravity.CENTER })
        pageHost.addView(page, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun renderToolsPage() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(22), 0, 0)
        }
        page.addView(uiLabel("AI Tools", 27f, android.graphics.Color.WHITE, true))
        page.addView(uiLabel("Choose a workspace.", 14f, 0xFF9DB8E7.toInt()).apply {
            setPadding(0, dp(5), 0, dp(20))
        })
        addDashboardAction(page, "Live Vision", "See through your camera and talk to J.A.R.V.I.S.") {
            startActivity(Intent(this, VisionActivity::class.java))
        }
        addDashboardAction(page, "Control Apps", "Open supported apps on your phone") { showPage("control") }
        addDashboardAction(page, "WhatsApp Assistant", "Open WhatsApp assistance settings") { showPage("whatsapp") }
        addDashboardAction(page, "Quick Start", "Set up your assistant") { showPage("quick") }
        addDashboardAction(page, "Text Chat", "Open your normal text conversation") { showPage("chat") }
        addDashboardAction(page, "Knowledge Library", "Add notes and reference files for J.A.R.V.I.S.") { showPage("knowledge") }
        addDashboardAction(page, "Configure AI", "Choose and configure an AI provider") { configureAi() }
        addDashboardAction(page, "AI Engine Modes", "Select local, self-hosted cloud, or hybrid routing") { AiEngineSettingsDialog.show(this) }
        pageHost.addView(page, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun addDashboardAction(parent: LinearLayout, title: String, subtitle: String, action: () -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassPanel()
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            setOnClickListener { action() }
            addView(uiLabel(title, 16f, android.graphics.Color.WHITE, true))
            addView(uiLabel(subtitle, 12f, 0xFF9DB8E7.toInt()).apply { setPadding(0, dp(5), 0, 0) })
        }
        parent.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) })
    }

    private fun renderNewsPage() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        page.addView(uiLabel("What's New", 27f, android.graphics.Color.WHITE, true))
        page.addView(uiLabel("Product updates and new capabilities will appear here.", 14f, 0xFF9DB8E7.toInt()).apply {
            gravity = android.view.Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        pageHost.addView(page, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun renderControlAppsPage() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(18), 0, 0)
        }
        page.addView(uiLabel("Control Apps", 26f, android.graphics.Color.WHITE, true))
        page.addView(uiLabel("Open an installed app.", 13f, 0xFF9DB8E7.toInt()).apply {
            setPadding(0, dp(5), 0, dp(15))
        })
        knownPackages.keys.distinct().forEach { name ->
            addDashboardAction(page, name.replaceFirstChar { it.uppercase() }, "Open app") {
                val result = openApp(name)
                if (result.isNotBlank()) Toast.makeText(this, result, Toast.LENGTH_SHORT).show()
            }
        }
        pageHost.addView(android.widget.ScrollView(this).apply { addView(page) },
            android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun renderWhatsAppPage() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(18), 0, dp(20))
        }
        page.addView(uiLabel("WhatsApp Assistant", 25f, android.graphics.Color.WHITE, true))
        page.addView(uiLabel("Text-first assistance for contacts and groups you select.", 13f, 0xFF9DB8E7.toInt()).apply {
            setPadding(0, dp(6), 0, dp(14))
        })

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassPanel()
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        page.addView(controls)
        controls.addView(android.widget.CheckBox(this).apply {
            text = "Enable WhatsApp AI assistance"
            setTextColor(android.graphics.Color.WHITE)
            isChecked = WhatsAppAutonomyPreferences.isAutonomyEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, enabled ->
                WhatsAppAutonomyPreferences.setAutonomyEnabled(this@MainActivity, enabled)
                Toast.makeText(
                    this@MainActivity,
                    if (enabled) "WhatsApp AI assistance enabled. Individual targets still need approval."
                    else "WhatsApp AI assistance disabled.",
                    Toast.LENGTH_LONG
                ).show()
            }
        })
        controls.addView(uiLabel(
            "AI only inspects the visible WhatsApp screen when you explicitly request help in a uniquely matched, approved chat. Notification message bodies are never read. You review every draft and tap Send yourself.",
            12f, 0xFF9CB4DC.toInt()
        ).apply { setPadding(0, dp(4), 0, dp(10)) })

        fun actionButton(label: String, action: () -> Unit) {
            controls.addView(Button(this).apply {
                text = label
                isAllCaps = false
                setTextColor(android.graphics.Color.WHITE)
                background = glassPanel()
                setOnClickListener { action() }
            }, fullWidthButton())
        }
        actionButton("Import phone contacts") { requestWhatsAppDirectoryContactImport() }
        actionButton("Add contact to directory") { showWhatsAppDirectoryEditor("contact") }
        actionButton("Add group to directory") { showWhatsAppDirectoryEditor("group") }
        actionButton("Refresh conversation directory") { renderWhatsAppPage() }
        actionButton("Create bulk message campaign") { showWhatsAppBulkCampaignCreator() }
        actionButton("Prepare group announcement") { showWhatsAppBulkCampaignCreator(onlyApprovedGroups = true) }
        renderWhatsAppBulkCampaigns(controls)

        actionButton("Create multi-chat review queue") { showWhatsAppReviewQueueCreator() }
        actionButton(if (WhatsAppEngagementQueueStore.isPaused(this)) "Resume review queue" else "Pause review queue") {
            val paused = !WhatsAppEngagementQueueStore.isPaused(this)
            WhatsAppEngagementQueueStore.setPaused(this, paused)
            Toast.makeText(this, if (paused) "Review queue paused." else "Review queue resumed. Each reply still needs your approval.", Toast.LENGTH_LONG).show()
            renderWhatsAppPage()
        }
        val reviewQueue = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassPanel()
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        reviewQueue.addView(uiLabel("Multi-chat task queue", 16f, android.graphics.Color.WHITE, true))
        reviewQueue.addView(uiLabel(
            "Work through selected contacts and groups one at a time. Jarvis can prepare drafts; you review and send manually.",
            11f, 0xFF9CB4DC.toInt()
        ).apply { setPadding(0, dp(5), 0, dp(9)) })
        val queuedTasks = WhatsAppEngagementQueueStore.list(this)
        if (queuedTasks.isEmpty()) {
            reviewQueue.addView(uiLabel("No queued conversations yet.", 12f, 0xFFB5C8E9.toInt()))
        } else {
            queuedTasks.forEach { task ->
                val taskRow = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(8), 0, dp(8))
                }
                taskRow.addView(uiLabel(
                    "${task.kind.uppercase(Locale.ROOT)} · ${task.targetName} · ${task.status.replace('_', ' ').uppercase(Locale.ROOT)}",
                    12f, android.graphics.Color.WHITE, true
                ))
                taskRow.addView(uiLabel(task.objective, 11f, 0xFFB5C8E9.toInt()).apply {
                    setPadding(0, dp(3), 0, dp(5))
                })
                val taskActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                taskActions.addView(Button(this@MainActivity).apply {
                    text = "Open"
                    isAllCaps = false
                    isEnabled = task.status == "needs_review" && !WhatsAppEngagementQueueStore.isPaused(this@MainActivity)
                    setOnClickListener {
                        val service = AssistantAccessibilityService.activeService
                        val message = if (service == null) "Enable My Android AI in Accessibility settings first."
                            else service.openWhatsAppConversationFromUi(task.targetName)
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                    }
                })
                taskActions.addView(Button(this@MainActivity).apply {
                    text = "Reviewed"
                    isAllCaps = false
                    isEnabled = task.status == "needs_review"
                    setOnClickListener {
                        WhatsAppEngagementQueueStore.updateStatus(this@MainActivity, task.id, "reviewed")
                        renderWhatsAppPage()
                    }
                })
                taskActions.addView(Button(this@MainActivity).apply {
                    text = "Skip"
                    isAllCaps = false
                    isEnabled = task.status == "needs_review"
                    setOnClickListener {
                        WhatsAppEngagementQueueStore.updateStatus(this@MainActivity, task.id, "skipped")
                        renderWhatsAppPage()
                    }
                })
                taskRow.addView(taskActions)
                reviewQueue.addView(taskRow)
            }
        }
        page.addView(reviewQueue, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        val directory = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassPanel()
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        directory.addView(uiLabel("Conversation directory", 16f, android.graphics.Color.WHITE, true))
        directory.addView(uiLabel(
            "Contacts imported only after permission; groups are added manually because WhatsApp does not expose group membership through a supported public API.",
            11f, 0xFF9CB4DC.toInt()
        ).apply { setPadding(0, dp(5), 0, dp(10)) })
        val directoryTargets = WhatsAppTargetStore.list(this)
        if (directoryTargets.isEmpty()) {
            directory.addView(uiLabel("No saved contacts or groups yet.", 12f, 0xFFB5C8E9.toInt()))
        } else {
            directoryTargets.forEach { target ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(0, dp(7), 0, dp(7))
                }
                row.addView(uiLabel(
                    (if (target.kind == "group") "GROUP  ·  " else "CONTACT  ·  ") + target.name,
                    12f, android.graphics.Color.WHITE, true
                ), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                val campaignAllowed = WhatsAppBulkCampaignStore.recipientKey(target.kind, target.name)
                    ?.let { it in WhatsAppBulkCampaignStore.optedInRecipients(this) } == true
                row.addView(Button(this).apply {
                    text = if (campaignAllowed) "Campaign ✓" else "Campaign opt-in"
                    isAllCaps = false
                    setOnClickListener {
                        if (campaignAllowed) {
                            WhatsAppBulkCampaignStore.setRecipientOptIn(this@MainActivity, target.kind, target.name, false)
                        } else {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Confirm recipient consent")
                                .setMessage("Only enable campaigns for people or groups that have agreed to receive this type of message. This records your confirmation; it does not verify consent.")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("They agreed") { _, _ ->
                                    WhatsAppBulkCampaignStore.setRecipientOptIn(this@MainActivity, target.kind, target.name, true)
                                    renderWhatsAppPage()
                                }.show()
                        }
                        if (campaignAllowed) renderWhatsAppPage()
                    }
                })
                if (target.kind == "group") {
                    row.addView(Button(this).apply {
                        text = if (WhatsAppGroupAssistantPreferences.isApproved(this@MainActivity, target.name)) "Group modes ✓" else "Approve group"
                        isAllCaps = false
                        setOnClickListener { showWhatsAppGroupAssistantSettings(target.name) }
                    })
                } else {
                    row.addView(Button(this).apply {
                        text = if (WhatsAppAutonomyPreferences.allowedContacts(this@MainActivity).any { it.equals(target.name, ignoreCase = true) }) "AI access ✓" else "Approve AI"
                        isAllCaps = false
                        setOnClickListener { showWhatsAppContactAssistantSettings(target.name) }
                    })
                }
                row.addView(Button(this).apply {
                    text = "Open"
                    isAllCaps = false
                    setOnClickListener {
                        val service = AssistantAccessibilityService.activeService
                        val result = if (service == null) {
                            "Enable My Android AI in Android Accessibility settings first."
                        } else service.openWhatsAppConversationFromUi(target.name)
                        Toast.makeText(this@MainActivity, result, Toast.LENGTH_LONG).show()
                    }
                })
                row.addView(Button(this).apply {
                    text = "×"
                    contentDescription = "Remove ${target.name}"
                    setOnClickListener {
                        WhatsAppTargetStore.remove(this@MainActivity, target.name)
                        if (target.kind == "group") {
                            WhatsAppGroupAssistantPreferences.revoke(this@MainActivity, target.name)
                        }
                        val current = if (target.kind == "group") {
                            WhatsAppAutonomyPreferences.allowedGroups(this@MainActivity)
                        } else {
                            WhatsAppAutonomyPreferences.allowedContacts(this@MainActivity)
                        }
                        val updated = current - target.name.lowercase(Locale.ROOT)
                        if (target.kind == "group") {
                            WhatsAppAutonomyPreferences.setAllowedGroups(this@MainActivity, updated)
                        } else {
                            WhatsAppAutonomyPreferences.setAllowedContacts(this@MainActivity, updated)
                        }
                        renderWhatsAppPage()
                    }
                })
                directory.addView(row)
            }
        }
        page.addView(directory, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })
        actionButton("Manage notification metadata access") {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Open Android Settings and search for Notification access.", Toast.LENGTH_LONG).show()
            }
        }

        controls.addView(uiLabel(
            "AI suggestions are generated only when you explicitly request them. Notification text is not sent to AI, and no message is sent automatically.",
            11f, 0xFF9CB4DC.toInt()
        ).apply { setPadding(0, dp(3), 0, dp(8)) })

        val thinking = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassPanel()
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        thinking.addView(uiLabel("Text-only thinking mode", 16f, android.graphics.Color.WHITE, true))
        thinking.addView(uiLabel(
            "User-requested text suggestions may use your configured AI provider. Review the recipient and wording yourself; no audio or automatic sending is performed.",
            12f, 0xFFB5C8E9.toInt()
        ).apply { setPadding(0, dp(8), 0, 0) })
        page.addView(thinking, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        val boundary = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassPanel()
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        boundary.addView(uiLabel("How this integration works", 15f, android.graphics.Color.WHITE, true))
        boundary.addView(uiLabel(
            "Notification bodies are not read and RemoteInput replies are disabled. Saved contacts and groups are shortcuts for opening chats. In the Full Control build, after you open an approved conversation, Jarvis can inspect text currently exposed on that screen when you explicitly request a suggestion, then prepare a draft for your review. You send manually. It does not access WhatsApp's private chat database or complete chat history.",
            12f, 0xFFB5C8E9.toInt()
        ).apply { setPadding(0, dp(7), 0, 0) })
        page.addView(boundary, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        pageHost.addView(android.widget.ScrollView(this).apply {
            addView(page)
            isFillViewport = true
        }, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }


    private fun showWhatsAppBulkCampaignCreator(onlyApprovedGroups: Boolean = false) {
        val targets = WhatsAppTargetStore.list(this).filter { target ->
            !onlyApprovedGroups || (target.kind == "group" &&
                WhatsAppGroupAssistantPreferences.announcementsEnabled(this, target.name))
        }
        if (targets.isEmpty()) {
            Toast.makeText(this,
                if (onlyApprovedGroups) "Approve a group and enable announcement mode first."
                else "Add contacts or groups first.",
                Toast.LENGTH_LONG).show()
            return
        }
        val optedIn = WhatsAppBulkCampaignStore.optedInRecipients(this)
        val eligible = targets.filter {
            WhatsAppBulkCampaignStore.recipientKey(it.kind, it.name) in optedIn &&
                (!onlyApprovedGroups || WhatsAppGroupAssistantPreferences.announcementsEnabled(this, it.name))
        }
        if (eligible.isEmpty()) {
            Toast.makeText(this, "First record campaign consent for the recipients who agreed to receive messages.", Toast.LENGTH_LONG).show()
            return
        }
        if (eligible.size > WhatsAppBulkCampaignStore.MAX_RECIPIENTS) {
            Toast.makeText(this, "Select no more than ${WhatsAppBulkCampaignStore.MAX_RECIPIENTS} recipients per campaign.", Toast.LENGTH_LONG).show()
        }

        val messageField = EditText(this).apply {
            hint = "Write the message"
            minLines = 3
            maxLines = 7
            gravity = android.view.Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val checks = mutableListOf<Pair<WhatsAppTargetStore.Target, android.widget.CheckBox>>()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(uiLabel(if (onlyApprovedGroups) "Choose approved groups with announcement mode enabled and campaign consent recorded." else "Choose up to ${WhatsAppBulkCampaignStore.MAX_RECIPIENTS} opted-in recipients.", 12f, 0xFF9CB4DC.toInt()))
            addView(messageField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            })
            eligible.forEach { target ->
                val check = android.widget.CheckBox(this@MainActivity).apply {
                    text = "${target.kind.uppercase(Locale.ROOT)} · ${target.name}"
                    setTextColor(android.graphics.Color.WHITE)
                }
                checks.add(target to check)
                addView(check)
            }
        }
        AlertDialog.Builder(this)
            .setTitle(if (onlyApprovedGroups) "New group announcement" else "New WhatsApp campaign")
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Preview") { _, _ ->
                val selected = checks.filter { it.second.isChecked }.map { it.first }
                val message = WhatsAppBulkCampaignStore.normalizeMessage(messageField.text.toString())
                if (selected.isEmpty() || selected.size > WhatsAppBulkCampaignStore.MAX_RECIPIENTS || message == null) {
                    Toast.makeText(this, "Choose 1–${WhatsAppBulkCampaignStore.MAX_RECIPIENTS} recipients and enter a message (max 2,000 characters).", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val campaign = WhatsAppBulkCampaignStore.createDraft(this, selected, message)
                if (campaign == null) {
                    Toast.makeText(this, "Campaign not created. Check consent, recipient limit, or recent duplicate messages.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                AlertDialog.Builder(this)
                    .setTitle("Review campaign")
                    .setMessage("Recipients (${campaign.recipients.size}):\n" +
                        campaign.recipients.joinToString("\n") { "• ${it.kind}: ${it.displayName}" } +
                        "\n\nExact message:\n\n${campaign.message}\n\nNothing has been sent. Confirming only unlocks the manual, one-recipient-at-a-time workflow.")
                    .setNegativeButton("Keep as draft", null)
                    .setPositiveButton("Confirm campaign") { _, _ ->
                        if (WhatsAppBulkCampaignStore.confirm(this, campaign.id)) {
                            Toast.makeText(this, "Campaign confirmed. Each message still requires your manual send.", Toast.LENGTH_LONG).show()
                            renderWhatsAppPage()
                        }
                    }.show()
            }.show()
    }

    private fun renderWhatsAppBulkCampaigns(parent: LinearLayout) {
        val campaigns = WhatsAppBulkCampaignStore.list(this)
        if (campaigns.isEmpty()) return
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassPanel()
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        panel.addView(uiLabel("Bulk message campaigns", 16f, android.graphics.Color.WHITE, true))
        campaigns.forEach { campaign ->
            val completed = campaign.recipients.count { it.status != WhatsAppBulkCampaignStore.RecipientStatus.PENDING }
            panel.addView(uiLabel(
                "${campaign.status.name} · $completed/${campaign.recipients.size} processed",
                11f, 0xFF9CB4DC.toInt()
            ).apply { setPadding(0, dp(5), 0, dp(4)) })
            panel.addView(uiLabel(campaign.message, 12f, android.graphics.Color.WHITE))
            if (campaign.status == WhatsAppBulkCampaignStore.CampaignStatus.CONFIRMED) {
                campaign.recipients.filter { it.status == WhatsAppBulkCampaignStore.RecipientStatus.PENDING }.forEach { recipient ->
                    val recipientRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                    }
                    recipientRow.addView(uiLabel("${recipient.kind.uppercase(Locale.ROOT)} · ${recipient.displayName}", 11f, android.graphics.Color.WHITE),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    recipientRow.addView(Button(this).apply {
                        text = "Open & copy"
                        isAllCaps = false
                        setOnClickListener {
                            val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("WhatsApp campaign message", campaign.message))
                            val service = AssistantAccessibilityService.activeService
                            val result = if (service == null) "Enable the accessibility service, then open the selected chat manually."
                                else service.openWhatsAppConversationFromUi(recipient.displayName)
                            Toast.makeText(this@MainActivity, "Message copied. $result Paste and send manually only if the chat is correct.", Toast.LENGTH_LONG).show()
                        }
                    })
                    recipientRow.addView(Button(this).apply {
                        text = "Sent"
                        isAllCaps = false
                        setOnClickListener {
                            WhatsAppBulkCampaignStore.markOwnerSent(this@MainActivity, campaign.id, recipient.key)
                            renderWhatsAppPage()
                        }
                    })
                    recipientRow.addView(Button(this).apply {
                        text = "Skip"
                        isAllCaps = false
                        setOnClickListener {
                            WhatsAppBulkCampaignStore.skipRecipient(this@MainActivity, campaign.id, recipient.key)
                            renderWhatsAppPage()
                        }
                    })
                    panel.addView(recipientRow)
                }
                panel.addView(Button(this).apply {
                    text = "Cancel remaining recipients"
                    isAllCaps = false
                    setOnClickListener {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Cancel campaign?")
                            .setMessage("All remaining recipients will be cancelled. No further campaign actions will be available.")
                            .setNegativeButton("Keep campaign", null)
                            .setPositiveButton("Cancel campaign") { _, _ ->
                                WhatsAppBulkCampaignStore.cancel(this@MainActivity, campaign.id)
                                renderWhatsAppPage()
                            }.show()
                    }
                })
            }
            if (campaign.status == WhatsAppBulkCampaignStore.CampaignStatus.DRAFT) {
                panel.addView(Button(this).apply {
                    text = "Cancel draft"
                    isAllCaps = false
                    setOnClickListener {
                        WhatsAppBulkCampaignStore.cancel(this@MainActivity, campaign.id)
                        renderWhatsAppPage()
                    }
                })
            }
        }
        parent.addView(panel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })
    }

    private fun showWhatsAppReviewQueueCreator() {
        val targets = WhatsAppTargetStore.list(this)
        if (targets.isEmpty()) {
            Toast.makeText(this, "Add or import contacts and add group names first.", Toast.LENGTH_LONG).show()
            return
        }
        val labels = targets.map { "${if (it.kind == "group") "GROUP" else "CONTACT"} · ${it.name}" }.toTypedArray()
        val selected = BooleanArray(targets.size)
        AlertDialog.Builder(this)
            .setTitle("Select conversations")
            .setMultiChoiceItems(labels, selected) { _, which, checked -> selected[which] = checked }
            .setPositiveButton("Next") { _, _ ->
                val chosen = targets.filterIndexed { index, _ -> selected[index] }
                if (chosen.isEmpty()) {
                    Toast.makeText(this, "Select at least one conversation.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val objectiveField = EditText(this).apply {
                    hint = "Task goal, e.g. answer questions about the school meeting"
                    minLines = 2
                    maxLines = 3
                }
                AlertDialog.Builder(this)
                    .setTitle("Set task goal")
                    .setMessage("This objective is attached separately to each selected conversation.")
                    .setView(objectiveField)
                    .setPositiveButton("Create queue") { _, _ ->
                        val objective = objectiveField.text.toString().trim()
                        if (objective.length !in 4..240) {
                            Toast.makeText(this, "Enter a task goal between 4 and 240 characters.", Toast.LENGTH_LONG).show()
                        } else if (WhatsAppEngagementQueueStore.createBatch(this, chosen, objective)) {
                            Toast.makeText(this, "Added ${chosen.size} conversations to the review queue.", Toast.LENGTH_LONG).show()
                            renderWhatsAppPage()
                        } else {
                            Toast.makeText(this, "Queue is full or could not be saved.", Toast.LENGTH_LONG).show()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private var pendingDirectoryImport = false

    private fun showWhatsAppDirectoryEditor(kind: String) {
        val field = EditText(this).apply {
            hint = if (kind == "group") "Exact WhatsApp group name" else "Contact name"
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle(if (kind == "group") "Add WhatsApp group" else "Add contact")
            .setMessage("This saves the display name on this device. It does not verify WhatsApp membership.")
            .setView(field)
            .setPositiveButton("Save") { _, _ ->
                val name = field.text.toString().trim()
                if (WhatsAppTargetStore.save(this, name, kind)) {
                    Toast.makeText(this, "Saved $kind: $name", Toast.LENGTH_SHORT).show()
                    renderWhatsAppPage()
                } else Toast.makeText(this, "Enter a valid name (2–80 characters).", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun requestWhatsAppDirectoryContactImport() {
        if (!BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) {
            Toast.makeText(this, "Contact import is available in the opt-in full-control build.", Toast.LENGTH_LONG).show()
            return
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            pendingDirectoryImport = true
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), contactsPermissionRequestCode)
            return
        }
        importWhatsAppDirectoryContacts()
    }

    private fun importWhatsAppDirectoryContacts() {
        pendingDirectoryImport = false
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return
        var imported = 0
        try {
            val projection = arrayOf(ContactsContract.Contacts.DISPLAY_NAME)
            contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                projection,
                "${ContactsContract.Contacts.DISPLAY_NAME} IS NOT NULL",
                null,
                "${ContactsContract.Contacts.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME)
                while (cursor.moveToNext() && imported < 250) {
                    val name = cursor.getString(nameIndex).orEmpty().trim()
                    if (name.length in 2..80 && WhatsAppTargetStore.save(this, name, "contact")) imported++
                }
            }
        } catch (_: SecurityException) {
            Toast.makeText(this, "Contacts permission was not available. Nothing was imported.", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "Imported $imported contact names locally. This does not verify who uses WhatsApp.", Toast.LENGTH_LONG).show()
        renderWhatsAppPage()
    }

    private fun showWhatsAppTargetEditor(isGroup: Boolean) {
        val field = EditText(this).apply {
            hint = if (isGroup) "Exact WhatsApp group name" else "Exact WhatsApp contact/chat name"
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle(if (isGroup) "Approve a WhatsApp group" else "Approve a WhatsApp contact")
            .setMessage("Enter the chat name exactly as it appears in WhatsApp notifications. The assistant will only process approved names.")
            .setView(field)
            .setPositiveButton("Add") { _, _ ->
                val name = field.text.toString().trim()
                if (name.isNotBlank()) {
                    val current = if (isGroup) WhatsAppAutonomyPreferences.allowedGroups(this)
                        else WhatsAppAutonomyPreferences.allowedContacts(this)
                    val updated = current + name
                    if (isGroup) WhatsAppAutonomyPreferences.setAllowedGroups(this, updated)
                    else WhatsAppAutonomyPreferences.setAllowedContacts(this, updated)
                    Toast.makeText(this, "Approved: $name", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showWhatsAppTargetManager(isGroup: Boolean) {
        val current = if (isGroup) WhatsAppAutonomyPreferences.allowedGroups(this)
            else WhatsAppAutonomyPreferences.allowedContacts(this)
        val items = current.sorted()
        if (items.isEmpty()) {
            Toast.makeText(this, "No approved " + if (isGroup) "groups yet." else "contacts yet.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Tap a name to remove it")
            .setItems(items.toTypedArray()) { _, which ->
                val updated = current - items[which]
                if (isGroup) WhatsAppAutonomyPreferences.setAllowedGroups(this, updated)
                else WhatsAppAutonomyPreferences.setAllowedContacts(this, updated)
                Toast.makeText(this, "Removed " + items[which], Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun renderQuickStartPage() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(22), 0, 0)
        }
        page.addView(uiLabel("Quick Start", 27f, android.graphics.Color.WHITE, true))
        page.addView(uiLabel("Get J.A.R.V.I.S. ready.", 14f, 0xFF9DB8E7.toInt()).apply {
            setPadding(0, dp(5), 0, dp(20))
        })
        addDashboardAction(page, "1. Configure AI", "Connect a supported provider key stored on this device") { configureAi() }
        addDashboardAction(page, "2. Try text chat", "Send your first message") { showPage("chat") }
        addDashboardAction(page, "3. Try voice", "Start Android speech recognition when you tap") { showPage("voice") }
        if (BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) {
            addDashboardAction(page, "4. Enable app assistance", "Review and activate Android Accessibility manually") {
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        pageHost.addView(page, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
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
            } else if (!AiEngineRouter.canHandle(this)) {
                transcript.text = "Assistant: Configure a supported AI engine in AI Engine Modes first."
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
                if (!AiEngineRouter.canHandle(this)) {
                    "Configure an AI engine in AI Engine Modes first."
                } else {
                    askAi(command.argument)
                    "Thinking… I'll reply here when the AI responds."
                }
            }
        }
        transcript.text = "You: $raw\n\nAssistant: $response"
        if (command.action !in setOf("whatsapp_draft", "whatsapp_contact_draft")) {
            textToSpeech?.speak(response, TextToSpeech.QUEUE_FLUSH, null, "assistant-response")
        }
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
        if (!AiEngineRouter.canHandle(this)) {
            transcript.text = "Assistant: Configure an AI engine before asking me to build an AI plan."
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
        AiEngineRouter.ask(this, prompt) { result ->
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
        if (!AiEngineRouter.canHandle(this)) {
            runOnUiThread {
                transcript.text = "Assistant: Configure an AI engine in AI Engine Modes first."
            }
            return
        }
        val history = if (AssistantConversationStore.isAiContextEnabled(this)) {
            AssistantConversationStore.recall(this)
        } else {
            emptyList()
        }
        val requestPrompt = AssistantConversationContext.withHistory(prompt, history)
        AiEngineRouter.ask(this, requestPrompt) { result ->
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
        if (requestCode == knowledgeImportRequestCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val title = contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (cursor.moveToFirst() && nameIndex >= 0) cursor.getString(nameIndex) else null
                } ?: "Imported text"
                val text = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalStateException("Could not read the selected file.")
                KnowledgeLibrary.save(this, title, text)
                Toast.makeText(this, "Imported \"$title\" into your library. Same-name sources are updated.", Toast.LENGTH_LONG).show()
                if (currentPage == "knowledge") showPage("knowledge")
            } catch (error: Exception) {
                Toast.makeText(this, error.message ?: "Import failed.", Toast.LENGTH_LONG).show()
            }
            return
        }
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
            if (pendingDirectoryImport) {
                pendingDirectoryImport = false
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) importWhatsAppDirectoryContacts()
                else Toast.makeText(this, "Contacts permission denied. No contacts were imported.", Toast.LENGTH_LONG).show()
                return
            }
            val pending = pendingWhatsAppDraft
            pendingWhatsAppDraft = null
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && pending != null) {
                showWhatsAppContactChoices(pending)
            } else {
                Toast.makeText(this, "Contacts permission was denied. No contacts were accessed.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onPause() {
        backgroundScene?.setAnimationEnabled(false)
        super.onPause()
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
