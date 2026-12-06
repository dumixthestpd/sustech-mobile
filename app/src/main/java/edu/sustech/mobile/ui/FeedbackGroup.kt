package edu.sustech.mobile.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import edu.sustech.mobile.R

internal object FeedbackGroup {
    const val NUMBER = "980133038"
    const val INVITE = "https://qm.qq.com/q/5pzGdMIuw8"
    fun intent() = Intent(Intent.ACTION_VIEW, Uri.parse(INVITE)).setPackage("com.tencent.mobileqq")
    fun open(activity: Activity) {
        for (target in listOf(intent(), Intent(Intent.ACTION_VIEW, Uri.parse(INVITE)))) {
            try { activity.startActivity(target); return }
            catch (_: ActivityNotFoundException) { }
            catch (_: SecurityException) { }
        }
        Toast.makeText(activity, R.string.experimental_qq_unavailable, Toast.LENGTH_LONG).show()
    }
    fun copy(context: Context) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("QQ", NUMBER))
        Toast.makeText(context, R.string.experimental_group_copied, Toast.LENGTH_SHORT).show()
    }
}
