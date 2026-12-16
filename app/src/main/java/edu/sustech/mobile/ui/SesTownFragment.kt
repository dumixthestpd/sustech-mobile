package edu.sustech.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.fragment.app.Fragment
import edu.sustech.mobile.R

class SesTownFragment : Fragment(R.layout.fragment_sestown) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        view.findViewById<View>(R.id.ses_copy).setOnClickListener { copyLink() }
        view.findViewById<View>(R.id.ses_open).setOnClickListener {
            copyLink()
            val launch = requireContext().packageManager.getLaunchIntentForPackage("com.tencent.mm")
            if (launch == null || runCatching { startActivity(launch) }.isFailure) {
                Toast.makeText(requireContext(), R.string.ses_copied, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun copyLink() {
        requireContext().getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
            ClipData.newPlainText("SESTown", "#小程序://SESTown/NMAOAIZqZOwDkDH")
        )
        if (android.os.Build.VERSION.SDK_INT < 33)
            Toast.makeText(requireContext(), R.string.ses_copied, Toast.LENGTH_SHORT).show()
    }
}
