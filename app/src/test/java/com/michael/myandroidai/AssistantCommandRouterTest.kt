package com.michael.myandroidai

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistantCommandRouterTest {
    @Test
    fun parsesAppAndWebsiteCommands() {
        assertEquals("open_app", AssistantCommandRouter.parse("open WhatsApp").action)
        assertEquals("WhatsApp", AssistantCommandRouter.parse("open WhatsApp").argument)
        assertEquals("open_url", AssistantCommandRouter.parse("open youtube.com").action)
        assertEquals("https://example.com", AssistantCommandRouter.parse("open https://example.com").argument)
    }

    @Test
    fun parsesExplicitDeviceActions() {
        assertEquals("back", AssistantCommandRouter.parse("go back").action)
        assertEquals("home", AssistantCommandRouter.parse("go home").action)
        assertEquals("settings", AssistantCommandRouter.parse("open settings").action)
        assertEquals("battery", AssistantCommandRouter.parse("check battery").action)
    }

    @Test
    fun sensitiveScreenActionsRequireExplicitConfirmation() {
        assertEquals(true, SensitiveActionGuard.requiresConfirmation("Send"))
        assertEquals(true, SensitiveActionGuard.requiresConfirmation("Confirm transfer"))
        assertEquals(true, SensitiveActionGuard.requiresConfirmation("Delete account"))
        assertEquals(true, SensitiveActionGuard.requiresConfirmation("Post"))
        assertEquals(true, SensitiveActionGuard.requiresConfirmation("Publish"))
        assertEquals(true, SensitiveActionGuard.requiresConfirmation("Share"))
        assertEquals(false, SensitiveActionGuard.requiresConfirmation("Continue reading"))
        assertEquals(false, SensitiveActionGuard.requiresConfirmation("Open profile"))
    }

    @Test
    fun parsesSensitiveActionConfirmationCommands() {
        assertEquals("confirm_action", AssistantCommandRouter.parse("confirm action").action)
        assertEquals("cancel_action", AssistantCommandRouter.parse("cancel action").action)
    }

    @Test
    fun stripsJarvisWakePhraseBeforeRoutingCommands() {
        assertEquals("swipe", AssistantCommandRouter.parse("Jarvis, swipe left").action)
        assertEquals("left", AssistantCommandRouter.parse("Hey Jarvis swipe left").argument)
        assertEquals("open_app", AssistantCommandRouter.parse("Jarvis open WhatsApp").action)
        assertEquals("phone_task", AssistantCommandRouter.parse("Jarvis open YouTube and search JavaScript").action)
    }

    @Test
    fun parsesPhoneNavigationGesturesAndOrdinalSelections() {
        assertEquals("swipe", AssistantCommandRouter.parse("swipe left").action)
        assertEquals("left", AssistantCommandRouter.parse("swipe left").argument)
        assertEquals("scroll", AssistantCommandRouter.parse("scroll down 3 times").action)
        assertEquals("down|3", AssistantCommandRouter.parse("scroll down 3 times").argument)
        assertEquals("tap_ordinal", AssistantCommandRouter.parse("click the second video").action)
        assertEquals("second|video", AssistantCommandRouter.parse("click the second video").argument)
    }

    @Test
    fun taskPlannerAllowsExplicitScreenInteractionSteps() {
        val plan = AssistantTaskPlanner.create("open YouTube then tap Search then type JavaScript then swipe up")
        assertEquals(4, plan?.actions?.size)
        assertEquals("tap_text", plan?.actions?.get(1)?.action)
        assertEquals("type_text", plan?.actions?.get(2)?.action)
        assertEquals("swipe", plan?.actions?.get(3)?.action)
        assertEquals(null, AssistantTaskPlanner.create("swipe diagonally"))
    }

    @Test
    fun routesNaturalMultiStepAppInstructionsToPhoneTaskPlanning() {
        assertEquals("phone_task", AssistantCommandRouter.parse("open YouTube and search for JavaScript").action)
        assertEquals("phone_task", AssistantCommandRouter.parse("Facebook scroll through the next three reels").action)
        assertEquals("phone_task", AssistantCommandRouter.parse("open Facebook and create a post").action)
        assertEquals("open_app", AssistantCommandRouter.parse("open MovieBox").action)
    }

    @Test
    fun parsesAccessibilityCommandsWithoutExecutingThem() {
        assertEquals("tap_text", AssistantCommandRouter.parse("tap Send").action)
        assertEquals("Send", AssistantCommandRouter.parse("tap Send").argument)
        assertEquals("type_text", AssistantCommandRouter.parse("type hello there").action)
        assertEquals("read_screen", AssistantCommandRouter.parse("read screen").action)
    }

    @Test
    fun parsesExplicitMemoryAndReminderCommands() {
        assertEquals("remember", AssistantCommandRouter.parse("remember I prefer concise answers").action)
        assertEquals("memory_list", AssistantCommandRouter.parse("what do you remember").action)
        assertEquals("memory_search", AssistantCommandRouter.parse("recall school").action)
        assertEquals("memory_forget", AssistantCommandRouter.parse("forget school").action)
        assertEquals("memory_clear", AssistantCommandRouter.parse("clear memory").action)
        assertEquals("reminder_create", AssistantCommandRouter.parse("remind me to study in 30 minutes").action)
        assertEquals("reminder_list", AssistantCommandRouter.parse("list reminders").action)
        assertEquals("reminder_cancel", AssistantCommandRouter.parse("cancel reminder study").action)
    }

    @Test
    fun taskPlannerCreatesOnlyAllowlistedPreviewActions() {
        val plan = AssistantTaskPlanner.create("open WhatsApp then check battery then remind me to study in 30 minutes")
        assertEquals(3, plan?.actions?.size)
        assertEquals("open_app", plan?.actions?.get(0)?.action)
        assertEquals("battery", plan?.actions?.get(1)?.action)
        assertEquals("reminder_create", plan?.actions?.get(2)?.action)
    }

    @Test
    fun taskPlannerAllowsDraftingButRejectsUnapprovedActions() {
        val draftPlan = AssistantTaskPlanner.create("tap Search then type JavaScript tutorials")
        assertEquals(2, draftPlan?.actions?.size)
        assertEquals("tap_text", draftPlan?.actions?.get(0)?.action)
        assertEquals("type_text", draftPlan?.actions?.get(1)?.action)
        assertEquals(null, AssistantTaskPlanner.create("open WhatsApp then send a payment"))
        assertEquals(null, AssistantTaskPlanner.create(""))
        assertEquals(true, SensitiveActionGuard.requiresConfirmation("Send"))
        assertEquals(true, SensitiveActionGuard.requiresConfirmation("Buy now"))
    }

    @Test
    fun parsesTaskPlanControls() {
        assertEquals("plan_create", AssistantCommandRouter.parse("plan open WhatsApp then check battery").action)
        assertEquals("plan_confirm", AssistantCommandRouter.parse("confirm plan").action)
        assertEquals("plan_next", AssistantCommandRouter.parse("next step").action)
        assertEquals("plan_show", AssistantCommandRouter.parse("show plan").action)
        assertEquals("plan_cancel", AssistantCommandRouter.parse("cancel plan").action)
    }

    @Test
    fun parsesAiPlanningCommand() {
        assertEquals("plan_ai", AssistantCommandRouter.parse("plan with AI organize my morning").action)
        assertEquals("organize my morning", AssistantCommandRouter.parse("PLAN WITH AI organize my morning").argument)
    }

    @Test
    fun aiPlanParserRejectsUnsafeOrMalformedActions() {
        val good = AssistantTaskPlanner.fromAiJson(
            "open WhatsApp then check battery",
            """{"steps":[{"action":"open_app","argument":"WhatsApp"},{"action":"battery","argument":""}]}"""
        )
        assertEquals(2, good?.actions?.size)
        assertEquals(null, AssistantTaskPlanner.fromAiJson(
            "send message",
            """{"steps":[{"action":"send_message","argument":"hello"}]}"""
        ))
        assertEquals(null, AssistantTaskPlanner.fromAiJson("empty", """{"steps":[]}"""))
        val screenPlan = AssistantTaskPlanner.fromAiJson(
            "search YouTube",
            """{"steps":[{"action":"tap_text","argument":"Search"},{"action":"type_text","argument":"JavaScript"},{"action":"tap_ordinal","argument":"second|video"},{"action":"scroll","argument":"down|2"}]}"""
        )
        assertEquals(4, screenPlan?.actions?.size)
        assertEquals(null, AssistantTaskPlanner.fromAiJson(
            "bad ordinal",
            """{"steps":[{"action":"tap_ordinal","argument":"ninth|video"}]}"""
        ))
        assertEquals(null, AssistantTaskPlanner.fromAiJson(
            "bad scroll",
            """{"steps":[{"action":"scroll","argument":"down|99"}]}"""
        ))
    }

    @Test
    fun parsesWhatsAppContactDraftsWithoutSendingMessages() {
        assertEquals("whatsapp_contact_draft", AssistantCommandRouter.parse("WhatsApp to Ada say Hello there").action)
        val draft = AssistantCommandRouter.parseWhatsAppContactDraft("WhatsApp to Ada Lovelace saying Are you available?")
        assertEquals("Ada Lovelace", draft?.contactName)
        assertEquals("Are you available?", draft?.message)
        assertEquals(null, AssistantCommandRouter.parseWhatsAppContactDraft("WhatsApp to Ada"))
    }

    @Test
    fun parsesWhatsAppDraftCommandsWithoutSendingMessages() {
        assertEquals("whatsapp_draft", AssistantCommandRouter.parse("draft WhatsApp message Hello there").action)
        assertEquals("Hello there", AssistantCommandRouter.parse("draft WhatsApp message Hello there").argument)
        assertEquals("Hello again", AssistantCommandRouter.parse("MESSAGE ON WHATSAPP Hello again").argument)
    }

    @Test
    fun parsesRecurringReminderCommands() {
        assertEquals("reminder_daily_create", AssistantCommandRouter.parse("remind me every day to study in 30 minutes").action)
        assertEquals("study in 30 minutes", AssistantCommandRouter.parse("remind me every day to study in 30 minutes").argument)
        assertEquals("reminder_weekly_create", AssistantCommandRouter.parse("remind me every week to revise in 2 hours").action)
    }

    @Test
    fun parsesAbsoluteAndRelativeReminderTimes() {
        val zone = java.time.ZoneId.of("Africa/Lagos")
        val now = java.time.LocalDateTime.of(2026, 12, 5, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val relative = ReminderTimeParser.parse("Study in 30 minutes", now, zone)
        assertEquals(now + 30L * 60L * 1000L, relative?.triggerAtMillis)
        assertEquals("Study", relative?.title)

        val today = ReminderTimeParser.parse("Study today at 7pm", now, zone)
        val expectedToday = java.time.LocalDateTime.of(2026, 12, 5, 19, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expectedToday, today?.triggerAtMillis)

        val tomorrow = ReminderTimeParser.parse("Revise tomorrow at 7:30 PM", now, zone)
        val expectedTomorrow = java.time.LocalDateTime.of(2026, 12, 6, 19, 30).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expectedTomorrow, tomorrow?.triggerAtMillis)

        val date = ReminderTimeParser.parse("Call mum on 2026-12-06 at 19:15", now, zone)
        val expectedDate = java.time.LocalDateTime.of(2026, 12, 6, 19, 15).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expectedDate, date?.triggerAtMillis)
        assertEquals(null, ReminderTimeParser.parse("Study today at 9am", now, zone))
        assertEquals(null, ReminderTimeParser.parse("Study on 2026-02-30 at 8pm", now, zone))
    }

    @Test
    fun parsesReminderSnoozeCommand() {
        assertEquals("reminder_snooze", AssistantCommandRouter.parse("snooze reminder study for 10 minutes").action)
        assertEquals("study for 10 minutes", AssistantCommandRouter.parse("snooze reminder study for 10 minutes").argument)
    }

    @Test
    fun parsesDailyGreetingPreferences() {
        assertEquals("greeting_enable", AssistantCommandRouter.parse("enable daily greeting").action)
        assertEquals("greeting_disable", AssistantCommandRouter.parse("disable daily greeting").action)
        assertEquals("greeting_status", AssistantCommandRouter.parse("daily greeting status").action)
    }

    @Test
    fun parsesRobotCompanionCommands() {
        assertEquals("robot_stay", AssistantCommandRouter.parse("stay").action)
        assertEquals("robot_stay", AssistantCommandRouter.parse("don't move").action)
        assertEquals("robot_move", AssistantCommandRouter.parse("move around").action)
        assertEquals("robot_settings", AssistantCommandRouter.parse("robot settings").action)
        assertEquals("robot_name", AssistantCommandRouter.parse("what is your name").action)
    }

    @Test
    fun parsesParallelTaskCommandsExplicitly() {
        val command = AssistantCommandRouter.parse("parallel: explain promises || summarize this error || plan revision")
        assertEquals("parallel_tasks", command.action)
        assertEquals(3, AssistantCommandRouter.splitParallelTasks(command.argument).size)
        assertEquals(listOf("one", "two"), AssistantCommandRouter.splitParallelTasks("one || two || three", maxTasks = 2))
        assertEquals(listOf("one"), AssistantCommandRouter.splitParallelTasks("one || one || "))
    }

    @Test
    fun parsesWebSearchCommands() {
        assertEquals("search", AssistantCommandRouter.parse("search weather in Lagos").action)
        assertEquals("weather in Lagos", AssistantCommandRouter.parse("search weather in Lagos").argument)
        assertEquals("search", AssistantCommandRouter.parse("look up Android accessibility").action)
        assertEquals("Android accessibility", AssistantCommandRouter.parse("look up Android accessibility").argument)
    }

    @Test
    fun handlesBlankAndUnknownCommandsSafely() {
        assertEquals("empty", AssistantCommandRouter.parse("   ").action)
        assertEquals("unknown", AssistantCommandRouter.parse("do something unexpected").action)
    }

    @Test
    fun parsesWhatsAppScreenControlCommands() {
        assertEquals("whatsapp_open_chat", AssistantCommandRouter.parse("open WhatsApp chat Daniel").action)
        assertEquals("Daniel", AssistantCommandRouter.parse("open WhatsApp chat Daniel").argument)
        assertEquals("whatsapp_read_chat", AssistantCommandRouter.parse("read current WhatsApp chat").action)
        assertEquals("whatsapp_suggest_reply", AssistantCommandRouter.parse("suggest WhatsApp reply").action)
        assertEquals("whatsapp_prepare_reply", AssistantCommandRouter.parse("prepare WhatsApp reply Sounds good").action)
        assertEquals("Sounds good", AssistantCommandRouter.parse("prepare WhatsApp reply Sounds good").argument)
        assertEquals("whatsapp_confirm_send", AssistantCommandRouter.parse("confirm WhatsApp send").action)
        assertEquals("whatsapp_cancel_send", AssistantCommandRouter.parse("cancel WhatsApp send").action)
    }

    @Test
    fun parsesSavedWhatsAppConversationCommands() {
        assertEquals("whatsapp_save_contact", AssistantCommandRouter.parse("save WhatsApp contact Daniel").action)
        assertEquals("Daniel", AssistantCommandRouter.parse("save WhatsApp contact Daniel").argument)
        assertEquals("whatsapp_save_group", AssistantCommandRouter.parse("save WhatsApp group SS2 Study Group").action)
        assertEquals("SS2 Study Group", AssistantCommandRouter.parse("save WhatsApp group SS2 Study Group").argument)
        assertEquals("whatsapp_list_targets", AssistantCommandRouter.parse("list saved WhatsApp chats").action)
        assertEquals("whatsapp_forget_target", AssistantCommandRouter.parse("forget saved WhatsApp chat Daniel").action)
        assertEquals("whatsapp_open_saved_target", AssistantCommandRouter.parse("open saved WhatsApp chat Daniel").action)
        assertEquals("Daniel", AssistantCommandRouter.parse("OPEN WHATSAPP CHAT Daniel").argument)
        assertEquals("SS2 Study Group", AssistantCommandRouter.parse("SAVE WHATSAPP GROUP SS2 Study Group").argument)
    }
}
