package edu.sustech.mobile

import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import org.json.JSONObject
import java.io.File

/** Test-only transaction for device-private evaluation edits; never touches credentials or TIS. */
class EvaluationStateCheck(private val instrument: Instrumentation) {
    fun run(stage: String) {
        val result = Bundle()
        try {
            val context = instrument.targetContext
            val prefs = context.getSharedPreferences("evaluation_edits", Context.MODE_PRIVATE)
            val theme = context.getSharedPreferences("theme_preferences", Context.MODE_PRIVATE)
            val backup = File(context.filesDir, "evaluation-check-backup.json")
            when(stage) {
                "backup" -> {
                    check(!backup.exists()) { "A prior backup must be restored first" }
                    val json = JSONObject()
                    prefs.all.forEach { (key,value) -> check(value is String);json.put(key,value) }
                    val appearance = JSONObject()
                    theme.all.forEach { (key,value) -> check(value is String);appearance.put(key,value) }
                    backup.writeText(JSONObject().put("edits",json).put("theme",appearance).toString())
                }
                "restore" -> {
                    check(backup.exists()) { "No evaluation-edit backup" }
                    val saved = JSONObject(backup.readText())
                    val original = saved.getJSONObject("edits")
                    val edit = prefs.edit().clear()
                    original.keys().forEach { key -> edit.putString(key,original.getString(key)) }
                    check(edit.commit())
                    val appearance = saved.getJSONObject("theme")
                    val style = theme.edit().clear()
                    appearance.keys().forEach { key -> style.putString(key,appearance.getString(key)) }
                    check(style.commit())
                    edu.sustech.mobile.core.ThemePreferences.apply(context)
                    check(backup.delete())
                }
                "light", "dark" -> {
                    check(backup.exists()) { "Back up appearance first" }
                    edu.sustech.mobile.core.ThemePreferences.write(context,
                        if (stage=="dark") edu.sustech.mobile.core.ThemePreferences.Mode.DARK
                        else edu.sustech.mobile.core.ThemePreferences.Mode.LIGHT)
                    check(theme.edit().commit())
                }
                else -> error("Unknown evaluation test stage")
            }
            result.putString("stream", "PASS: private evaluation-edit $stage; credentials and TIS unchanged.\n")
            instrument.finish(-1,result)
        } catch(error: Throwable) {
            result.putString("stream", "FAIL: evaluation test-state transaction (${error.javaClass.simpleName}).\n")
            instrument.finish(0,result)
        }
    }
}
