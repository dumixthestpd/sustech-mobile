package edu.sustech.mobile.ui.tis

import edu.sustech.mobile.tis.evaluation.EvaluationException
import edu.sustech.mobile.tis.evaluation.EvaluationProblem
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EvaluationEditsTest {
    @Test fun `only changed keys are persisted including explicit null clears`() {
        val base = mapOf<String, Any?>("rating" to 8, "text" to "old", "untouched" to null)
        val saved = EvaluationEdits.snapshot(base, base + ("text" to null))
        assertEquals(setOf("text"), saved.getJSONObject("base").keySet())
        assertEquals(setOf("text"), saved.getJSONObject("edits").keySet())
        assertTrue(saved.getJSONObject("edits").isNull("text"))
        val result = EvaluationEdits.merge(base, saved)
        assertTrue(result.answers.containsKey("text"))
        assertNull(result.answers["text"])
        assertFalse(result.conflict)
        assertTrue(EvaluationEdits.snapshot(base, base).getJSONObject("edits").isEmpty)
    }

    @Test fun `three way merge preserves unrelated remote work and conflicting remote answers`() {
        val base = mapOf<String, Any?>("local" to null, "remote" to null, "conflict" to 3)
        val saved = EvaluationEdits.snapshot(base, base + mapOf("local" to 7, "conflict" to 8))
        val fresh = base + mapOf("remote" to 9, "conflict" to 4)
        val result = EvaluationEdits.merge(fresh, saved)
        assertEquals(mapOf("local" to 7), result.answers)
        assertEquals(9, (fresh + result.answers)["remote"])
        assertEquals(4, (fresh + result.answers)["conflict"])
        assertTrue(result.conflict)
    }

    @Test fun `already saved edit is clean and a conflicting clear preserves remote work`() {
        val base = mapOf<String, Any?>("same" to 3, "clear" to "old")
        val saved = EvaluationEdits.snapshot(base, mapOf("same" to 8, "clear" to null))
        val result = EvaluationEdits.merge(mapOf("same" to 8, "clear" to "remote"), saved)
        assertTrue(result.answers.isEmpty())
        assertTrue(result.conflict)
        assertFalse(EvaluationEdits.merge(mapOf("same" to 8, "clear" to null), saved).conflict)
    }

    @Test fun `legacy snapshots and edits missing a baseline never overwrite fresh answers`() {
        val fresh = mapOf<String, Any?>("rating" to 9)
        val legacy = JSONObject().put("answers", JSONObject().put("rating", JSONObject.NULL))
        assertTrue(EvaluationEdits.merge(fresh, legacy).answers.isEmpty())
        val missing = JSONObject().put("base", JSONObject()).put("edits", JSONObject().put("rating", 1))
        val result = EvaluationEdits.merge(fresh, missing)
        assertTrue(result.answers.isEmpty())
        assertTrue(result.conflict)
    }

    @Test fun `account guard reports error without throwing or editing for manual and quick callbacks`() {
        repeat(2) {
            var edited = false
            var error: Throwable? = null
            assertFalse(guardEvaluationEdit(false, { error = it }) { edited = true })
            assertFalse(edited)
            assertEquals(EvaluationProblem.ACCOUNT_CHANGED, (error as EvaluationException).problem)
        }
        var edited = false
        assertTrue(guardEvaluationEdit(true, { throw AssertionError(it) }) { edited = true })
        assertTrue(edited)
    }

    @Test fun `new edits invalidate saved badge and dirty wins even for stale saved state`() {
        val saved = EvaluationEditorState(saved = true, conflict = true)
        assertFalse(saved.afterEdit().saved)
        assertTrue(saved.afterEdit().conflict)
        assertFalse(saved.showSaved(dirty = true))
        assertTrue(saved.showSaved(dirty = false))
    }
}
