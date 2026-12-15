package edu.sustech.mobile.ui.tis

import edu.sustech.mobile.tis.evaluation.EvaluationException
import edu.sustech.mobile.tis.evaluation.EvaluationProblem
import org.json.JSONObject

internal data class EvaluationEditorState(
    val submitting: Boolean = false,
    val submitted: Boolean = false,
    val busy: Boolean = false,
    val saved: Boolean = false,
    val error: Throwable? = null,
    val conflict: Boolean = false,
) {
    fun afterEdit() = copy(saved = false)
    fun showSaved(dirty: Boolean) = saved && !dirty
}

/** Only locally changed keys participate; missing baselines are never inferred. */
internal object EvaluationEdits {
    data class Merge(val answers: Map<String, Any?> = emptyMap(), val conflict: Boolean = false)

    fun snapshot(base: Map<String, Any?>, current: Map<String, Any?>): JSONObject {
        val original = JSONObject()
        val edits = JSONObject()
        current.forEach { (key, value) ->
            if (base.containsKey(key) && base[key] != value) {
                original.put(key, base[key] ?: JSONObject.NULL)
                edits.put(key, value ?: JSONObject.NULL)
            }
        }
        return JSONObject().put("base", original).put("edits", edits)
    }

    fun merge(fresh: Map<String, Any?>, saved: JSONObject): Merge {
        val base = saved.optJSONObject("base") ?: return Merge(conflict = true)
        val edits = saved.optJSONObject("edits") ?: return Merge(conflict = true)
        val answers = linkedMapOf<String, Any?>()
        var conflict = false
        for (key in edits.keys()) {
            if (!base.has(key) || !fresh.containsKey(key)) { conflict = true; continue }
            val original = if (base.isNull(key)) null else base.get(key)
            val edit = if (edits.isNull(key)) null else edits.get(key)
            when (fresh[key]) {
                edit -> Unit // Already saved remotely; no outstanding local edit.
                original -> answers[key] = edit
                else -> conflict = true
            }
        }
        return Merge(answers, conflict)
    }
}

internal fun guardEvaluationEdit(current: Boolean, onError: (Throwable) -> Unit, edit: () -> Unit): Boolean {
    return try {
        if (!current) throw EvaluationException(EvaluationProblem.ACCOUNT_CHANGED, "Account changed")
        edit()
        true
    } catch (error: Exception) {
        onError(error)
        false
    }
}
