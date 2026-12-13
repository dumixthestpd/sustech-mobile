package edu.sustech.mobile.ui.ws

import android.view.View
import android.widget.TextView
import android.widget.EditText
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import edu.sustech.mobile.core.runIo
import android.widget.CheckBox
import android.os.Bundle
import androidx.core.widget.doAfterTextChanged
import edu.sustech.mobile.R
import edu.sustech.mobile.core.App
import edu.sustech.mobile.ui.ListFragment
import edu.sustech.mobile.ui.ServicePortalActivity
import edu.sustech.mobile.ws.WsApi
import edu.sustech.mobile.ws.WsProgram
import edu.sustech.mobile.ws.WsSearch

/**
 * Exchange programmes, read natively.
 *
 * The list is the part people actually browse, so it is ours: it loads with the
 * stored account and never shows a login form. Tapping a programme opens its
 * official page for the application itself — a form-heavy write that belongs on
 * the platform's own page, now with the session already established.
 */
class ExchangeFragment : ListFragment<WsProgram>(R.layout.fragment_exchange_programs) {
    private var all = emptyList<WsProgram>()
    private var query = ""
    @Volatile private var selected = emptyMap<String, String>()
    private var labels = emptyMap<String, String>()
    private var dialog: AlertDialog? = null
    private var ready = false
    private var eligible = false
    private var count: TextView? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        query = state?.getString("query").orEmpty()
        selected = WsApi.filters.keys.mapNotNull { key -> state?.getString(key)?.let { key to it } }.toMap()
        labels = selected.mapValues { (key, id) -> state?.getString("label$key") ?: id }
        eligible = state?.getBoolean("eligible") ?: false
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putString("query", query)
        state.putBoolean("eligible", eligible)
        selected.forEach { (key, value) ->
            state.putString(key, value)
            state.putString("label$key", labels[key])
        }
    }

    override fun onDestroyView() {
        dialog?.dismiss()
        dialog = null
        count = null
        ready = false
        super.onDestroyView()
    }

    override fun onReady(view: View) {
        renderSelection(view)
        view.findViewById<TextView>(R.id.ws_filters).setOnClickListener { button ->
            button.isEnabled = false
            (button as TextView).text = getString(R.string.empty_loading)
            viewLifecycleOwner.runIo(
                block = { App.ws.filterOptions() },
                onOk = { options ->
                    button.isEnabled = true
                    renderSelection(view)
                    choose(view, options)
                },
                onErr = {
                    button.isEnabled = true
                    renderSelection(view)
                    Toast.makeText(requireContext(), errorText(it), Toast.LENGTH_LONG).show()
                },
            )
        }
        count = view.findViewById(R.id.ws_results)
        view.findViewById<EditText>(R.id.ws_search).apply {
            setText(query)
            doAfterTextChanged { query = it?.toString().orEmpty(); applyFilters() }
        }
        view.findViewById<CheckBox>(R.id.ws_eligible).apply {
            isChecked = eligible
            setOnCheckedChangeListener { _, checked -> eligible = checked; applyFilters() }
        }
        view.findViewById<View>(R.id.ws_clear).setOnClickListener {
            view.findViewById<EditText>(R.id.ws_search).setText("")
            view.findViewById<CheckBox>(R.id.ws_eligible).isChecked = false
            update(view, emptyMap(), emptyMap())
        }
    }

    override fun rowLayout() = R.layout.item_ws_program

    override fun cachePrefix() = "ws.programs."

    override fun emptyText() = getString(R.string.ws_no_programs)

    override suspend fun fetch(): List<WsProgram> = App.ws.catalog(selected)

    override fun onLoaded(rows: List<WsProgram>) {
        all = rows
        ready = true
        applyFilters()
    }

    private fun renderSelection(view: View) {
        val title = getString(R.string.ws_filters)
        view.findViewById<TextView>(R.id.ws_filters).text =
            if (selected.isEmpty()) title else "$title (${selected.size})"
        view.findViewById<TextView>(R.id.ws_summary).apply {
            text = labels.values.joinToString(" · ")
            visibility = if (labels.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun update(view: View, ids: Map<String, String>, names: Map<String, String>) {
        val changed = selected != ids
        selected = ids
        labels = names
        renderSelection(view)
        if (!changed && ready) return applyFilters()
        ready = false
        all = emptyList()
        adapter.submit(all)
        count?.text = ""
        showEmpty(false, "")
        load()
    }

    private fun choose(view: View, options: Map<String, Map<String, String>>) {
        val context = requireContext()
        val titles = resources.getStringArray(R.array.ws_fields)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val controls = WsApi.filters.keys.mapIndexed { index, key ->
            val values = options.getValue(key)
            val ids = listOf("") + values.keys
            val spinner = Spinner(context, Spinner.MODE_DIALOG).apply {
                prompt = titles[index]
                contentDescription = prompt
                minimumHeight = (48 * resources.displayMetrics.density).toInt()
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item,
                    listOf(getString(R.string.ws_any)) + values.values).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
                setSelection(ids.indexOf(selected[key]).coerceAtLeast(0))
            }
            body.addView(TextView(context).apply { text = titles[index]; setTextColor(context.getColor(R.color.brand)) })
            body.addView(spinner, -1, -2)
            key to { ids[spinner.selectedItemPosition.coerceAtLeast(0)] }
        }
        dialog = AlertDialog.Builder(context).setTitle(R.string.ws_filters)
            .setView(ScrollView(context).apply { addView(body); isVerticalScrollBarEnabled = true })
            .setNeutralButton(R.string.filters_clear) { _, _ ->
                update(view, emptyMap(), emptyMap())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.ws_apply) { _, _ ->
                val ids = controls.associate { (key, read) -> key to read() }.filterValues { it.isNotEmpty() }
                update(view, ids, ids.mapValues { (key, id) -> options.getValue(key).getValue(id) })
            }.show()
    }

    private fun applyFilters() {
        if (!isAdded || !ready) return
        val rows = WsSearch.filter(all, query, "", "", "", eligible)
        adapter.submit(rows)
        showEmpty(rows.isEmpty(), emptyText())
        count?.text = getString(R.string.ws_search_count, rows.size, all.size)
    }

    override fun bindRow(view: View, item: WsProgram, position: Int) {
        view.findViewById<TextView>(R.id.ws_program_year).apply {
            text = item.year; visibility = if (item.year.isBlank()) View.GONE else View.VISIBLE
        }
        view.findViewById<TextView>(R.id.ws_program_type).apply {
            text = item.type; visibility = if (item.type.isBlank()) View.GONE else View.VISIBLE
        }
        view.findViewById<TextView>(R.id.ws_program_name).text = item.name

        val where = listOf(item.region, item.school)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        val meta = view.findViewById<TextView>(R.id.ws_program_where)
        meta.text = where
        meta.visibility = if (where.isBlank()) View.GONE else View.VISIBLE

        val whenLine = listOf(item.status, item.applyRange)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        val status = view.findViewById<TextView>(R.id.ws_program_status)
        status.text = whenLine
        status.visibility = if (whenLine.isBlank()) View.GONE else View.VISIBLE
        status.setTextColor(
            requireContext().getColor(if (item.appliable) R.color.brand else R.color.ink_muted),
        )

        view.setOnClickListener {
            startActivity(ServicePortalActivity.intent(requireContext(), WsApi.detailUrl(item)))
        }
    }
}
