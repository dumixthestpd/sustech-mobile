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
                loadDataWithBaseURL("file:///android_asset/emergency/", "<html><head><meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=8,user-scalable=yes'></head><body style='margin:0'><img alt='Campus emergency map' src='$asset' style='width:100%;height:auto'></body></html>", "text/html", "UTF-8", null)
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }
    override fun onDestroyView() { web?.destroy(); web = null; super.onDestroyView() }
}
