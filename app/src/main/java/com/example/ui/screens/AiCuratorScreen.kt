package com.example.ui.screens

import android.content.Context
import android.graphics.Color as AndroidColor
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.data.ai.AiChannelRecommendation
import com.example.data.ai.AiCuratorTurn
import com.example.data.ai.AiCuratorUiState
import com.example.data.ai.MoodCatalog
import com.example.data.ai.MoodPreset
import com.example.data.local.ChannelEntity
import com.example.ui.components.ChannelLogoAvatar
import com.example.ui.components.LivePulseBadge
import com.example.ui.components.TimeFormatters
import com.example.ui.components.TvFocusButton
import com.example.ui.components.TvFocusContainer
import com.example.ui.components.TvMonochromeChip
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.DeepObsidian
import com.example.ui.theme.NeutralGray
import com.example.ui.theme.PureBlack
import com.example.ui.theme.PureWhite
import kotlinx.coroutines.launch

@Composable
fun AiCuratorScreen(
    isLiveGeminiEnabled: Boolean,
    selectedMood: MoodPreset?,
    turns: List<AiCuratorTurn>,
    uiState: AiCuratorUiState,
    use24HourClock: Boolean,
    onSelectMood: (MoodPreset?) -> Unit,
    onSubmitQuestion: (String, MoodPreset?) -> Unit,
    onWatchChannel: (ChannelEntity) -> Unit,
    onClearConversation: () -> Unit,
    pendingQuery: String? = null,
    focusEntryTrigger: Int = 0,
    canReturnToRail: Boolean = false,
    onRequestRailFocus: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var questionInput by rememberSaveable { mutableStateOf("") }
    var isEditingPrompt by rememberSaveable { mutableStateOf(false) }
    var editTextHasFocus by remember { mutableStateOf(false) }
    val resultsListState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val entryFocusRequester = remember { FocusRequester() }
    val clearButtonFocusRequester = remember { FocusRequester() }
    val promptBoxFocusRequester = remember { FocusRequester() }
    val askButtonFocusRequester = remember { FocusRequester() }
    val firstResultFocusRequester = remember { FocusRequester() }

    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val view = LocalView.current

    val latestTurnId = turns.firstOrNull()?.id
    val isLoading = uiState is AiCuratorUiState.Loading
    val hasFocusableResults = (turns.isEmpty() && !isLoading) ||
        turns.firstOrNull()?.let { it.recommendations.isNotEmpty() || it.followUpSuggestions.isNotEmpty() } == true

    val hideKeyboardOnly: () -> Unit = {
        keyboardController?.hide()
        val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    val dismissKeyboard: () -> Unit = {
        hideKeyboardOnly()
        focusManager.clearFocus(force = true)
    }

    val closePromptEditor: (restorePromptFocus: Boolean) -> Unit = { restorePromptFocus ->
        editTextHasFocus = false
        isEditingPrompt = false
        hideKeyboardOnly()
        if (restorePromptFocus) {
            scope.launch {
                withFrameNanos { }
                withFrameNanos { }
                runCatching { promptBoxFocusRequester.requestFocus() }
            }
        }
    }

    val exitToRail: () -> Unit = {
        editTextHasFocus = false
        isEditingPrompt = false
        dismissKeyboard()
        onRequestRailFocus()
    }

    BackHandler(enabled = isEditingPrompt || canReturnToRail) {
        if (isEditingPrompt) {
            closePromptEditor(true)
        } else {
            exitToRail()
        }
    }

    LaunchedEffect(focusEntryTrigger) {
        if (focusEntryTrigger > 0) {
            editTextHasFocus = false
            isEditingPrompt = false
            withFrameNanos { }
            withFrameNanos { }
            runCatching { entryFocusRequester.requestFocus() }
        }
    }

    // Always scroll back to the top whenever a new prompt starts loading or a new result is prepended
    LaunchedEffect(isLoading, latestTurnId, pendingQuery) {
        if (isLoading || latestTurnId != null) {
            resultsListState.animateScrollToItem(0)
        }
    }

    val submitAndScrollTop: (String, MoodPreset?) -> Unit = { prompt, mood ->
        editTextHasFocus = false
        isEditingPrompt = false
        dismissKeyboard()
        onSubmitQuestion(prompt, mood)
        scope.launch {
            resultsListState.animateScrollToItem(0)
            withFrameNanos { }
            withFrameNanos { }
            runCatching { promptBoxFocusRequester.requestFocus() }
        }
    }

    val sendQuery = {
        val text = questionInput.trim()
        if (text.isNotEmpty() || selectedMood != null) {
            questionInput = ""
            submitAndScrollTop(text, selectedMood)
        } else if (isEditingPrompt) {
            closePromptEditor(true)
        }
    }

    val quickPrompts = remember {
        listOf(
            "Calm space or nature visuals to unwind",
            "Live international news or business debates",
            "Exciting sports or sci-fi stream right now"
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PureBlack)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    if (isEditingPrompt) {
                        closePromptEditor(true)
                        true
                    } else if (canReturnToRail) {
                        exitToRail()
                        true
                    } else {
                        false
                    }
                } else {
                    false
                }
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Clean monochrome header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "AI Guide",
                    style = MaterialTheme.typography.headlineMedium,
                    color = PureWhite
                )
                Text(
                    text = "Pick a mood or ask what to watch right now",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeutralGray
                )
            }
            if (turns.isNotEmpty()) {
                TvFocusButton(
                    label = "Clear",
                    icon = Icons.Filled.DeleteSweep,
                    onClick = {
                        onClearConversation()
                        scope.launch {
                            withFrameNanos { }
                            runCatching { entryFocusRequester.requestFocus() }
                        }
                    },
                    modifier = Modifier
                        .focusRequester(clearButtonFocusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        exitToRail()
                                        true
                                    }
                                    Key.DirectionDown -> {
                                        runCatching { entryFocusRequester.requestFocus() }
                                        true
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                        .testTag("ai_clear_history_button")
                )
            }
        }

        // Compact single-row mood chips
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(
                items = MoodCatalog.presets,
                key = { _, mood -> mood.id },
                contentType = { _, _ -> "mood_chip" }
            ) { index, mood ->
                val isSelected = selectedMood?.id == mood.id
                TvMonochromeChip(
                    label = mood.label,
                    selected = isSelected,
                    onClick = {
                        onSelectMood(mood)
                        submitAndScrollTop(mood.samplePrompt, mood)
                    },
                    modifier = Modifier
                        .then(if (index == 0) Modifier.focusRequester(entryFocusRequester) else Modifier)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionLeft -> if (index == 0) {
                                        exitToRail()
                                        true
                                    } else {
                                        false
                                    }
                                    Key.DirectionUp -> {
                                        if (turns.isNotEmpty()) {
                                            runCatching { clearButtonFocusRequester.requestFocus() }
                                        }
                                        true
                                    }
                                    Key.DirectionDown -> {
                                        runCatching { promptBoxFocusRequester.requestFocus() }
                                        true
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                        .testTag("mood_card_${mood.id}")
                )
            }
        }

        // Clean single-line question bar: keyboard ONLY opens on OK/Click (never on D-pad focus).
        // Keeping the prompt TvFocusContainer mounted until EditText confirms focus prevents Compose
        // from dropping focus and bouncing back to the Left Navigation Rail during view handoff.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                TvFocusContainer(
                    onClick = { isEditingPrompt = true },
                    cornerRadius = 0.dp,
                    unfocusedBackground = CharcoalSurface,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(promptBoxFocusRequester)
                        .focusProperties { canFocus = !editTextHasFocus }
                        .onPreviewKeyEvent { event ->
                            if (isEditingPrompt) return@onPreviewKeyEvent false
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        exitToRail()
                                        true
                                    }
                                    Key.DirectionRight -> {
                                        runCatching { askButtonFocusRequester.requestFocus() }
                                        true
                                    }
                                    Key.DirectionUp -> {
                                        runCatching { entryFocusRequester.requestFocus() }
                                        true
                                    }
                                    Key.DirectionDown -> {
                                        if (hasFocusableResults) {
                                            runCatching { firstResultFocusRequester.requestFocus() }
                                        }
                                        true
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                        .testTag("ai_question_input")
                ) { isFocused, contentColor ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = null,
                            tint = if (isFocused) contentColor else NeutralGray,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = questionInput.ifBlank { "Ask what to watch or describe your mood…" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = when {
                                questionInput.isNotBlank() -> contentColor
                                isFocused -> contentColor.copy(alpha = 0.72f)
                                else -> NeutralGray
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (isFocused && questionInput.isBlank()) {
                            Text(
                                text = "OK to type",
                                style = MaterialTheme.typography.labelSmall,
                                color = contentColor.copy(alpha = 0.65f),
                                maxLines = 1
                            )
                        }
                    }
                }

                if (isEditingPrompt) {
                    InlineAiPromptEditBox(
                        value = questionInput,
                        onValueChange = { questionInput = it },
                        onFocusGained = { editTextHasFocus = true },
                        onSubmit = sendQuery,
                        onCancel = { closePromptEditor(true) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            TvFocusButton(
                label = if (isLoading) "Working…" else "Ask",
                icon = Icons.AutoMirrored.Filled.Send,
                selected = true,
                enabled = true,
                onClick = { if (!isLoading) sendQuery() },
                modifier = Modifier
                    .focusRequester(askButtonFocusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.DirectionLeft -> {
                                    if (!isEditingPrompt) {
                                        runCatching { promptBoxFocusRequester.requestFocus() }
                                        true
                                    } else {
                                        false
                                    }
                                }
                                Key.DirectionUp -> {
                                    runCatching { entryFocusRequester.requestFocus() }
                                    true
                                }
                                Key.DirectionDown -> {
                                    if (hasFocusableResults) {
                                        runCatching { firstResultFocusRequester.requestFocus() }
                                    }
                                    true
                                }
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
                    .testTag("ai_send_button")
            )
        }

        // Pinned live loading banner above the list so users immediately see progress even when older turns exist
        if (isLoading) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CharcoalElevated)
                    .border(1.dp, PureWhite.copy(alpha = 0.5f), RectangleShape)
                    .testTag("ai_loading_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        color = PureWhite,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Analyzing live channels & TV guide…",
                            style = MaterialTheme.typography.titleSmall,
                            color = PureWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        val activePromptText = pendingQuery?.takeIf { it.isNotBlank() }
                        Text(
                            text = if (activePromptText != null) {
                                "Working on: \"$activePromptText\" — new results will appear at the top"
                            } else {
                                "Finding the best matching channels right now…"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = NeutralGray,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = PureWhite,
                    trackColor = BorderSubtle
                )
            }
        } else if (uiState is AiCuratorUiState.Error) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CharcoalElevated)
                    .border(1.dp, PureWhite.copy(alpha = 0.4f), RectangleShape)
                    .padding(14.dp)
                    .testTag("ai_error_banner"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "AI Request Error",
                    style = MaterialTheme.typography.titleSmall,
                    color = PureWhite
                )
                Text(
                    text = uiState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = NeutralGray
                )
            }
        }

        // Results area (always anchored to top on new query / result)
        LazyColumn(
            state = resultsListState,
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            if (turns.isEmpty() && !isLoading) {
                item(key = "quick_prompts", contentType = "quick_prompts") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Quick Prompts",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeutralGray
                        )
                        quickPrompts.forEachIndexed { idx, prompt ->
                            TvFocusContainer(
                                onClick = { submitAndScrollTop(prompt, selectedMood) },
                                cornerRadius = 0.dp,
                                unfocusedBackground = CharcoalSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (idx == 0) Modifier.focusRequester(firstResultFocusRequester) else Modifier
                                    )
                                    .onPreviewKeyEvent { event ->
                                        if (event.type == KeyEventType.KeyDown) {
                                            when (event.key) {
                                                Key.DirectionLeft -> {
                                                    exitToRail()
                                                    true
                                                }
                                                Key.DirectionUp -> if (idx == 0) {
                                                    runCatching { promptBoxFocusRequester.requestFocus() }
                                                    true
                                                } else {
                                                    false
                                                }
                                                else -> false
                                            }
                                        } else {
                                            false
                                        }
                                    }
                                    .testTag("ai_starter_prompt_$idx")
                            ) { _, contentColor ->
                                Text(
                                    text = prompt,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = contentColor
                                )
                            }
                        }
                    }
                }
            }

            itemsIndexed(
                items = turns,
                key = { _, turn -> turn.id },
                contentType = { _, _ -> "ai_turn" }
            ) { index, turn ->
                AiTurnBlock(
                    turn = turn,
                    isLatest = index == 0,
                    showLatestBadge = index == 0 && turns.size > 1,
                    use24HourClock = use24HourClock,
                    firstEntryRequester = if (index == 0) firstResultFocusRequester else null,
                    upFromFirstItemRequester = if (index == 0) promptBoxFocusRequester else null,
                    onRequestRailFocus = exitToRail,
                    onWatchChannel = onWatchChannel,
                    onFollowUpClick = { followUp -> submitAndScrollTop(followUp, selectedMood) }
                )
            }
        }
    }
}

@Composable
private fun InlineAiPromptEditBox(
    value: String,
    onValueChange: (String) -> Unit,
    onFocusGained: () -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val latestOnChange = rememberUpdatedState(onValueChange)
    val latestOnFocusGained = rememberUpdatedState(onFocusGained)
    val latestOnSubmit = rememberUpdatedState(onSubmit)
    val latestOnCancel = rememberUpdatedState(onCancel)

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .background(CharcoalSurface)
            .border(2.dp, PureWhite, RectangleShape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Filled.Edit,
            contentDescription = "Prompt input",
            tint = PureWhite,
            modifier = Modifier.size(16.dp)
        )
        AndroidView(
            factory = { ctx ->
                val showKeyboardFor: (EditText) -> Unit = { target ->
                    target.requestFocus()
                    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    val shown = imm?.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT) == true
                    if (!shown) {
                        @Suppress("DEPRECATION")
                        imm?.showSoftInput(target, InputMethodManager.SHOW_FORCED)
                    }
                }

                object : EditText(ctx) {
                    override fun onKeyPreIme(keyCode: Int, event: KeyEvent?): Boolean {
                        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                            if (event?.action == KeyEvent.ACTION_UP) {
                                val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                imm?.hideSoftInputFromWindow(windowToken, 0)
                                latestOnCancel.value()
                            }
                            return true
                        }
                        return super.onKeyPreIme(keyCode, event)
                    }
                }.apply {
                    hint = "Ask what to watch or describe your mood…"
                    setText(value)
                    setSelection(value.length)
                    setTextColor(AndroidColor.WHITE)
                    setHintTextColor(AndroidColor.parseColor("#9A9A9A"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    background = null
                    isSingleLine = true
                    maxLines = 1
                    gravity = Gravity.CENTER_VERTICAL
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                    isFocusable = true
                    isFocusableInTouchMode = true
                    setPadding(0, 14, 0, 14)
                    runCatching { ResourcesCompat.getFont(ctx, R.font.outfit) }
                        .getOrNull()
                        ?.let { typeface = it }

                    setOnFocusChangeListener { _, hasFocus ->
                        if (hasFocus) {
                            latestOnFocusGained.value()
                        }
                    }

                    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) {
                            showKeyboardFor(this@apply)
                            postDelayed({
                                if (isAttachedToWindow) {
                                    showKeyboardFor(this@apply)
                                }
                            }, 120L)
                        }

                        override fun onViewDetachedFromWindow(v: View) = Unit
                    })

                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                        override fun afterTextChanged(s: Editable?) {
                            latestOnChange.value(s?.toString().orEmpty())
                        }
                    })

                    setOnEditorActionListener { v, actionId, event ->
                        val isSend = actionId == EditorInfo.IME_ACTION_SEND ||
                            actionId == EditorInfo.IME_ACTION_DONE ||
                            actionId == EditorInfo.IME_ACTION_GO ||
                            (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                        if (isSend) {
                            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                            imm?.hideSoftInputFromWindow(v.windowToken, 0)
                            latestOnSubmit.value()
                            true
                        } else {
                            false
                        }
                    }

                    post {
                        if (isAttachedToWindow) {
                            showKeyboardFor(this)
                        }
                    }
                }
            },
            update = { editText ->
                val current = editText.text?.toString().orEmpty()
                if (current != value) {
                    editText.setText(value)
                    editText.setSelection(value.length)
                }
            },
            onRelease = { editText ->
                val imm = editText.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(editText.windowToken, 0)
            },
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 46.dp)
                .testTag("ai_question_input_active")
        )
    }
}

@Composable
private fun AiTurnBlock(
    turn: AiCuratorTurn,
    isLatest: Boolean,
    showLatestBadge: Boolean,
    use24HourClock: Boolean,
    firstEntryRequester: FocusRequester?,
    upFromFirstItemRequester: FocusRequester?,
    onRequestRailFocus: () -> Unit,
    onWatchChannel: (ChannelEntity) -> Unit,
    onFollowUpClick: (String) -> Unit
) {
    val lastRecFocusRequester = remember(turn.id) { FocusRequester() }
    val firstFollowUpRequester = remember(turn.id) { FocusRequester() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(DeepObsidian)
            .border(
                width = 1.dp,
                color = if (isLatest) PureWhite.copy(alpha = 0.35f) else BorderSubtle,
                shape = RectangleShape
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = turn.userQuery,
                style = MaterialTheme.typography.titleSmall,
                color = NeutralGray,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (showLatestBadge) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "LATEST",
                    style = MaterialTheme.typography.labelSmall,
                    color = PureBlack,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(PureWhite)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        Text(
            text = turn.summaryReply,
            style = MaterialTheme.typography.bodyMedium,
            color = PureWhite
        )

        turn.recommendations.forEachIndexed { recIdx, rec ->
            val isFirstRec = recIdx == 0
            val isLastRec = recIdx == turn.recommendations.lastIndex
            AiChannelRow(
                rec = rec,
                use24HourClock = use24HourClock,
                onWatchClick = { onWatchChannel(rec.channel) },
                modifier = Modifier
                    .then(
                        if (isFirstRec && firstEntryRequester != null) {
                            Modifier.focusRequester(firstEntryRequester)
                        } else {
                            Modifier
                        }
                    )
                    .then(
                        if (isLastRec) {
                            Modifier.focusRequester(lastRecFocusRequester)
                        } else {
                            Modifier
                        }
                    )
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.DirectionLeft -> {
                                    onRequestRailFocus()
                                    true
                                }
                                Key.DirectionUp -> if (isFirstRec && upFromFirstItemRequester != null) {
                                    runCatching { upFromFirstItemRequester.requestFocus() }
                                    true
                                } else {
                                    false
                                }
                                Key.DirectionDown -> if (isLastRec && turn.followUpSuggestions.isNotEmpty()) {
                                    runCatching { firstFollowUpRequester.requestFocus() }
                                    true
                                } else {
                                    false
                                }
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
            )
        }

        if (turn.followUpSuggestions.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(
                    items = turn.followUpSuggestions,
                    key = { idx, suggestion -> "${turn.id}_fu_${idx}_$suggestion" },
                    contentType = { _, _ -> "follow_up_chip" }
                ) { fuIdx, suggestion ->
                    val entryModifier = if (fuIdx == 0 && turn.recommendations.isEmpty() && firstEntryRequester != null) {
                        Modifier.focusRequester(firstEntryRequester)
                    } else {
                        Modifier
                    }
                    TvMonochromeChip(
                        label = suggestion,
                        selected = false,
                        onClick = { onFollowUpClick(suggestion) },
                        modifier = Modifier
                            .then(if (fuIdx == 0) Modifier.focusRequester(firstFollowUpRequester) else Modifier)
                            .then(entryModifier)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionLeft -> if (fuIdx == 0) {
                                            onRequestRailFocus()
                                            true
                                        } else {
                                            false
                                        }
                                        Key.DirectionUp -> {
                                            if (turn.recommendations.isNotEmpty()) {
                                                runCatching { lastRecFocusRequester.requestFocus() }
                                                true
                                            } else if (upFromFirstItemRequester != null) {
                                                runCatching { upFromFirstItemRequester.requestFocus() }
                                                true
                                            } else {
                                                false
                                            }
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun AiChannelRow(
    rec: AiChannelRecommendation,
    use24HourClock: Boolean,
    onWatchClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TvFocusContainer(
        onClick = onWatchClick,
        cornerRadius = 0.dp,
        unfocusedBackground = CharcoalSurface,
        contentPadding = PaddingValues(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("ai_rec_channel_${rec.channel.number}")
    ) { isFocused, contentColor ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ChannelLogoAvatar(channel = rec.channel, size = 40.dp)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${rec.channel.number} • ${rec.channel.name}",
                        style = MaterialTheme.typography.titleSmall,
                        color = contentColor,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    LivePulseBadge(inverted = isFocused)
                    Text(
                        text = "${rec.matchScore}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isFocused) contentColor.copy(alpha = 0.75f) else NeutralGray
                    )
                }
                if (rec.currentProgram != null) {
                    Text(
                        text = "${rec.currentProgram.title} • ${
                            TimeFormatters.formatTimeRange(
                                rec.currentProgram.startTimeMs,
                                rec.currentProgram.endTimeMs,
                                use24HourClock
                            )
                        }",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isFocused) contentColor.copy(alpha = 0.85f) else PureWhite.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = rec.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isFocused) contentColor.copy(alpha = 0.7f) else NeutralGray,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Crisp non-focusable monochrome Watch badge (entire row launches channel on OK)
            Row(
                modifier = Modifier
                    .background(if (isFocused) PureBlack else PureWhite)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("ai_watch_now_${rec.channel.number}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = if (isFocused) PureWhite else PureBlack,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Watch",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isFocused) PureWhite else PureBlack
                )
            }
        }
    }
}
