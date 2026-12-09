package com.michael.myandroidai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WhatsAppEngagementQueueStoreTest {
    @Test
    fun objectiveIsTrimmedAndWhitespaceIsCollapsed() {
        assertEquals(
            "Answer questions about the school meeting",
            WhatsAppEngagementQueueStore.normalizeObjective("  Answer   questions about the school meeting  ")
        )
    }

    @Test
    fun emptyOrOverlongObjectivesAreRejected() {
        assertNull(WhatsAppEngagementQueueStore.normalizeObjective("  "))
        assertNull(WhatsAppEngagementQueueStore.normalizeObjective("x".repeat(241)))
    }

    @Test
    fun queueBatchMustFitCompletelyOrBeRejected() {
        assertEquals(true, WhatsAppEngagementQueueStore.hasCapacity(48, 2))
        assertEquals(false, WhatsAppEngagementQueueStore.hasCapacity(49, 2))
        assertEquals(false, WhatsAppEngagementQueueStore.hasCapacity(50, 1))
        assertEquals(false, WhatsAppEngagementQueueStore.hasCapacity(0, 0))
        assertEquals(false, WhatsAppEngagementQueueStore.hasCapacity(51, 1))
    }
}
