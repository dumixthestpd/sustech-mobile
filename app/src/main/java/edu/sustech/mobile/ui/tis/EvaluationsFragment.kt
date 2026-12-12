package edu.sustech.mobile.ui.tis

import android.view.View
import android.widget.TextView
import edu.sustech.mobile.R
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.tis.evaluation.EvaluationTask
import edu.sustech.mobile.ui.ListFragment

/** Official TIS teaching evaluation; distinct from the public course-review community. */
class EvaluationsFragment : ListFragment<EvaluationTask>(R.layout.fragment_list) {
    override fun rowLayout() = R.layout.item_tis_course
    override fun emptyText() = getString(R.string.eval_empty)
    override suspend fun fetch(): List<EvaluationTask> {
        val attempt = Credentials.snapshot() ?: throw edu.sustech.mobile.tis.evaluation.EvaluationException(
            edu.sustech.mobile.tis.evaluation.EvaluationProblem.AUTH, "No signed-in account")
        val rows = App.evaluations.tasks()
        if (!Credentials.isCurrent(attempt)) throw edu.sustech.mobile.tis.evaluation.EvaluationException(
            edu.sustech.mobile.tis.evaluation.EvaluationProblem.ACCOUNT_CHANGED, "Account changed")
        return rows.sortedBy { when(it.status) { "0" -> 0; "3" -> 1; else -> 2 } }
    }
    override fun errorText(error: Throwable) = evaluationError(error, requireContext())
    override fun bindRow(view: View, item: EvaluationTask, position: Int) {
        view.findViewById<TextView>(R.id.course_code).text = item.code + "  ·  " +
            getString(when (item.status) { "0" -> R.string.eval_pending; "3" -> R.string.eval_draft; "2", "5" -> R.string.eval_completed; else -> R.string.eval_read_only })
        view.findViewById<TextView>(R.id.course_name).text = item.name
        view.findViewById<TextView>(R.id.course_meta).text = listOf(item.teacher,
            item.deadline.takeIf { it.isNotBlank() }?.let { getString(R.string.eval_deadline, it) }).filterNotNull().filter { it.isNotBlank() }.joinToString("\n")
        view.setOnClickListener {
            if (item.editable) requireActivity().supportFragmentManager.beginTransaction()
                .replace(R.id.service_container, EvaluationEditorFragment.newInstance(item))
                .addToBackStack("evaluation").commit()
            else openEvaluationWebsite(requireContext())
        }
    }
}
