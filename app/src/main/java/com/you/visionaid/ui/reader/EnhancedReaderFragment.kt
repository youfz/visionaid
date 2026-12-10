package com.you.visionaid.ui.reader

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.you.visionaid.R
import com.you.visionaid.VisionAidApplication
import com.you.visionaid.databinding.FragmentEnhancedReaderBinding
import com.you.visionaid.ui.camera.VisualModeBottomSheet
import com.you.visionaid.viewmodel.ReadingUiState
import com.you.visionaid.viewmodel.ReadingViewModel
import kotlinx.coroutines.launch

/** 大字增强阅读页，实时响应字号与视觉模式。 */
class EnhancedReaderFragment : Fragment() {
    private var _binding: FragmentEnhancedReaderBinding? = null
    private val binding get() = requireNotNull(_binding)
    private var playback: ReadingPlaybackControls? = null
    private val viewModel: ReadingViewModel by activityViewModels {
        val app = requireActivity().application as VisionAidApplication
        ReadingViewModel.Factory(
            app.appContainer.ocrEngine,
            app.appContainer.fontPreferences,
            resources,
        )
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        _binding = FragmentEnhancedReaderBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        playback = ReadingPlaybackControls(binding.readingText, binding.readerSpeakButton, R.string.speak, state)
        binding.backButton.setOnClickListener { findNavController().navigateUp() }
        binding.changeModeButton.setOnClickListener { VisualModeBottomSheet().show(childFragmentManager, "mode") }
        binding.decreaseButton.setOnClickListener { viewModel.decreaseReadingFont() }
        binding.increaseButton.setOnClickListener { viewModel.increaseReadingFont() }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect(::render)
            }
        }
    }

    private fun render(state: ReadingUiState) {
        playback?.render(state)
        val background = state.mode.backgroundColor
        val foreground = state.mode.foregroundColor
        binding.readerRoot.setBackgroundColor(background)
        binding.readingText.setTextColor(foreground)
        binding.readerTitle.setTextColor(foreground)
        binding.backButton.iconTint = ColorStateList.valueOf(foreground)
        binding.changeModeButton.setTextColor(foreground)
        binding.changeModeButton.strokeColor = ColorStateList.valueOf(foreground)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        playback?.save(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        playback?.pause()
        super.onStop()
    }

    override fun onDestroyView() {
        playback?.close()
        playback = null
        _binding = null
        super.onDestroyView()
    }
}
