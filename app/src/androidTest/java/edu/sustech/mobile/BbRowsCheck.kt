package edu.sustech.mobile

import android.app.Instrumentation
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import java.io.File
import java.util.Locale

class BbRowsCheck(private val ins: Instrumentation) {
    fun run() {
        val context = ins.targetContext
        ins.runOnMainSync {
            for ((width, night, scale) in listOf(Triple(360,true,1f), Triple(320,false,1.3f))) {
                val config = Configuration(context.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    fontScale = scale
                    setLocale(Locale.SIMPLIFIED_CHINESE)
                }
                val themed = ContextThemeWrapper(context.createConfigurationContext(config), R.style.Theme_SustechMobile)
                val inflater = LayoutInflater.from(themed)
                val root = inflater.inflate(R.layout.fragment_bb_item, null)
                root.findViewById<TextView>(R.id.bb_item_title).text = "Exp  Micro-nano processing"
                root.findViewById<TextView>(R.id.bb_item_meta).text = "材料学综合实验Ⅰ 1班 · 文件"
                root.findViewById<TextView>(R.id.bb_item_body).text = "Lab2-1 for 1st week, Lab2-2 for 2nd week, Lab2-3 for 3thrid week of this experiment."
                root.findViewById<View>(R.id.bb_submit_section).visibility = View.GONE
                root.findViewById<View>(R.id.bb_item_empty).visibility = View.GONE
                val files = root.findViewById<LinearLayout>(R.id.bb_item_files)
                for (name in listOf("Lab2-1  Micro-nano Processing and Preparation.pdf",
                    "Lab2-2  photo lithography.pdf", "Lab2-3 Nanoimprint.pdf")) {
                    val row = inflater.inflate(R.layout.item_bb_attachment, files, false)
                    row.findViewById<TextView>(R.id.bb_file_name).text = name
                    row.findViewById<TextView>(R.id.bb_file_meta).text = "PDF"
                    files.addView(row)
                }
                val d = themed.resources.displayMetrics.density
                val w = (width*d).toInt()
                val h = (760*d).toInt()
                root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                root.layout(0,0,w,h)
                check(files.left == (16*d+0.5f).toInt() && w-files.right == files.left)
                for (index in 0..2) {
                    val row = files.getChildAt(index)
                    val share = row.findViewById<View>(R.id.bb_file_share)
                    check(share.width >= (48*d).toInt() && share.right <= row.width)
                    check(row.findViewById<View>(R.id.bb_file_preview).right <= share.left)
                }
                val bitmap = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(themed.getColor(R.color.surface))
                root.draw(canvas)
                File(context.getExternalFilesDir(null), "bb-$width.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG,100,it)
                }
                bitmap.recycle()
            }
        }
        ins.finish(-1, Bundle().apply { putString("stream","PASS: attachment layouts") })
    }
}
