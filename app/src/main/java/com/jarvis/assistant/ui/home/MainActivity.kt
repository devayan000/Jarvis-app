package com.jarvis.assistant.ui.home

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import com.jarvis.assistant.databinding.ActivityMainBinding
import com.jarvis.assistant.ui.chat.ChatFragment
import com.jarvis.assistant.ui.settings.SettingsActivity
import com.jarvis.assistant.util.ThemeManager

/**
 * Hosts the dock and the three content screens (home orb, chat, updates). The
 * live conversation itself lives in the foreground service, so this activity can
 * be destroyed and recreated without interrupting it.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val homeFragment by lazy { HomeFragment() }
    private val chatFragment by lazy { ChatFragment() }
    private val updatesFragment by lazy { UpdatesFragment() }
    private var currentTab = TAB_HOME

    val viewModel: MainViewModel by lazy { ViewModelProvider(this)[MainViewModel::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        attachFragments()
        bindDock()
        selectTab(savedInstanceState?.getInt(KEY_TAB) ?: TAB_HOME)
    }

    private fun attachFragments() {
        val existingHome = supportFragmentManager.findFragmentByTag(TAG_HOME)
        if (existingHome != null) return
        supportFragmentManager.beginTransaction()
            .add(binding.fragmentContainer.id, updatesFragment, TAG_UPDATES)
            .hide(updatesFragment)
            .add(binding.fragmentContainer.id, chatFragment, TAG_CHAT)
            .hide(chatFragment)
            .add(binding.fragmentContainer.id, homeFragment, TAG_HOME)
            .commitNow()
    }

    private fun bindDock() {
        binding.tabHome.setOnClickListener { selectTab(TAB_HOME) }
        binding.tabChat.setOnClickListener { selectTab(TAB_CHAT) }
        binding.tabMic.setOnClickListener { handleMicOrOrbClick() }
        binding.tabSettings.setOnClickListener { selectTab(TAB_SETTINGS) }
        binding.tabUpdates.setOnClickListener { selectTab(TAB_UPDATES) }
    }

    fun selectTab(tab: Int) {
        when (tab) {
            TAB_SETTINGS -> {
                startActivity(Intent(this, SettingsActivity::class.java))
                return
            }
            TAB_MIC -> {
                handleMicOrOrbClick()
                return
            }
        }
        currentTab = tab
        val target: Fragment = when (tab) {
            TAB_CHAT -> chatFragment
            TAB_UPDATES -> updatesFragment
            else -> homeFragment
        }
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
            .hide(homeFragment).hide(chatFragment).hide(updatesFragment)
            .show(target)
            .commitNow()
        highlight(tab)
    }

    private fun highlight(tab: Int) {
        binding.pillTabHome.visibility = if (tab == TAB_HOME) View.VISIBLE else View.INVISIBLE
        binding.pillTabChat.visibility = if (tab == TAB_CHAT) View.VISIBLE else View.INVISIBLE
        binding.pillTabUpdates.visibility = if (tab == TAB_UPDATES) View.VISIBLE else View.INVISIBLE
        binding.pillTabSettings.visibility = if (tab == TAB_SETTINGS) View.VISIBLE else View.INVISIBLE
        binding.pillTabMic.visibility = View.INVISIBLE
        val tabs = listOf(binding.tabHome, binding.tabChat, binding.tabUpdates, binding.tabSettings)
        for (entry in tabs) {
            val on = entry === when (tab) {
                TAB_CHAT -> binding.tabChat
                TAB_UPDATES -> binding.tabUpdates
                TAB_SETTINGS -> binding.tabSettings
                else -> binding.tabHome
            }
            entry.alpha = if (on) 1f else 0.55f
        }
    }

    fun handleMicOrOrbClick() {
        selectTabSilentlyIfNeeded()
        viewModel.toggleSession()
    }

    private fun selectTabSilentlyIfNeeded() {
        if (currentTab == TAB_HOME) return
        selectTab(TAB_HOME)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshSettings()
        highlight(currentTab)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, currentTab)
    }

    companion object {
        const val TAB_HOME = 0
        const val TAB_CHAT = 1
        const val TAB_MIC = 2
        const val TAB_SETTINGS = 3
        const val TAB_UPDATES = 4

        private const val KEY_TAB = "jarvis_main_tab"
        private const val TAG_HOME = "jarvis_home"
        private const val TAG_CHAT = "jarvis_chat"
        private const val TAG_UPDATES = "jarvis_updates"
    }
}
