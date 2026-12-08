package com.michael.myandroidai

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.ContactsContract
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * User-controlled target picker. Contact names come from Android Contacts only after
 * READ_CONTACTS consent. Group names come from notifications already exposed by WhatsApp
 * or are entered by the user; Android has no public API for enumerating WhatsApp groups.
 */
class EngagementManagerActivity : Activity() {
    private enum class Tab { CONTACTS, GROUPS }
    private data class ContactEntry(val name: String, val number: String)

    private var tab = Tab.CONTACTS
    private var contacts = emptyList<ContactEntry>()
    private var contactsLoaded = false
    private var query = ""
    private lateinit var content: LinearLayout
    private lateinit var search: EditText
    private lateinit var count: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF020513.toInt()
        window.navigationBarColor = 0xFF020513.toInt()
        render()
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            loadContacts()
        }
    }

    private fun render() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(12))
            setBackgroundColor(0xFF020513.toInt())
        }
        root.addView(label("Engagement Manager", 25f, true))
        root.addView(label("Choose exactly which chats the assistant may handle.", 13f).apply {
            setPadding(0, dp(5), 0, dp(14))
        })
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabs.addView(tabButton("Contacts") { tab = Tab.CONTACTS; renderContent() }, weight())
        tabs.addView(tabButton("WhatsApp Groups") { tab = Tab.GROUPS; renderContent() }, weight())
        root.addView(tabs)
        search = EditText(this).apply {
            hint = "Search names…"
            setSingleLine(true)
            setTextColor(-1)
            setHintTextColor(0xFF8FAAD8.toInt())
            setPadding(dp(13), dp(10), dp(13), dp(10))
            setBackgroundColor(0xFF101C35.toInt())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    query = s?.toString().orEmpty()
                    renderContent()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        root.addView(search, fullWidth().apply { topMargin = dp(12); bottomMargin = dp(8) })
        count = label("", 11f).apply { setPadding(0, 0, 0, dp(7)) }
        root.addView(count)
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottom.addView(Button(this).apply {
            text = "Save selected"
            isAllCaps = false
            setOnClickListener { saveSelected() }
        }, LinearLayout.LayoutParams(0, dp(50), 1f))
        bottom.addView(Button(this).apply {
            text = "Close"
            isAllCaps = false
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(0, dp(50), 1f).apply { leftMargin = dp(8) })
        root.addView(bottom, fullWidth().apply { topMargin = dp(8) })
        setContentView(root)
        renderContent()
    }

    private fun renderContent() {
        if (!::content.isInitialized) return
        content.removeAllViews()
        if (tab == Tab.CONTACTS) renderContacts() else renderGroups()
    }

    private fun renderContacts() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            count.text = "Your address book is not accessed until you grant permission."
            content.addView(label("Allow contact access", 17f, true))
            content.addView(label("This lets the app display contact names and phone numbers so you can choose who to approve. Nothing is sent to WhatsApp.", 13f))
            content.addView(Button(this).apply {
                text = "Grant contacts permission"
                isAllCaps = false
                setOnClickListener {
                    requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQUEST_CONTACTS)
                }
            }, fullWidth())
            return
        }
        val filtered = contacts.filter {
            query.isBlank() || it.name.contains(query, true) || it.number.contains(query, true)
        }
        count.text = "${filtered.size} contacts shown • ${WhatsAppAutonomyPreferences.allowedContacts(this).size} approved"
        if (!contactsLoaded) {
            content.addView(label("Loading contacts…", 14f))
            loadContacts()
            return
        }
        if (filtered.isEmpty()) content.addView(label("No matching contacts.", 14f))
        filtered.forEach { contact ->
            val approved = WhatsAppAutonomyPreferences.allowedContacts(this).contains(contact.name.lowercase())
            content.addView(CheckBox(this).apply {
                text = "${contact.name}\n${contact.number}"
                textSize = 14f
                setTextColor(-1)
                isChecked = approved
                setOnCheckedChangeListener { _, checked ->
                    val current = WhatsAppAutonomyPreferences.allowedContacts(this@EngagementManagerActivity).toMutableSet()
                    if (checked) current.add(contact.name) else current.removeAll { it.equals(contact.name, true) }
                    WhatsAppAutonomyPreferences.setAllowedContacts(this@EngagementManagerActivity, current)
                    count.text = "${filtered.size} contacts shown • ${current.size} approved"
                }
                setPadding(0, dp(7), 0, dp(7))
            })
        }
    }

    private fun renderGroups() {
        val groups = WhatsAppObservedChats.groups(this)
        val filtered = groups.filter { query.isBlank() || it.contains(query, true) }
        val approved = WhatsAppAutonomyPreferences.allowedGroups(this)
        count.text = "${filtered.size} observed groups • ${approved.size} approved"
        content.addView(label(
            "WhatsApp does not expose a public API for listing every group. Names appear here after WhatsApp publishes an identifiable group notification, or you can add a name manually.",
            12f
        ).apply { setPadding(0, 0, 0, dp(10)) })
        content.addView(Button(this).apply {
            text = "Add group name manually"
            isAllCaps = false
            setOnClickListener { addGroupManually() }
        }, fullWidth())
        if (filtered.isEmpty()) content.addView(label("No observed groups yet.", 14f).apply {
            setPadding(0, dp(12), 0, 0)
        })
        filtered.forEach { name ->
            content.addView(CheckBox(this).apply {
                text = name
                textSize = 14f
                setTextColor(-1)
                isChecked = approved.any { it.equals(name, true) }
                setOnCheckedChangeListener { _, checked ->
                    val current = WhatsAppAutonomyPreferences.allowedGroups(this@EngagementManagerActivity).toMutableSet()
                    if (checked) current.add(name) else current.removeAll { it.equals(name, true) }
                    WhatsAppAutonomyPreferences.setAllowedGroups(this@EngagementManagerActivity, current)
                    count.text = "${filtered.size} observed groups • ${current.size} approved"
                }
            })
        }
    }

    private fun loadContacts() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return
        val result = linkedMapOf<String, ContactEntry>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        try {
            contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection, null, null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIndex)?.trim().orEmpty()
                    val number = cursor.getString(numberIndex)?.trim().orEmpty()
                    if (name.isNotBlank() && number.isNotBlank()) {
                        val key = name.lowercase() + "|" + number.filter { it.isDigit() }
                        result[key] = ContactEntry(name, number)
                    }
                }
            }
        } catch (_: SecurityException) {
            Toast.makeText(this, "Contacts permission is unavailable.", Toast.LENGTH_LONG).show()
        }
        contacts = result.values.toList()
        contactsLoaded = true
        renderContent()
    }

    private fun saveSelected() {
        Toast.makeText(this, "Selections are saved on this device.", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun addGroupManually() {
        val input = EditText(this).apply { hint = "Exact WhatsApp group name"; setSingleLine(true) }
        AlertDialog.Builder(this)
            .setTitle("Add a WhatsApp group")
            .setMessage("Enter the exact group title as it appears in WhatsApp notifications.")
            .setView(input)
            .setPositiveButton("Add") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotBlank()) {
                    WhatsAppObservedChats.addGroup(this, name)
                    val current = WhatsAppAutonomyPreferences.allowedGroups(this).toMutableSet()
                    current.add(name)
                    WhatsAppAutonomyPreferences.setAllowedGroups(this, current)
                    renderContent()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun tabButton(title: String, action: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        setOnClickListener(action)
    }

    private fun label(value: String, size: Float, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(if (size < 12f) 0xFF91A9D1.toInt() else -1)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun weight() = LinearLayout.LayoutParams(0, dp(46), 1f)
    private fun fullWidth() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CONTACTS) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) loadContacts()
            else {
                Toast.makeText(this, "No contacts were accessed.", Toast.LENGTH_LONG).show()
                renderContent()
            }
        }
    }

    companion object { private const val REQUEST_CONTACTS = 601 }
}
