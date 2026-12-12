package edu.sustech.mobile.ui.tis

import android.content.Context
import edu.sustech.mobile.tis.evaluation.EvaluationForm
import org.json.JSONObject
import java.security.MessageDigest

/** Device-private edits, scoped to the account, task and exact question layout. */
internal class EvaluationDraftStore(context: Context) {
    private val preferences = context.getSharedPreferences("evaluation_edits", Context.MODE_PRIVATE)
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }
    private fun key(form: EvaluationForm) = hash(form.owner + ":" + form.task.key)
    private fun schema(form: EvaluationForm) = hash(form.questions.joinToString("|") {
        "${it.key}:${it.kind}:${it.maximum}:${it.options.joinToString { o -> o.id }}"
    })
    fun remember(form: EvaluationForm, base: Map<String, Any?>) {
        val saved = EvaluationEdits.snapshot(base, form.questions.associate { it.key to it.answer })
        preferences.edit().putString(key(form), saved.put("schema", schema(form)).toString()).apply()
    }
    fun restore(form: EvaluationForm): EvaluationEdits.Merge {
        val saved = runCatching { JSONObject(preferences.getString(key(form), null) ?: return EvaluationEdits.Merge()) }
            .getOrNull() ?: return EvaluationEdits.Merge()
        if (saved.optString("schema") != schema(form)) return EvaluationEdits.Merge()
        val merged = EvaluationEdits.merge(form.questions.associate { it.key to it.answer }, saved)
        val applied = linkedMapOf<String, Any?>()
        var conflict = merged.conflict
        merged.answers.forEach { (key, value) ->
            if (runCatching { form.answer(key, value) }.isSuccess) applied[key] = value else conflict = true
        }
        return EvaluationEdits.Merge(applied, conflict)
    }
    fun clear(form: EvaluationForm) { preferences.edit().remove(key(form)).apply() }
}
