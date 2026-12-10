package edu.sustech.mobile.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import edu.sustech.mobile.R

enum class AccountSettingsSection(val title: Int, val content: Int) {
    ACCOUNT(R.string.settings_account_title, R.layout.settings_identity_content),
    APPEARANCE(R.string.settings_appearance_title, R.layout.settings_appearance_content),
    DESKTOP(R.string.settings_desktop_title, R.layout.settings_desktop_content),
    PERMISSIONS(R.string.settings_permissions_title, R.layout.settings_permissions_content),
    EXPERIMENTAL(R.string.settings_experimental_title, R.layout.settings_experimental_content),
    ABOUT(R.string.settings_about_title, R.layout.settings_about_content);
    companion object { fun from(key: String?) = entries.firstOrNull { it.name == key } ?: ACCOUNT }
}

class AccountSettingsActivity : AppCompatActivity() {
    private val section get() = AccountSettingsSection.from(intent.getStringExtra("section"))
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.activity_service)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setTitle(section.title)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }
        if (state == null) supportFragmentManager.beginTransaction().replace(R.id.service_container,
            AccountSettingsFragment().apply { arguments = Bundle().apply { putString("section", section.name) } }).commit()
    }
    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (section in setOf(AccountSettingsSection.ACCOUNT, AccountSettingsSection.ABOUT)) {
            menu.add(0, R.id.action_refresh, 0, R.string.action_refresh).apply {
                setIcon(R.drawable.ic_refresh)
                icon?.setTint(getColor(R.color.brand))
                setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
        }
        return true
    }
    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_refresh) {
            (supportFragmentManager.findFragmentById(R.id.service_container) as? Refreshable)?.refresh()
            return true
        }
        return super.onOptionsItemSelected(item)
    }
    companion object {
        fun intent(context: Context, section: AccountSettingsSection) = Intent(context, AccountSettingsActivity::class.java).putExtra("section", section.name)
    }
}
