package com.huawo.nt.sdkdemo.ui.features

import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.Spanned
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import com.huawo.nt.sdkdemo.R
import com.huawo.nt.sdkdemo.databinding.FragmentEventReminderEditBinding
import com.huawo.nt.sdkdemo.databinding.FragmentEventReminderListBinding
import com.huawo.nt.sdkdemo.databinding.ItemEventReminderBinding
import com.huawo.nt.sdkdemo.ui.ViewModelFactory
import com.huawo.sdk.bluetoothsdk.interfaces.ops.models.ReminderType
import java.util.Locale
import kotlinx.coroutines.launch

/** Lists device event reminders and opens the editor used by the watch Reminder screen. */
class EventReminderListFragment : Fragment() {
    private var _binding: FragmentEventReminderListBinding? = null
    private val binding get() = _binding!!
    private val viewModel: EventReminderListViewModel by viewModels { ViewModelFactory() }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentEventReminderListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.toolbar.setNavigationOnClickListener { parentFragmentManager.popBackStack() }
        binding.toolbar.inflateMenu(R.menu.menu_event_reminder)
        binding.toolbar.setOnMenuItemClickListener {
            if (it.itemId == R.id.action_refresh_event_reminder) {
                viewModel.refresh()
                true
            } else {
                false
            }
        }
        binding.btnAdd.setOnClickListener {
            val state = viewModel.uiState.value
            if (state.busy) return@setOnClickListener
            if (state.items.size >= MAX_COUNT) {
                viewModel.showLimit()
            } else {
                openEdit(null)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { render(it) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.refresh()
    }

    private fun render(state: EventReminderListViewModel.State) {
        val abbr = resources.getStringArray(R.array.event_reminder_week_abbr)
        val container = binding.reminderList
        container.removeAllViews()
        state.items.forEachIndexed { index, item ->
            if (index > 0) container.addView(separator())
            val row = ItemEventReminderBinding.inflate(layoutInflater, container, false)
            row.reminderTime.text = String.format(Locale.getDefault(), "%02d:%02d", item.hour, item.minute)
            row.reminderTitle.text = item.content.ifBlank { getString(typeNameRes(item.type)) }
            row.reminderWeek.text = WEEK_DISPLAY_ORDER
                .filter { it in item.week }
                .mapNotNull { abbr.getOrNull(it) }
                .joinToString(" ")
            row.reminderContent.setOnClickListener {
                if (!viewModel.uiState.value.busy) openEdit(item)
            }
            row.reminderSwitch.setOnCheckedChangeListener(null)
            row.reminderSwitch.isChecked = item.on
            row.reminderSwitch.isEnabled = !state.busy
            row.reminderSwitch.setOnCheckedChangeListener { _, checked ->
                if (checked != item.on && !viewModel.setOn(item.id, checked)) {
                    row.reminderSwitch.isChecked = item.on
                }
            }
            row.btnDelete.isEnabled = !state.busy
            row.btnDelete.setOnClickListener { confirmDelete(item.id) }
            container.addView(row.root)
        }
        binding.emptyText.isVisible = state.loaded && state.items.isEmpty()
        binding.hintText.text = getString(R.string.event_reminder_hint, MAX_COUNT)
        binding.btnAdd.isEnabled = !state.busy
        binding.toolbar.menu.findItem(R.id.action_refresh_event_reminder)?.isEnabled = !state.busy
        binding.statusProgress.isVisible = state.busy
        binding.statusText.isVisible = state.message.isNotBlank()
        binding.statusText.text = state.message
    }

    private fun separator(): View =
        View(requireContext()).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (1 * resources.displayMetrics.density).toInt().coerceAtLeast(1),
            )
            setBackgroundColor(resources.getColor(R.color.home_separator, requireContext().theme))
        }

    private fun confirmDelete(id: Int) {
        if (viewModel.uiState.value.busy) return
        MaterialAlertDialogBuilder(requireContext())
            .setMessage(R.string.event_reminder_delete_confirm)
            .setPositiveButton(R.string.ecard_delete) { _, _ -> viewModel.delete(id) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun openEdit(item: EventReminder?) {
        parentFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, EventReminderEditFragment.newInstance(item))
            .addToBackStack("event_reminder_edit")
            .commit()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

class EventReminderEditFragment : Fragment() {
    private var _binding: FragmentEventReminderEditBinding? = null
    private val binding get() = _binding!!
    private val viewModel: EventReminderEditViewModel by viewModels { ViewModelFactory() }
    private var rendering = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentEventReminderEditBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.toolbar.setNavigationOnClickListener { parentFragmentManager.popBackStack() }
        binding.contentInput.filters = arrayOf(
            EventReminderContentFilter(),
            InputFilter.LengthFilter(MAX_CONTENT_LENGTH),
        )
        binding.contentInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!rendering) viewModel.setContent(s?.toString().orEmpty())
            }
        })
        typeButtons().forEach { button ->
            val type = runCatching { ReminderType.valueOf(button.tag as String) }.getOrNull()
            button.setOnClickListener { type?.let(viewModel::setType) }
        }
        dayButtons().forEach { button ->
            val day = (button.tag as? String)?.toIntOrNull()
            button.setOnClickListener { day?.let(viewModel::toggleDay) }
        }
        binding.timeValue.setOnClickListener { showTimePicker() }
        binding.btnSave.setOnClickListener { viewModel.save() }
        viewModel.start(readExisting())
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.uiState.collect { render(it) } }
                launch {
                    viewModel.close.collect {
                        if (isAdded) parentFragmentManager.popBackStack()
                    }
                }
            }
        }
    }

    private fun render(state: EventReminderEditViewModel.State) {
        rendering = true
        try {
            val custom = state.draft.type == ReminderType.Custom
            val editable = custom && !state.busy
            if (binding.contentInput.text?.toString() != state.draft.content) {
                binding.contentInput.setText(state.draft.content)
                binding.contentInput.setSelection(binding.contentInput.text?.length ?: 0)
            }
            binding.contentInput.isEnabled = editable
            binding.contentInput.isFocusable = editable
            binding.contentInput.isFocusableInTouchMode = editable
            if (!editable) binding.contentInput.clearFocus()
            binding.timeValue.text = String.format(Locale.getDefault(), "%02d:%02d", state.draft.hour, state.draft.minute)
            binding.timeValue.isEnabled = !state.busy
            typeButtons().forEach { button ->
                val selected = (button.tag as? String) == state.draft.type.name
                paintChoice(button, selected, !state.busy)
            }
            dayButtons().forEach { button ->
                val day = (button.tag as? String)?.toIntOrNull()
                paintChoice(button, day != null && day in state.draft.week, !state.busy)
            }
            binding.btnSave.isEnabled = state.canSave
            binding.statusProgress.isVisible = state.busy
            binding.statusText.isVisible = state.message.isNotBlank()
            binding.statusText.text = state.message
        } finally {
            rendering = false
        }
    }

    private fun showTimePicker() {
        val state = viewModel.uiState.value
        if (state.busy) return
        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(TimeFormat.CLOCK_24H)
            .setHour(state.draft.hour)
            .setMinute(state.draft.minute)
            .setTitleText(R.string.event_reminder_time)
            .build()
        picker.addOnPositiveButtonClickListener { viewModel.setTime(picker.hour, picker.minute) }
        picker.show(childFragmentManager, "event_reminder_time")
    }

    private fun paintChoice(button: MaterialButton, selected: Boolean, enabled: Boolean) {
        val background = if (selected) R.color.home_accent else R.color.home_tile
        val text = if (selected) android.R.color.white else R.color.home_text
        button.isEnabled = enabled
        button.backgroundTintList = ColorStateList.valueOf(
            resources.getColor(background, requireContext().theme),
        )
        button.setTextColor(resources.getColor(text, requireContext().theme))
        button.alpha = if (enabled) 1f else 0.45f
    }

    private fun typeButtons() = listOf(
        binding.typeMeeting,
        binding.typeSleep,
        binding.typeEvent,
        binding.typeSport,
        binding.typeMedicine,
        binding.typeEat,
        binding.typeBill,
        binding.typeCustom,
    )

    private fun dayButtons() = listOf(
        binding.daySun,
        binding.dayMon,
        binding.dayTue,
        binding.dayWed,
        binding.dayThu,
        binding.dayFri,
        binding.daySat,
    )

    private fun readExisting(): EventReminder? {
        val args = arguments ?: return null
        if (!args.getBoolean(ARG_PRESENT)) return null
        val type = ReminderType.valueOf(args.getInt(ARG_TYPE))
        return EventReminder(
            id = args.getInt(ARG_ID),
            on = args.getBoolean(ARG_ON),
            type = type,
            content = args.getString(ARG_CONTENT).orEmpty(),
            hour = args.getInt(ARG_HOUR),
            minute = args.getInt(ARG_MINUTE),
            week = weekFromMask(args.getInt(ARG_WEEK)),
        )
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_PRESENT = "present"
        private const val ARG_ID = "id"
        private const val ARG_ON = "on"
        private const val ARG_TYPE = "type"
        private const val ARG_CONTENT = "content"
        private const val ARG_HOUR = "hour"
        private const val ARG_MINUTE = "minute"
        private const val ARG_WEEK = "week"

        fun newInstance(item: EventReminder?): EventReminderEditFragment =
            EventReminderEditFragment().apply {
                arguments = if (item == null) {
                    bundleOf(ARG_PRESENT to false)
                } else {
                    bundleOf(
                        ARG_PRESENT to true,
                        ARG_ID to item.id,
                        ARG_ON to item.on,
                        ARG_TYPE to item.type.value,
                        ARG_CONTENT to item.content,
                        ARG_HOUR to item.hour,
                        ARG_MINUTE to item.minute,
                        ARG_WEEK to weekMask(item.week),
                    )
                }
            }
    }
}

/** Drops spaces and line breaks, then keeps the title within 15 characters. */
private class EventReminderContentFilter : InputFilter {
    override fun filter(
        source: CharSequence,
        start: Int,
        end: Int,
        dest: Spanned,
        dstart: Int,
        dend: Int,
    ): CharSequence? {
        val raw = source.subSequence(start, end).toString()
        val cleaned = raw.replace(" ", "").replace("\n", "").replace("\r", "")
        val room = MAX_CONTENT_LENGTH - (dest.length - (dend - dstart))
        if (room <= 0) return if (raw.isEmpty()) null else ""
        val limited = cleaned.take(room)
        return if (limited == raw) null else limited
    }
}
