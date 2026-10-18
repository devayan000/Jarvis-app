package com.jarvis.assistant.ui.home

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.databinding.FragmentHomeBinding
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch

/** The orb screen: mirrors the live conversation owned by the service. */
class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.tvGreeting.text = greeting()
        binding.orbView.setOnClickListener {
            (activity as? MainActivity)?.handleMicOrOrbClick()
        }
        observeConversation()
    }

    private fun greeting(): String {
        val app = activity?.application as? JarvisApp ?: return "Hello"
        val name = app.preferences.userName.trim()
        return if (name.isBlank()) "Hello, I am JARVIS" else "Hello " + name + ", I am JARVIS"
    }

    private fun observeConversation() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    JarvisConversationService.conversationState.collect { state ->
                        binding.tvStatus.text = state.displayName
                    }
                }
                launch {
                    JarvisConversationService.audioLevel.collect { level ->
                        val scale = 1f + (level.coerceIn(0f, 1f) * 0.28f)
                        binding.orbView.scaleX = scale
                        binding.orbView.scaleY = scale
                        val data = JarvisConversationService.audioFrequency.value
                        binding.orbView.alpha = (0.75f + (data.high * 0.25f)).coerceIn(0.5f, 1f)
                    }
                }
                launch {
                    JarvisConversationService.liveUserTranscript.collect { text ->
                        if (text.isNotBlank()) binding.tvLiveTranscript.text = text
                    }
                }
                launch {
                    JarvisConversationService.liveAssistantResponse.collect { reply ->
                        if (reply.isNotBlank()) binding.tvLiveTranscript.text = reply
                    }
                }
                launch {
                    JarvisConversationService.liveError.collect { error ->
                        binding.tvHomeError.text = error?.message.orEmpty()
                    }
                }
            }
        }
    }

    /** Called when the theme changes: keeps the orb in step with the app theme. */
    fun setOrbTheme(themeKey: String, hex: String?) {
        val bindingValue = _binding ?: return
        val tint = runCatching {
            when (themeKey) {
                "custom" -> android.graphics.Color.parseColor(hex ?: "#6D4AFF")
                "red" -> android.graphics.Color.parseColor("#FF5E6C")
                "sunset" -> android.graphics.Color.parseColor("#FF8A5C")
                "dark" -> android.graphics.Color.parseColor("#8B5CF6")
                else -> android.graphics.Color.parseColor("#6D4AFF")
            }
        }.getOrElse { android.graphics.Color.parseColor("#6D4AFF") }
        bindingValue.orbView.backgroundTintList = android.content.res.ColorStateList.valueOf(tint)
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) ThemeManager.applyDynamicBackground(binding.root)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
