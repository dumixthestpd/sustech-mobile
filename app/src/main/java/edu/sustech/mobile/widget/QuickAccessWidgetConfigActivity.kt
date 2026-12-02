package edu.sustech.mobile.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import edu.sustech.mobile.R

/** Lets the launcher configure all four quick-access tiles as the widget is added. */
class QuickAccessWidgetConfigActivity : AppCompatActivity() {

    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var selectors: List<Spinner>
    private var slots = 4

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        widgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val variant = WidgetVariant.forId(this, widgetId)
        if (variant == null || variant.info) { finish(); return }
        slots = variant.slots

        setContentView(R.layout.activity_widget_shortcuts_config)
        findViewById<TextView>(R.id.widget_shortcuts_config_title)
            .setText(R.string.widget_shortcuts_config_title)
        findViewById<TextView>(R.id.widget_shortcuts_config_hint)
            .setText(if (slots == 1) R.string.widget_single_config_hint else R.string.widget_shortcuts_config_hint)

        selectors = listOf(
            R.id.widget_shortcut_select_1, R.id.widget_shortcut_select_2,
            R.id.widget_shortcut_select_3, R.id.widget_shortcut_select_4,
        ).map { findViewById(it) }
        val selected = QuickAccessWidgetPrefs.actions(this, widgetId)
        slotChoices = selected.map { saved ->
            if (saved == QuickShortcut.EMERGENCY && saved !in choices) listOf(saved) + choices else choices
        }
        selectors.forEachIndexed { slot, spinner ->
            val labels = slotChoices[slot].map { action ->
                if (action == QuickShortcut.EMERGENCY && action !in choices)
                    getString(action.label) + " · " + getString(R.string.experimental_off) else getString(action.label)
            }
            spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            spinner.setSelection(slotChoices[slot].indexOf(selected[slot]).coerceAtLeast(0))
            spinner.visibility = if (slot < slots) View.VISIBLE else View.GONE
        }
        listOf(R.id.widget_shortcut_slot_label_1, R.id.widget_shortcut_slot_label_2,
            R.id.widget_shortcut_slot_label_3, R.id.widget_shortcut_slot_label_4).forEachIndexed { slot, id ->
            findViewById<View>(id).visibility = if (slot < slots) View.VISIBLE else View.GONE
        }
        if (slots == 1) findViewById<TextView>(R.id.widget_shortcut_slot_label_1).setText(R.string.widget_single_action_label)

        findViewById<Button>(R.id.widget_cancel).setOnClickListener { finish() }
        findViewById<Button>(R.id.widget_save).setOnClickListener { save() }
    }

    private val choices get() = QuickShortcut.entries.filter { it != QuickShortcut.EMERGENCY || edu.sustech.mobile.core.ExperimentalFeatures.enabled(this) }
    private lateinit var slotChoices: List<List<QuickShortcut>>

    private fun save() {
        val actions = QuickAccessWidgetPrefs.actions(this, widgetId).toMutableList()
        repeat(slots) { actions[it] = slotChoices[it][selectors[it].selectedItemPosition] }
        QuickAccessWidgetPrefs.save(this, widgetId, actions)
        CampusCardWidgetProvider.updateWidget(this, widgetId)
        setResult(Activity.RESULT_OK, intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }
}
