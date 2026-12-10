package edu.sustech.mobile.emergency

import android.location.Location
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import edu.sustech.mobile.R

/** Activity-local only: coordinates and building details never enter disk caches or analytics. */
class EmergencyLocationState(private val saved: SavedStateHandle) : ViewModel() {
    var place: String
        get() = saved["place"] ?: ""
        set(value) { saved["place"] = value }
    var indoor: String
        get() = saved["indoor"] ?: ""
        set(value) { saved["indoor"] = value }
    var details: String
        get() = saved["details:$visit"] ?: ""
        set(value) { saved["details:$visit"] = value }
    var history: ArrayList<String>
        get() = saved["history"] ?: arrayListOf("index")
        set(value) { saved["history"] = value }
    val route get() = history.last()
    var observations: ArrayList<String>
        get() = saved["observations"] ?: arrayListOf("")
        set(value) { saved["observations"] = value }
    val incident get() = observations.lastOrNull().orEmpty()
    var event: String
        get() = saved["event:$visit"] ?: ""
        set(value) { saved["event:$visit"] = value }
    var observation: String
        get() = saved["observation:$visit"] ?: ""
        set(value) { saved["observation:$visit"] = value }
    val visit get() = history.size.toString()
    var searchQuery: String
        get() = saved["query:$visit"] ?: ""
        set(value) { saved["query:$visit"] = value }
    fun navigate(route: String, incident: String = "", details: String = "", event: String = "", observation: String = "") {
        if (route != this.route) {
            history = ArrayList(history + route)
            observations = ArrayList(observations + incident)
            this.details=details
            this.event=event
            this.observation=observation
            selectedContact=""
            searchQuery = ""
            scrollPosition=0
        }
    }
    fun back(): Boolean = if (history.size > 1) {
        history = ArrayList(history.dropLast(1)); observations = ArrayList(observations.dropLast(1)); true
    } else false
    var speechContact: String
        get() = saved["speechContact"] ?: ""
        set(value) { saved["speechContact"] = value }
    var selectedContact: String
        get() = saved["selectedContact:$visit"] ?: ""
        set(value) { saved["selectedContact:$visit"] = value }
    var speechScroll: Int
        get() = saved["speechScroll"] ?: 0
        set(value) { saved["speechScroll"] = value }
    var callsOpen: Boolean
        get() = saved["callsOpen"] ?: false
        set(value) { saved["callsOpen"] = value }
    var editorOpen: Boolean
        get() = saved["editor"] ?: false
        set(value) { saved["editor"] = value }
    var shareAfterPlace: Boolean
        get() = saved["shareAfterPlace"] ?: false
        set(value) { saved["shareAfterPlace"] = value }
    var placeId:String
        get() = saved["placeId"] ?: ""
        set(value) { saved["placeId"] = value }
    var floor:String
        get() = saved["floor"] ?: ""
        set(value) { saved["floor"] = value }
    var entrance:String
        get() = saved["entrance"] ?: ""
        set(value) { saved["entrance"] = value }
    var pickerRoute:String
        get() = saved["pickerRoute"] ?: "nearby"
        set(value) { saved["pickerRoute"] = value }
    var pickerHistory:ArrayList<String>
        get() = saved["pickerHistory"] ?: arrayListOf()
        set(value) { saved["pickerHistory"] = value }
    var scrollPosition: Int
        get() = saved["scroll:$visit"] ?: 0
        set(value) { saved["scroll:$visit"] = value }
    var suggestion = ""
    var suggestionPoint = ""
    var acceptedPoint: String
        get() = saved["acceptedPoint"] ?: ""
        set(value) { saved["acceptedPoint"] = value }
    var geocodingPoint = ""
    var permissionRequested = false
    val location = MutableLiveData<Location?>(null)
    val status = MutableLiveData(R.string.emergency_locating)
    var locating = false
}
