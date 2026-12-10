package edu.sustech.mobile.ui.emergency

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import edu.sustech.mobile.R
import edu.sustech.mobile.emergency.EmergencyCatalog
import com.google.android.material.button.MaterialButton
import java.util.Locale

/** Platform image zoom/pan; no scripts, external page, network or fabricated AED locations. */
class EmergencyMapFragment : Fragment() {
    private var web: WebView? = null
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val resource = EmergencyCatalog.load(requireContext()).resource(requireArguments().getString("map")!!)
        val asset = resource.getString("asset")
        require(asset in listOf("aed-map.jpg", "first-aid-map.jpg"))
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            keepScreenOn = true
            setBackgroundColor(requireContext().getColor(R.color.background))
            addView(TextView(context).apply {
                text = EmergencyCatalog.text(context, resource, "title") + "\n" + getString(R.string.emergency_map_history)
                textSize = 14f
                setPadding(20, 16, 20, 16)
                setTextColor(context.getColor(R.color.ink))
            })
            addView(LinearLayout(context).apply {
                orientation=LinearLayout.HORIZONTAL
                listOf(R.string.emergency_map_zoom_in to true,R.string.emergency_map_zoom_out to false).forEach { (title,zoomIn) ->
                    addView(MaterialButton(context).apply {
                        tag=if(zoomIn)"emergency_map_zoom_in" else "emergency_map_zoom_out"
                        setText(title);isAllCaps=false
                        minHeight=(48*resources.displayMetrics.density).toInt()
                        setOnClickListener { if(zoomIn)web?.zoomIn() else web?.zoomOut() }
                    },LinearLayout.LayoutParams(0,-2,1f))
                }
            })
            addView(WebView(context).apply {
                web = this
                id = R.id.emergency_map_view
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                val size=resource.getJSONArray("image_size")
                val masks=resource.getJSONArray("hidden_regions").let { regions ->
                    (0 until regions.length()).joinToString("") { i ->
                        val r=regions.getJSONArray(i);val width=size.getDouble(0);val height=size.getDouble(1)
                        val left=r.getDouble(0)/width*100;val top=r.getDouble(1)/height*100
                        val w=(r.getDouble(2)-r.getDouble(0))/width*100;val h=(r.getDouble(3)-r.getDouble(1))/height*100
                        String.format(Locale.ROOT,"<div class='historical-phone-mask' style='position:absolute;left:%.4f%%;top:%.4f%%;width:%.4f%%;height:%.4f%%;background:white'></div>",left,top,w,h)
                    }
                }
                loadDataWithBaseURL("file:///android_asset/emergency/", "<html><head><meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=8,user-scalable=yes'></head><body style='margin:0'><div style='position:relative'><img alt='Historical campus emergency map' src='$asset' style='display:block;width:100%;height:auto'>$masks</div></body></html>", "text/html", "UTF-8", null)
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }
    override fun onDestroyView() { web?.destroy(); web = null; super.onDestroyView() }
}
