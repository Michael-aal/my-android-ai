package com.michael.myandroidai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSafetyPolicyTest {
    @Test
    fun sensitiveLabelsIncludeMoneyMessagingPermissionsAndSecurity() {
        listOf("Send", "Transfer", "Pay now", "Delete account", "Install app", "Allow permission", "Grant access", "Factory reset")
            .forEach {
                assertTrue("$it should require confirmation", SensitiveActionGuard.requiresConfirmation(it))
                assertTrue("$it must remain owner-operated", SensitiveActionGuard.mustBePerformedByOwner(it))
            }
    }

    @Test
    fun plannerAcceptsStrictJsonOnly() {
        val plan = AssistantTaskPlanner.fromAiJson(
            "search YouTube",
            """{"steps":[{"action":"tap_text","argument":"Search"},{"action":"type_text","argument":"JavaScript"}]}"""
        )
        assertEquals(2, plan?.actions?.size)
    }

    @Test
    fun plannerRejectsProseMarkdownAndExtraFields() {
        assertNull(AssistantTaskPlanner.fromAiJson("search", """Here is the plan: {"steps":[{"action":"execute_shell","argument":""}]}"""))
        assertNull(AssistantTaskPlanner.fromAiJson("search", """{"steps":[{"action":"execute_shell","argument":""}]} Thanks!"""))
        assertNull(AssistantTaskPlanner.fromAiJson("search", """```json
{"steps":[{"action":"execute_shell","argument":""}]}
```"""))
        assertNull(AssistantTaskPlanner.fromAiJson("search", """{"steps":[{"action":"execute_shell","argument":"","execute":"now"}]}"""))
    }

    @Test
    fun plannerRejectsSensitiveAndUntrustedTextActions() {
        assertNull(AssistantTaskPlanner.fromAiJson("send", """{"steps":[{"action":"send_message","argument":"hello"}]}"""))
        assertNull(AssistantTaskPlanner.fromAiJson("enter otp", """{"steps":[{"action":"type_text","argument":"Your OTP is 123456"}]}"""))
        assertNull(AssistantTaskPlanner.fromAiJson("enter code", """{"steps":[{"action":"type_text","argument":"A1B2C3"}]}"""))
        assertNull(AssistantTaskPlanner.fromAiJson("password", """{"steps":[{"action":"type_text","argument":"password"}]}"""))
        assertNull(AssistantTaskPlanner.fromAiJson("open unsafe url", """{"steps":[{"action":"open_url","argument":"javascript:alert(1)"}]}"""))
    }

    @Test
    fun plannerEnforcesStepAndArgumentLimits() {
        val tooMany = (1..9).joinToString(",") { """{"action":"execute_shell","argument":""}""" }
        assertNull(AssistantTaskPlanner.fromAiJson("many", """{"steps":[$tooMany]}"""))
        assertNull(AssistantTaskPlanner.fromAiJson("long", """{"steps":[{"action":"type_text","argument":"xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"}]}"""))
    }
}
