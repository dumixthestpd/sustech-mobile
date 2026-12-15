package edu.sustech.mobile.ui.tis

import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.*
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import edu.sustech.mobile.R
import edu.sustech.mobile.tis.evaluation.*
import org.json.JSONObject
import org.jsoup.Jsoup

internal fun openEvaluationWebsite(context: Context) {
    context.startActivity(edu.sustech.mobile.ui.ServicePortalActivity.intent(context, "https://tis.sustech.edu.cn/studentAssess/studentEvaluationTaskPage"))
}

internal fun evaluationError(error: Throwable, context: Context): String = context.getString(
    when ((error as? EvaluationException)?.problem) {
        EvaluationProblem.AUTH -> R.string.tis_not_signed_in
        EvaluationProblem.UNSUPPORTED -> R.string.eval_unsupported
        EvaluationProblem.READ_ONLY -> R.string.eval_read_only_note
        EvaluationProblem.ACCOUNT_CHANGED -> R.string.eval_account_changed
        EvaluationProblem.SAVE_UNCONFIRMED -> R.string.eval_save_unconfirmed
        else -> R.string.eval_unavailable
    }
)

class EvaluationEditorFragment : Fragment(R.layout.fragment_evaluation), edu.sustech.mobile.ui.Refreshable {
    private lateinit var model: EvaluationEditorModel
    private lateinit var task: EvaluationTask
    private var state = EvaluationEditorState()
    private var renderedForm: EvaluationForm? = null
    private var rendered = false
    private fun dp(value: Int) = (resources.displayMetrics.density * value).toInt()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = requireArguments()
        task = EvaluationTask(JSONObject(args.getString("task")!!), args.getString("category").orEmpty(), args.getString("deadline").orEmpty())
        model = ViewModelProvider(this)[EvaluationEditorModel::class.java]
    }
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        rendered = false
        view.findViewById<TextView>(R.id.eval_course_title).text = task.name
        view.findViewById<View>(R.id.eval_save).setOnClickListener { model.save() }
        view.findViewById<View>(R.id.eval_quick).setOnClickListener { quickDialog() }
        view.findViewById<View>(R.id.eval_previous).setOnClickListener { model.page--; render() }
        view.findViewById<View>(R.id.eval_next).setOnClickListener { model.page++; render() }
        model.state.observe(viewLifecycleOwner) {
            if (it.submitted) {
                Toast.makeText(requireContext(), R.string.eval_done, Toast.LENGTH_LONG).show()
                parentFragmentManager.popBackStack()
                return@observe
            }
            val rebuild = !rendered || renderedForm !== model.form || state.busy != it.busy || state.error !== it.error
            state = it
            if (rebuild) render() else renderStatus()
        }
        model.load(task)
    }
    override fun refresh() = model.reload(task)
    private fun quickDialog() {
        val content = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        val score = Spinner(requireContext()).apply {
            adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, (0..10).map { "$it / 10" })
            setSelection(8)
        }
        val replace = CheckBox(requireContext()).apply { setText(R.string.eval_replace_scores) }
        content.addView(score); content.addView(replace)
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.eval_quick_score)
            .setMessage(R.string.eval_quick_hint).setView(content)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.eval_apply) { _, _ ->
                if (model.quick(score.selectedItemPosition, replace.isChecked)) render()
            }.show()
    }
    private fun text(value: String, size: Float = 15f) = TextView(requireContext()).apply {
        text = value; textSize = size; setTextColor(ContextCompat.getColor(context, R.color.ink))
        setPadding(0, 0, 0, dp(8))
    }
    private fun renderStatus() {
        val view = view ?: return
        val form = model.form
        view.findViewById<View>(R.id.eval_loading).visibility = if(state.busy) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.eval_quick).isEnabled = form != null && !state.busy
        view.findViewById<View>(R.id.eval_save).isEnabled = form != null && !state.busy && (state.error as? EvaluationException)?.problem != EvaluationProblem.SAVE_UNCONFIRMED && (model.dirty || form.questions.any { it.answer != null })
        view.findViewById<TextView>(R.id.eval_note).text = when {
            state.busy -> getString(if(form == null) R.string.empty_loading else R.string.eval_saving)
            state.error != null -> evaluationError(state.error!!, requireContext())
            state.conflict -> getString(R.string.eval_remote_changes)
            model.dirty -> getString(R.string.eval_local_edits)
            state.showSaved(model.dirty) -> getString(R.string.eval_saved)
            else -> getString(R.string.eval_draft_hint)
        }
    }
    private fun render() {
        val view = view ?: return
        val form = model.form
        rendered = true
        renderedForm = form
        renderStatus()
        val container = view.findViewById<LinearLayout>(R.id.eval_questions)
        container.removeAllViews()
        if (form == null) {
            if (state.error != null) {
                container.addView(MaterialButton(requireContext()).apply { setText(R.string.eval_retry); setOnClickListener { model.reload(task) } })
                container.addView(MaterialButton(requireContext()).apply { setText(R.string.eval_official); setOnClickListener { openEvaluationWebsite(context) } })
            }
            view.findViewById<View>(R.id.eval_previous).isEnabled = false
            view.findViewById<View>(R.id.eval_next).isEnabled = false
            return
        }
        if (state.error != null) container.addView(MaterialButton(requireContext()).apply {
            setText(R.string.eval_retry);setOnClickListener { model.reload(task) }
        })
        model.page = model.page.coerceIn(0, form.titles.lastIndex)
        val metadata = form.pages[model.page].getJSONArray("pjxtPjjgPjjgckb").getJSONObject(0)
        val target = if (metadata.optString("pjlx") == "2") metadata.optString("bprmc").takeUnless { it == "null" }.orEmpty() else ""
        val pageTitle = listOf(form.titles[model.page], target).filter { it.isNotBlank() }.joinToString(" · ")
        view.findViewById<TextView>(R.id.eval_page).text = getString(R.string.eval_page_count, model.page+1, form.titles.size, pageTitle)
        view.findViewById<View>(R.id.eval_previous).isEnabled = model.page > 0 && !state.busy
        view.findViewById<View>(R.id.eval_next).isEnabled = model.page < form.titles.lastIndex && !state.busy
        form.questions.filter { it.page == model.page }.forEachIndexed { index, question ->
            val card = MaterialCardView(requireContext()).apply {
                radius = dp(16).toFloat(); strokeWidth = dp(1); strokeColor = ContextCompat.getColor(context, R.color.divider)
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.surface))
                cardElevation = 0f
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
            }
            val box = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16),dp(14),dp(16),dp(10)) }
            val title = Jsoup.parse(question.text).text()
            box.addView(text("${index+1}. $title"))
            when (question.kind) {
                EvaluationKind.RATING -> {
                    val button = MaterialButton(requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                        text = question.answer?.let { "$it / ${question.maximum}" } ?: getString(R.string.eval_choose_score)
                        isEnabled = !state.busy
                        contentDescription = "$title: $text"
                    }
                    box.addView(button)
                    button.setOnClickListener {
                        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.eval_choose_score)
                            .setItems((0..question.maximum).map { "$it / ${question.maximum}" }.toTypedArray()) { _, chosen ->
                                if (model.answer(question.key, chosen)) {
                                    button.text = "$chosen / ${question.maximum}"
                                    button.contentDescription = "$title: ${button.text}"
                                    updateEditedNote()
                                }
                            }.show()
                    }
                    val endpoints = listOf(question.labelLeft, question.labelRight).filter { it.isNotBlank() }.joinToString("   —   ")
                    if (endpoints.isNotEmpty()) box.addView(text(endpoints,12f))
                }
                EvaluationKind.CHOICE -> {
                    val spinner = Spinner(requireContext())
                    spinner.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item,
                        listOf(getString(R.string.eval_choose_option)) + question.options.map { Jsoup.parse(it.label).text() })
                    spinner.setSelection(question.options.indexOfFirst { it.id == question.answer }.let { it + 1 })
                    spinner.isEnabled = !state.busy
                    spinner.contentDescription = title
                    spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                        override fun onItemSelected(parent: AdapterView<*>?, selected: View?, position: Int, id: Long) {
                            val value = question.options.getOrNull(position-1)?.id
                            if (value != question.answer) { model.answer(question.key,value); updateEditedNote() }
                        }
                    }
                    box.addView(spinner)
                }
                EvaluationKind.TEXT -> {
                    val edit = EditText(requireContext()).apply {
                        minLines = 3; gravity = android.view.Gravity.TOP
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                        setText(question.answer?.toString().orEmpty())
                        hint = getString(R.string.eval_feedback_hint)
                        contentDescription = title
                        isEnabled = !state.busy
                    }
                    edit.doAfterTextChanged { value ->
                        if (value.toString() != question.answer?.toString().orEmpty()) { model.answer(question.key,value.toString()); updateEditedNote() }
                    }
                    box.addView(edit)
                }
            }
            card.addView(box);container.addView(card)
        }
        if (model.page == form.titles.lastIndex) {
            container.addView(MaterialButton(requireContext()).apply {
                setText(R.string.eval_submit)
                isEnabled = !state.busy && !form.uncertain && (state.error as? EvaluationException)?.problem != EvaluationProblem.SAVE_UNCONFIRMED
                setOnClickListener {
                    val missing = form.missingRequired()
                    if (missing != null) {
                        model.page = missing.page
                        render()
                        Toast.makeText(context, getString(R.string.eval_missing, missing.page + 1), Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    MaterialAlertDialogBuilder(context).setTitle(R.string.eval_submit)
                        .setMessage(getString(R.string.eval_confirm, task.name, task.teacher))
                        .setNegativeButton(R.string.action_cancel, null)
                        .setPositiveButton(R.string.eval_submit) { _, _ ->
                            if (isAdded && model.form === form && !form.uncertain) model.save(submit = true)
                        }.show()
                }
            })
            container.addView(MaterialButton(requireContext(),null,com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(R.string.eval_official);isEnabled = !state.busy;setOnClickListener { openEvaluationWebsite(context) }
            })
        }
    }
    private fun updateEditedNote() {
        renderStatus()
    }
    companion object {
        fun newInstance(task: EvaluationTask) = EvaluationEditorFragment().apply {
            arguments = Bundle().apply { putString("task",task.raw.toString());putString("category",task.category);putString("deadline",task.deadline) }
        }
    }
}
