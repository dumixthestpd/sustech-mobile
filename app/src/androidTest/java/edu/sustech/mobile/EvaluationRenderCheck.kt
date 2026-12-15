package edu.sustech.mobile

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.ViewModelProvider
import edu.sustech.mobile.core.App
import edu.sustech.mobile.tis.evaluation.EvaluationForm
import edu.sustech.mobile.ui.HomeSettingsActivity
import edu.sustech.mobile.ui.tis.EvaluationEditorFragment
import edu.sustech.mobile.ui.tis.EvaluationEditorModel
import java.io.File
import java.util.Locale

/** Real Android views rendered at phone bounds when the Windows desktop has no foreground. */
class EvaluationRenderCheck(private val instrument: Instrumentation) {
    private fun ui(block: () -> Unit) {
        var failure: Throwable? = null
        instrument.runOnMainSync { try { block() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }
    private fun <T : View> find(root: View, type: Class<T>): T? {
        if (type.isInstance(root)) return type.cast(root)
        if (root is ViewGroup) repeat(root.childCount) { find(root.getChildAt(it), type)?.let { found -> return found } }
        return null
    }
    fun run() {
        val context = instrument.targetContext
        val prefs = context.getSharedPreferences("evaluation_edits", Context.MODE_PRIVATE)
        val original = prefs.all.toMap()
        val result = Bundle()
        var host: AppCompatActivity? = null
        var oldConfig: Configuration? = null
        var status = 0
        try {
            App.init(context)
            val task = App.evaluations.tasks().first { it.editable }
            val reference = App.evaluations.load(task)
            host = instrument.startActivitySync(Intent(context, HomeSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as AppCompatActivity
            instrument.waitForIdleSync()
            val activity = host!!
            oldConfig = Configuration(activity.resources.configuration)
            val directory = context.getExternalFilesDir("evaluation-render")!!.apply { mkdirs() }
            var renders = 0
            for ((night, scale) in listOf(false to 1f, true to 1f, true to 1.3f)) {
                val form = EvaluationForm(task,reference.owner,reference.pages)
                val fragment = EvaluationEditorFragment.newInstance(task)
                var model: EvaluationEditorModel? = null
                val callback = object : FragmentManager.FragmentLifecycleCallbacks() {
                    override fun onFragmentCreated(manager: FragmentManager, current: Fragment, state: Bundle?) {
                        if (current !== fragment) return
                        model = ViewModelProvider(current)[EvaluationEditorModel::class.java]
                        for ((name,value) in listOf("form" to form, "started" to true,
                            "baseAnswers" to form.questions.associate { it.key to it.answer })) {
                            model!!.javaClass.getDeclaredField(name).apply { isAccessible=true;set(model,value) }
                        }
                    }
                }
                lateinit var root: FrameLayout
                ui {
                    val config = Configuration(oldConfig).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                            if(night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                        fontScale = scale;setLocale(Locale.SIMPLIFIED_CHINESE)
                    }
                    @Suppress("DEPRECATION")
                    activity.resources.updateConfiguration(config,activity.resources.displayMetrics)
                    activity.theme.applyStyle(R.style.Theme_SustechMobile,true)
                    activity.supportFragmentManager.executePendingTransactions()
                    activity.supportFragmentManager.fragments.toList().forEach { activity.supportFragmentManager.beginTransaction().remove(it).commitNowAllowingStateLoss() }
                    root=FrameLayout(activity).apply { id=R.id.service_container;setBackgroundColor(activity.getColor(R.color.background)) }
                    activity.setContentView(root)
                    activity.supportFragmentManager.registerFragmentLifecycleCallbacks(callback,false)
                    activity.supportFragmentManager.beginTransaction().replace(R.id.service_container,fragment).commitNowAllowingStateLoss()
                    activity.supportFragmentManager.unregisterFragmentLifecycleCallbacks(callback)
                    // The cloned preview has no account revision; even an accidental Save cannot write.
                    check(model != null)
                    check(model!!.answer(form.questions.first { it.kind.name=="RATING" }.key,6))
                    check(model!!.quick(9, false, scope = null))
                }
                for (page in form.pages.indices) {
                    ui {
                        model!!.page=page
                        fragment.javaClass.getDeclaredMethod("render").apply { isAccessible=true;invoke(fragment) }
                        val w=(360*activity.resources.displayMetrics.density).toInt()
                        val h=(800*activity.resources.displayMetrics.density).toInt()
                        root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
                        root.layout(0,0,w,h)
                        val next=root.findViewById<View>(R.id.eval_next)
                        val location=android.graphics.Rect(0,0,next.width,next.height)
                        root.offsetDescendantRectToMyCoords(next,location)
                        check(location.left>=0 && location.right<=w && location.bottom<=h)
                        find(root,EditText::class.java)?.let { edit ->
                            edit.setText("native preview");edit.append(" continued")
                            check(find(root,EditText::class.java)===edit && edit.text.toString()=="native preview continued")
                        }
                        val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                        root.draw(Canvas(bitmap))
                        File(directory,"page${page+1}-${if(night) "dark" else "light"}-$scale.png").outputStream().use {
                            bitmap.compress(Bitmap.CompressFormat.PNG,100,it)
                        }
                        bitmap.recycle();renders++
                    }
                }
            }
            result.putString("stream","PASS: $renders native phone-size content renders (360dp), light/dark/font1.0/1.3; all pages and text-field identity checked. Desktop foreground unavailable; no real save/submission.\n")
            status=-1
        } catch(error: Throwable) {
            result.putString("stream","FAIL: native evaluation render (${error.javaClass.simpleName}): ${error.message?.take(120)}. No real save/submission.\n")
        } finally {
            val restore=prefs.edit().clear()
            original.forEach { (key,value) -> if(value is String)restore.putString(key,value) }
            restore.commit()
            host?.let { activity -> ui {
                oldConfig?.let { @Suppress("DEPRECATION") activity.resources.updateConfiguration(it,activity.resources.displayMetrics) }
                activity.finish()
            } }
        }
        instrument.finish(status,result)
    }
}
