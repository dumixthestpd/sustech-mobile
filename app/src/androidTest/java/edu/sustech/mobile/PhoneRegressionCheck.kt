package edu.sustech.mobile

import android.app.Activity
import android.app.Instrumentation
import android.appwidget.AppWidgetManager
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.widget.FrameLayout
import android.widget.RemoteViews
import edu.sustech.mobile.core.Cache
import edu.sustech.mobile.transit.*
import edu.sustech.mobile.widget.*
import kotlinx.coroutines.*

/** Installed widget metadata and launcher-safe preview/layout inflation. */
class PhoneRegressionCheck(private val instrument:Instrumentation) {
    private fun shell(command:String):String=ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }
    fun run() {
        val context=instrument.targetContext;val result=Bundle()
        try {
            val widgets=AppWidgetManager.getInstance(context).installedProviders.filter { it.provider.packageName==context.packageName }
            check(widgets.map { it.provider.className }.toSet()==setOf(InfoWidgetProvider::class.java.name,CampusCardWidgetProvider::class.java.name)) { "Original widget providers absent from system registry" }
            instrument.runOnMainSync {
                widgets.forEach {
                    check(it.previewImage!=0 && it.previewLayout==0 && it.loadPreviewImage(context,0)!=null)
                    check(android.graphics.BitmapFactory.decodeResource(context.resources,it.previewImage)!=null){"Widget preview must also decode in legacy bitmap-based OEM pickers"}
                    check(it.configure!=null)
                    check(it.widgetFeatures and android.appwidget.AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE!=0)
                    check(RemoteViews(context.packageName,it.initialLayout).apply(context,FrameLayout(context))!=null)
                }
            }
            result.putString("stream","PASS: both original widget providers are registered with portable previews, configuration activities and host-safe RemoteViews layouts.")
        } catch(error:Throwable){result.putString("stream","FAIL: ${error.stackTraceToString()}")}

        instrument.finish(if(result.getString("stream")!!.startsWith("PASS"))Activity.RESULT_OK else Activity.RESULT_CANCELED,result)
    }
}
