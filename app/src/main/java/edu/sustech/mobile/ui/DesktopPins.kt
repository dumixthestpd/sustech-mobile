package edu.sustech.mobile.ui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.*
import android.net.Uri
import android.util.Log
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import edu.sustech.mobile.R
import edu.sustech.mobile.core.runIo
import edu.sustech.mobile.widget.CampusCardWidgetProvider
import edu.sustech.mobile.widget.InfoWidgetProvider
import edu.sustech.mobile.widget.WidgetKind
import edu.sustech.mobile.widget.WidgetData
import edu.sustech.mobile.widget.WidgetPrefs

/** User-driven pinning, preserving both original widget component identities. */
object DesktopPins {
    fun callback(context:Context,type:String,id:String,kind:String?=null):PendingIntent = PendingIntent.getBroadcast(context,0,
        Intent(context,DesktopPinReceiver::class.java).setData(Uri.parse("sustech-mobile://desktop/$type/$id/${kind.orEmpty()}"))
            .putExtra("type",type).putExtra("target",id).putExtra("kind",kind),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
    fun note(context:Context,message:Int){context.getSharedPreferences("desktop_pins",0).edit().putString("status",when(message){R.string.desktop_pin_pending->"pending";R.string.desktop_pin_confirmed->"confirmed";else->"rejected"}).apply()}
    fun status(context:Context):String=context.getString(when(context.getSharedPreferences("desktop_pins",0).getString("status","")){"pending"->R.string.desktop_pin_pending;"confirmed"->R.string.desktop_pin_confirmed;"rejected"->R.string.desktop_pin_rejected;else->R.string.desktop_pin_help})
    fun failed(fragment:Fragment,error:Throwable) {
        if(!fragment.isAdded)return
        val context=fragment.requireContext()
        Log.w("DesktopPins","Pin request failed on ${android.os.Build.MANUFACTURER} / API ${android.os.Build.VERSION.SDK_INT}",error)
        note(context,R.string.desktop_pin_rejected)
        AlertDialog.Builder(context).setTitle(R.string.desktop_pin_failed_title).setMessage(R.string.desktop_pin_rejected)
            .setPositiveButton(R.string.desktop_pin_app_settings){_,_->PermissionPrompts.appSettings(fragment)}
            .setNegativeButton(R.string.action_cancel,null).show()
    }
    fun widgets(fragment:Fragment) {
        val context=fragment.requireContext();val manager=AppWidgetManager.getInstance(context)
        if(!manager.isRequestPinAppWidgetSupported) {
            AlertDialog.Builder(context).setTitle(R.string.desktop_widgets_title).setMessage(R.string.desktop_widget_manual_help)
                .setPositiveButton(android.R.string.ok,null).show();return
        }
        val components=listOf(InfoWidgetProvider::class.java,CampusCardWidgetProvider::class.java).map { ComponentName(context,it) }
        val labels=arrayOf(context.getString(R.string.widget_label),context.getString(R.string.widget_shortcuts_label))
        AlertDialog.Builder(context).setTitle(R.string.desktop_widgets_title).setItems(labels){_,index->
            val component=components[index]
            if(index==0) {
                val kinds=listOf(WidgetKind.CLASSES,WidgetKind.DEADLINES,WidgetKind.WEATHER,WidgetKind.BUS)
                AlertDialog.Builder(context).setTitle(R.string.widget_config_title)
                    .setItems(kinds.map{WidgetData.titleOf(context,it)}.toTypedArray()){_,choice->pinWidget(fragment,component,kinds[choice])}
                    .setNegativeButton(R.string.action_cancel,null).show()
            } else pinWidget(fragment,component,null)
        }.setNegativeButton(R.string.action_cancel,null).show()
    }
    private fun pinWidget(fragment:Fragment,component:ComponentName,kind:WidgetKind?) {
        val context=fragment.requireContext();note(context,R.string.desktop_pin_pending)
        fragment.viewLifecycleOwner.runIo(block = {
            check(AppWidgetManager.getInstance(context).requestPinAppWidget(component,null,callback(context,"widget",component.className,kind?.key))){"Launcher rejected widget pin request"}
        },onOk={},onErr={failed(fragment,it)})
    }
}

class DesktopPinReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        val target=intent.getStringExtra("target")?:return
        when(intent.getStringExtra("type")) {
            "shortcut" -> {
                if(LauncherShortcuts.resolve(target)==null)return
                val manager=context.getSystemService(android.content.pm.ShortcutManager::class.java)
                if(manager.pinnedShortcuts.none { it.id==target })return
            }
            "widget" -> {
                val id=intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,AppWidgetManager.INVALID_APPWIDGET_ID)
                val provider=AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider?:return
                if(provider.packageName!=context.packageName || provider.className!=target || target !in listOf(InfoWidgetProvider::class.java.name,CampusCardWidgetProvider::class.java.name))return
                if(target==InfoWidgetProvider::class.java.name) {
                    val kind=WidgetKind.entries.firstOrNull { it.key==intent.getStringExtra("kind") && it!=WidgetKind.CAMPUS_CARD_QR }?:return
                    WidgetPrefs.write(context,id,kind,"")
                }
                context.sendBroadcast(Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).setComponent(provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS,intArrayOf(id)))
            }
            else -> return
        }
        DesktopPins.note(context,R.string.desktop_pin_confirmed)
    }
}
