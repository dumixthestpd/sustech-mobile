package edu.sustech.mobile.emergency

import android.location.Location
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import edu.sustech.mobile.R

/** Activity-local only: coordinates and building details never enter disk caches or analytics. */
class EmergencyLocationState : ViewModel() {
    var place = ""
    var permissionRequested = false
    val location = MutableLiveData<Location?>(null)
    val status = MutableLiveData(R.string.emergency_locating)
    var locating = false
}
