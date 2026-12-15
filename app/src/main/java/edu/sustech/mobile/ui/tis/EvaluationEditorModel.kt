package edu.sustech.mobile.ui.tis

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.tis.evaluation.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Requests and edits survive rotation; only this model owns a save operation. */
internal class EvaluationEditorModel : ViewModel() {
    val state = MutableLiveData(EvaluationEditorState())
    var form: EvaluationForm? = null
        private set
    var page = 0
    var dirty = false
        private set
    private var started = false
    private val attempt = Credentials.snapshot()
    private val drafts = EvaluationDraftStore(App.context)
    private var baseAnswers: Map<String, Any?> = emptyMap()
    private fun current() = attempt != null && Credentials.isCurrent(attempt)
    fun load(task: EvaluationTask) {
        if (started) return
        started = true
        state.value = EvaluationEditorState(busy = true)
        viewModelScope.launch {
            try {
                checkCurrent()
                val result = withContext(Dispatchers.IO) { App.evaluations.load(task) }
                checkCurrent()
                baseAnswers = result.questions.associate { it.key to it.answer }
                val restored = drafts.restore(result)
                dirty = restored.answers.isNotEmpty()
                form = result
                state.value = EvaluationEditorState(conflict = restored.conflict)
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                state.value = EvaluationEditorState(error = error)
            }
        }
    }
    fun reload(task: EvaluationTask) { if (state.value?.busy != true) { started = false; load(task) } }
    private fun checkCurrent() {
        if (!current()) throw EvaluationException(EvaluationProblem.ACCOUNT_CHANGED, "Account changed")
    }
    private fun edit(change: (EvaluationForm) -> Unit): Boolean {
        if (state.value?.busy == true) return false
        val active = form ?: return false
        return guardEvaluationEdit(current(), { error ->
            state.value = (state.value ?: EvaluationEditorState()).copy(error = error, saved = false)
        }) {
            change(active)
            dirty = active.questions.any { it.answer != baseAnswers[it.key] }
            drafts.remember(active, baseAnswers)
            state.value = (state.value ?: EvaluationEditorState()).afterEdit()
        }
    }
    fun answer(key: String, answer: Any?): Boolean = edit { it.answer(key, answer) }
    fun quick(score: Int, replace: Boolean, scope: Int?): Boolean = edit { it.quickScore(score, replace, scope) }
    fun save(submit: Boolean = false) {
        val active = form ?: return
        if (state.value?.busy == true || active.uncertain) return
        state.value = EvaluationEditorState(busy = true, submitting = submit)
        viewModelScope.launch {
            try {
                checkCurrent()
                val verified = withContext(Dispatchers.IO) {
                    if (submit) { App.evaluations.submit(active); active }
                    else App.evaluations.saveDraft(active)
                }
                checkCurrent()
                drafts.clear(active)
                if (submit) {
                    form = null
                    dirty = false
                    state.value = EvaluationEditorState(submitted = true)
                    return@launch
                }
                form = verified
                baseAnswers = verified.questions.associate { it.key to it.answer }
                dirty = false
                state.value = EvaluationEditorState(saved = true)
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                state.value = EvaluationEditorState(error = error, submitting = submit)
            }
        }
    }
}
