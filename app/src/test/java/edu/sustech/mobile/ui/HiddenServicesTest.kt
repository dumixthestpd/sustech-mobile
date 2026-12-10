package edu.sustech.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HiddenServicesTest {
    private fun merge(old: List<String>, visible: List<String>) = preserveHiddenServices(old, visible) { it != "emergency" }
    @Test fun untouchedHiddenSelectionKeepsItsPosition() {
        assertEquals(listOf("emergency", "bb", "transit"), merge(listOf("emergency", "bb", "transit"), listOf("bb", "transit")))
    }
    @Test fun reorderAndAddVisibleChoicesPreservesHiddenAnchor() {
        assertEquals(listOf("transit", "emergency", "bb", "tis"), merge(listOf("bb", "emergency", "transit"), listOf("transit", "bb", "tis")))
    }
    @Test fun removingVisibleChoicesDoesNotRemoveHiddenSelection() {
        assertEquals(listOf("emergency"), merge(listOf("bb", "emergency", "transit"), emptyList()))
    }
}
