package com.ytsub.downloader

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.ytsub.downloader.core.AiEditingPromptBuilder
import com.ytsub.downloader.core.FileSaver
import com.ytsub.downloader.core.SubtitleConverter
import com.ytsub.downloader.core.SubtitleLinkBuilder
import com.ytsub.downloader.core.YouTubeCaptionFetcher
import com.ytsub.downloader.core.YouTubeUrlParser
import com.ytsub.downloader.data.HistoryStore
import com.ytsub.downloader.databinding.ActivityMainBinding
import com.ytsub.downloader.databinding.DialogPreviewBinding
import com.ytsub.downloader.model.CaptionTrack
import com.ytsub.downloader.model.SubtitleFormat
import com.ytsub.downloader.model.TranslationLanguage
import com.ytsub.downloader.model.VideoCaptionsResult
import com.ytsub.downloader.model.HistoryItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var historyStore: HistoryStore
    private lateinit var subtitleAdapter: SubtitleAdapter
    private lateinit var historyAdapter: HistoryAdapter

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var currentResult: VideoCaptionsResult? = null
    private var selectedTrack: CaptionTrack? = null
    private var selectedFormat: SubtitleFormat = SubtitleFormat.SRT
    private var selectedTranslateLang: String? = null
    private var translationOptions: List<TranslationLanguage?> = listOf(null)
    private var pendingStorageAction: (() -> Unit)? = null

    private var selectedAiPreset: AiEditingPromptBuilder.EditingPreset =
        AiEditingPromptBuilder.EditingPreset.VIRAL_SHORTS
    private var selectedClipCount: Int = 5
    private var selectedClipLength: AiEditingPromptBuilder.ClipLength =
        AiEditingPromptBuilder.ClipLength.STANDARD_30_60
    private var selectedAiLanguage: AiEditingPromptBuilder.OutputLanguage =
        AiEditingPromptBuilder.OutputLanguage.HINGLISH

    private var cachedCuesKey: String? = null
    private var cachedCues: List<SubtitleConverter.Cue>? = null

    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pendingStorageAction
            pendingStorageAction = null
            if (granted && action != null) {
                action()
            } else if (!granted) {
                showSnackbar("Storage permission is required on Android 9 and below to save files.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySafeAreaInsets()

        historyStore = HistoryStore(this)
        setupRecyclerViews()
        setupAiEditingControls()
        setupListeners()
        refreshHistoryUi()

        handleSharedIntent(intent)
    }

    private fun applySafeAreaInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }
        ViewCompat.requestApplyInsets(binding.rootContainer)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedIntent(intent)
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun setupRecyclerViews() {
        subtitleAdapter = SubtitleAdapter(
            onSelect = { track ->
                selectedTrack = track
                subtitleAdapter.setSelected(track)
                updateDirectLinkCard()
                binding.rootScroll.smoothScrollTo(0, binding.directLinkCard.top)
            },
            onCopyLink = { track ->
                copyText(
                    label = "Subtitle download link",
                    text = SubtitleLinkBuilder.buildDirectLink(track, selectedFormat, selectedTranslateLang),
                    toastMessage = getString(R.string.msg_link_copied)
                )
            },
            onDownload = { track ->
                requestDownload(track)
            }
        )
        binding.tracksRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.tracksRecyclerView.adapter = subtitleAdapter

        historyAdapter = HistoryAdapter { item ->
            binding.urlEditText.setText(item.watchUrl)
            binding.urlEditText.setSelection(item.watchUrl.length)
            fetchSubtitles(item.watchUrl)
        }
        binding.historyRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.historyRecyclerView.adapter = historyAdapter
    }

    private fun setupListeners() {
        binding.pasteButton.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            if (clipText.isBlank()) {
                showSnackbar(getString(R.string.msg_clipboard_empty))
            } else {
                binding.urlEditText.setText(clipText.trim())
                binding.urlEditText.setSelection(binding.urlEditText.text?.length ?: 0)
                if (YouTubeUrlParser.extractVideoId(clipText) != null) {
                    fetchSubtitles(clipText)
                }
            }
        }

        binding.fetchButton.setOnClickListener {
            fetchSubtitles(binding.urlEditText.text?.toString().orEmpty())
        }

        binding.urlEditText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                fetchSubtitles(binding.urlEditText.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }

        binding.formatChipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            selectedFormat = when (checkedId) {
                R.id.chipSrt -> SubtitleFormat.SRT
                R.id.chipVtt -> SubtitleFormat.VTT
                R.id.chipTxt -> SubtitleFormat.TXT
                R.id.chipJson -> SubtitleFormat.JSON3
                R.id.chipXml -> SubtitleFormat.XML
                else -> SubtitleFormat.SRT
            }
            binding.timestampsSwitch.visibility =
                if (selectedFormat == SubtitleFormat.TXT) View.VISIBLE else View.GONE
            updateDirectLinkCard()
        }

        binding.translateDropdown.setOnItemClickListener { _, _, position, _ ->
            selectedTranslateLang = translationOptions.getOrNull(position)?.languageCode
            updateDirectLinkCard()
        }

        binding.copyLinkButton.setOnClickListener {
            val url = currentDirectLink() ?: return@setOnClickListener
            copyText("Subtitle download link", url, getString(R.string.msg_link_copied))
        }

        binding.openLinkButton.setOnClickListener {
            val url = currentDirectLink() ?: return@setOnClickListener
            openUrlInBrowser(url)
        }

        binding.shareLinkButton.setOnClickListener {
            val url = currentDirectLink() ?: return@setOnClickListener
            val title = currentResult?.title ?: "YouTube Subtitles"
            val label = selectedTrack?.displayLabel ?: "Subtitles"
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "$title ($label - ${selectedFormat.label})")
                putExtra(Intent.EXTRA_TEXT, url)
            }
            startActivity(Intent.createChooser(shareIntent, "Share subtitle download link"))
        }

        binding.downloadSelectedButton.setOnClickListener {
            val track = selectedTrack ?: return@setOnClickListener
            requestDownload(track)
        }

        binding.previewSelectedButton.setOnClickListener {
            val track = selectedTrack ?: return@setOnClickListener
            previewTrack(track)
        }

        binding.filterEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                subtitleAdapter.filter(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.clearHistoryButton.setOnClickListener {
            historyStore.clear()
            refreshHistoryUi()
        }

        binding.aiPresetChipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            selectedAiPreset = when (checkedIds.firstOrNull()) {
                R.id.chipPresetShorts -> AiEditingPromptBuilder.EditingPreset.VIRAL_SHORTS
                R.id.chipPresetHighlights -> AiEditingPromptBuilder.EditingPreset.BEST_HIGHLIGHTS
                R.id.chipPresetRoughCut -> AiEditingPromptBuilder.EditingPreset.ROUGH_CUT
                R.id.chipPresetChapters -> AiEditingPromptBuilder.EditingPreset.CHAPTERS
                R.id.chipPresetCustom -> AiEditingPromptBuilder.EditingPreset.CUSTOM
                else -> AiEditingPromptBuilder.EditingPreset.VIRAL_SHORTS
            }
            updateAiPresetControlsVisibility()
            refreshCachedPromptHint()
        }

        binding.smartGroupSwitch.setOnCheckedChangeListener { _, _ ->
            refreshCachedPromptHint()
        }

        binding.copyAiPromptButton.setOnClickListener {
            runWithAiPrompt { _, _, prompt ->
                val tokens = AiEditingPromptBuilder.estimateTokens(prompt)
                copyText(
                    label = "AI video editing prompt",
                    text = prompt,
                    toastMessage = getString(R.string.msg_ai_prompt_copied, tokens)
                )
            }
        }

        binding.shareAiPromptButton.setOnClickListener {
            runWithAiPrompt { video, track, prompt ->
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(
                        Intent.EXTRA_SUBJECT,
                        "AI Editing Prompt: ${video.title} (${track.languageCode})"
                    )
                    putExtra(Intent.EXTRA_TEXT, prompt)
                }
                startActivity(Intent.createChooser(shareIntent, "Send prompt to AI app"))
            }
        }

        binding.previewAiPromptButton.setOnClickListener {
            runWithAiPrompt { _, track, prompt ->
                showAiPromptPreviewDialog(track, prompt)
            }
        }

        binding.saveAiPromptButton.setOnClickListener {
            runWithStoragePermission {
                runWithAiPrompt { video, track, prompt ->
                    saveAiPromptFile(video, track, prompt)
                }
            }
        }
    }

    private fun setupAiEditingControls() {
        val counts = listOf(3, 5, 8, 10)
        val countAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_dropdown_item_1line,
            counts.map { "$it" }
        )
        binding.clipCountDropdown.setAdapter(countAdapter)
        binding.clipCountDropdown.setText("$selectedClipCount", false)
        binding.clipCountDropdown.setOnItemClickListener { _, _, position, _ ->
            selectedClipCount = counts[position]
            refreshCachedPromptHint()
        }

        val lengths = AiEditingPromptBuilder.ClipLength.entries
        val lengthAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_dropdown_item_1line,
            lengths.map { it.label }
        )
        binding.clipLengthDropdown.setAdapter(lengthAdapter)
        binding.clipLengthDropdown.setText(selectedClipLength.label, false)
        binding.clipLengthDropdown.setOnItemClickListener { _, _, position, _ ->
            selectedClipLength = lengths[position]
            refreshCachedPromptHint()
        }

        val languages = AiEditingPromptBuilder.OutputLanguage.entries
        val langAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_dropdown_item_1line,
            languages.map { it.label }
        )
        binding.aiLangDropdown.setAdapter(langAdapter)
        binding.aiLangDropdown.setText(selectedAiLanguage.label, false)
        binding.aiLangDropdown.setOnItemClickListener { _, _, position, _ ->
            selectedAiLanguage = languages[position]
            refreshCachedPromptHint()
        }

        updateAiPresetControlsVisibility()
    }

    private fun updateAiPresetControlsVisibility() {
        val isCustom = selectedAiPreset == AiEditingPromptBuilder.EditingPreset.CUSTOM
        val needsClipOptions =
            selectedAiPreset == AiEditingPromptBuilder.EditingPreset.VIRAL_SHORTS ||
                selectedAiPreset == AiEditingPromptBuilder.EditingPreset.BEST_HIGHLIGHTS
        binding.customAiPromptLayout.visibility = if (isCustom) View.VISIBLE else View.GONE
        binding.clipCountLayout.visibility = if (needsClipOptions) View.VISIBLE else View.GONE
        binding.clipLengthLayout.visibility = if (needsClipOptions) View.VISIBLE else View.GONE
    }

    private fun handleSharedIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val videoId = YouTubeUrlParser.extractVideoId(sharedText) ?: return
        val normalized = YouTubeUrlParser.normalizeWatchUrl(videoId)
        binding.urlEditText.setText(normalized)
        binding.urlEditText.setSelection(normalized.length)
        fetchSubtitles(normalized)
    }

    private fun fetchSubtitles(rawInput: String) {
        hideKeyboard()
        val videoId = YouTubeUrlParser.extractVideoId(rawInput)
        if (videoId == null) {
            showError(getString(R.string.error_invalid_url))
            return
        }

        setLoading(true)
        hideError()

        uiScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    YouTubeCaptionFetcher.fetchVideoCaptions(videoId)
                }
                displayResult(result)
            } catch (e: Exception) {
                clearResults()
                showError(e.message ?: "Failed to fetch subtitle links from YouTube.")
            } finally {
                setLoading(false)
            }
        }
    }

    private fun displayResult(result: VideoCaptionsResult) {
        currentResult = result
        selectedTranslateLang = null
        cachedCuesKey = null
        cachedCues = null
        binding.aiPromptHintText.visibility = View.GONE

        binding.videoCard.visibility = View.VISIBLE
        binding.videoTitleText.text = result.title
        val duration = SubtitleConverter.formatDuration(result.durationSeconds)
        binding.videoMetaText.text = buildString {
            append(result.author)
            if (duration.isNotEmpty()) {
                append(" • ")
                append(duration)
            }
        }

        val manualCount = result.tracks.count { !it.isAutoGenerated }
        val autoCount = result.tracks.size - manualCount
        binding.trackSummaryText.text =
            "${result.tracks.size} track(s) ($manualCount manual, $autoCount auto) • ${result.sourceUsed}"

        loadThumbnail(result.thumbnailUrl)

        if (result.tracks.isEmpty()) {
            selectedTrack = null
            binding.optionsCard.visibility = View.GONE
            binding.directLinkCard.visibility = View.GONE
            binding.aiEditingCard.visibility = View.GONE
            binding.tracksCard.visibility = View.GONE
            showError(getString(R.string.error_no_tracks))
            return
        }

        // Save to recent history
        val updatedHistory = historyStore.add(
            HistoryItem(
                videoId = result.videoId,
                title = result.title,
                author = result.author,
                trackCount = result.tracks.size,
                timestampMs = System.currentTimeMillis()
            )
        )
        historyAdapter.submit(updatedHistory)
        binding.historyCard.visibility = View.VISIBLE

        // Prefer English manual -> English auto -> first manual -> first available
        selectedTrack = result.tracks.firstOrNull {
            !it.isAutoGenerated && it.languageCode.startsWith("en", ignoreCase = true)
        } ?: result.tracks.firstOrNull {
            it.languageCode.startsWith("en", ignoreCase = true)
        } ?: result.tracks.first()

        setupTranslationDropdown(result.translationLanguages)
        binding.optionsCard.visibility = View.VISIBLE
        binding.directLinkCard.visibility = View.VISIBLE
        binding.aiEditingCard.visibility = View.VISIBLE
        binding.tracksCard.visibility = View.VISIBLE
        binding.tracksHeaderText.text = "${getString(R.string.label_available_tracks)} (${result.tracks.size})"
        binding.filterInputLayout.visibility = if (result.tracks.size > 4) View.VISIBLE else View.GONE
        binding.filterEditText.setText("")

        subtitleAdapter.submitTracks(result.tracks, selectedTrack)
        updateDirectLinkCard()
    }

    private fun setupTranslationDropdown(apiLanguages: List<TranslationLanguage>) {
        val langs = if (apiLanguages.isNotEmpty()) apiLanguages else DEFAULT_TRANSLATION_LANGUAGES
        translationOptions = buildList {
            add(null)
            addAll(langs)
        }
        val labels = translationOptions.map { lang ->
            if (lang == null) {
                getString(R.string.translate_original)
            } else {
                "${lang.name} (${lang.languageCode})"
            }
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, labels)
        binding.translateDropdown.setAdapter(adapter)
        binding.translateDropdown.setText(labels.first(), false)
    }

    private fun updateDirectLinkCard() {
        val track = selectedTrack ?: return
        val link = SubtitleLinkBuilder.buildDirectLink(track, selectedFormat, selectedTranslateLang)
        binding.directLinkText.text = link

        val targetLang = selectedTranslateLang?.takeIf {
            it.isNotBlank() && !it.equals(track.languageCode, ignoreCase = true)
        }
        val badgeText = buildString {
            append(track.languageCode.uppercase())
            if (targetLang != null) {
                append(" → ")
                append(targetLang.uppercase())
            }
            append(" • ")
            append(selectedFormat.label)
        }
        binding.selectedTrackBadge.text = badgeText
        if (track.isAutoGenerated) {
            binding.selectedTrackBadge.setBackgroundResource(R.drawable.bg_badge_auto)
            binding.selectedTrackBadge.setTextColor(ContextCompat.getColor(this, R.color.badge_auto_fg))
        } else {
            binding.selectedTrackBadge.setBackgroundResource(R.drawable.bg_badge_manual)
            binding.selectedTrackBadge.setTextColor(ContextCompat.getColor(this, R.color.badge_manual_fg))
        }
        refreshCachedPromptHint()
    }

    private fun currentDirectLink(): String? {
        val track = selectedTrack ?: return null
        return SubtitleLinkBuilder.buildDirectLink(track, selectedFormat, selectedTranslateLang)
    }

    private fun runWithStoragePermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingStorageAction = action
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        action()
    }

    private fun requestDownload(track: CaptionTrack) {
        runWithStoragePermission { executeDownload(track) }
    }

    private fun currentCueCacheKey(track: CaptionTrack, translateLang: String?): String =
        "${track.baseUrl}|${translateLang.orEmpty()}"

    private fun currentPromptOptions(): AiEditingPromptBuilder.PromptOptions =
        AiEditingPromptBuilder.PromptOptions(
            preset = selectedAiPreset,
            clipCount = selectedClipCount,
            clipLength = selectedClipLength,
            outputLanguage = selectedAiLanguage,
            customInstruction = binding.customAiPromptEditText.text?.toString().orEmpty(),
            groupCues = binding.smartGroupSwitch.isChecked,
            includeVideoUrl = true
        )

    private fun refreshCachedPromptHint() {
        val result = currentResult ?: return
        val track = selectedTrack ?: return
        val key = currentCueCacheKey(track, selectedTranslateLang)
        val cues = cachedCues
        if (cachedCuesKey != key || cues.isNullOrEmpty()) {
            binding.aiPromptHintText.visibility = View.GONE
            return
        }
        val options = currentPromptOptions()
        val groupedCount = if (options.groupCues) {
            AiEditingPromptBuilder.groupCues(cues).size
        } else {
            cues.size
        }
        val prompt = AiEditingPromptBuilder.buildPrompt(
            video = result,
            track = track,
            rawCues = cues,
            options = options,
            translateToLang = selectedTranslateLang
        )
        val estTokens = AiEditingPromptBuilder.estimateTokens(prompt)
        binding.aiPromptHintText.text =
            "Ready • ${cues.size} cues → $groupedCount blocks • ~$estTokens est. tokens"
        binding.aiPromptHintText.visibility = View.VISIBLE
    }

    private fun runWithAiPrompt(
        onReady: (VideoCaptionsResult, CaptionTrack, String) -> Unit
    ) {
        val result = currentResult ?: return
        val track = selectedTrack ?: return
        val translateLang = selectedTranslateLang
        val key = currentCueCacheKey(track, translateLang)
        val options = currentPromptOptions()

        val existingCues = if (cachedCuesKey == key) cachedCues else null
        if (existingCues != null) {
            val prompt = AiEditingPromptBuilder.buildPrompt(
                video = result,
                track = track,
                rawCues = existingCues,
                options = options,
                translateToLang = translateLang
            )
            refreshCachedPromptHint()
            onReady(result, track, prompt)
            return
        }

        setLoading(true)
        showSnackbar(getString(R.string.msg_preparing_prompt))

        uiScope.launch {
            try {
                val cues = withContext(Dispatchers.IO) {
                    val raw = YouTubeCaptionFetcher.downloadSubtitlePayload(track, "json3", translateLang)
                    val parsed = SubtitleConverter.parseCues(raw)
                    if (parsed.isEmpty()) {
                        throw YouTubeCaptionFetcher.CaptionFetchException(
                            "Could not parse subtitle timestamps for this track."
                        )
                    }
                    parsed
                }
                cachedCuesKey = key
                cachedCues = cues
                refreshCachedPromptHint()
                val prompt = AiEditingPromptBuilder.buildPrompt(
                    video = result,
                    track = track,
                    rawCues = cues,
                    options = options,
                    translateToLang = translateLang
                )
                onReady(result, track, prompt)
            } catch (e: Exception) {
                showSnackbar("AI prompt failed: ${e.message ?: "Unknown error"}")
            } finally {
                setLoading(false)
            }
        }
    }

    private fun showAiPromptPreviewDialog(track: CaptionTrack, prompt: String) {
        val dialogBinding = DialogPreviewBinding.inflate(layoutInflater)
        val truncated = if (prompt.length > PREVIEW_CHAR_LIMIT) {
            prompt.take(PREVIEW_CHAR_LIMIT) +
                "\n\n… (preview truncated — tap Copy AI Prompt or Save TXT for the full prompt)"
        } else {
            prompt
        }
        dialogBinding.previewContentText.text = truncated
        val tokens = AiEditingPromptBuilder.estimateTokens(prompt)

        MaterialAlertDialogBuilder(this)
            .setTitle("${selectedAiPreset.title} (~$tokens tok)")
            .setView(dialogBinding.root)
            .setPositiveButton(getString(R.string.btn_copy_ai_prompt)) { _, _ ->
                copyText(
                    label = "AI video editing prompt",
                    text = prompt,
                    toastMessage = getString(R.string.msg_ai_prompt_copied, tokens)
                )
            }
            .setNeutralButton(getString(R.string.btn_share_to_ai)) { _, _ ->
                val result = currentResult ?: return@setNeutralButton
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(
                        Intent.EXTRA_SUBJECT,
                        "AI Editing Prompt: ${result.title} (${track.languageCode})"
                    )
                    putExtra(Intent.EXTRA_TEXT, prompt)
                }
                startActivity(Intent.createChooser(shareIntent, "Send prompt to AI app"))
            }
            .setNegativeButton(getString(R.string.btn_close), null)
            .show()
    }

    private fun saveAiPromptFile(
        video: VideoCaptionsResult,
        track: CaptionTrack,
        prompt: String
    ) {
        val preset = selectedAiPreset
        setLoading(true)
        uiScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    val fileName = AiEditingPromptBuilder.buildFileName(video.title, track, preset)
                    FileSaver.saveToDownloads(
                        context = this@MainActivity,
                        fileName = fileName,
                        mimeType = "text/plain",
                        content = prompt
                    )
                }
                Snackbar.make(
                    binding.root,
                    getString(R.string.msg_saved_format, saved.displayPath),
                    Snackbar.LENGTH_LONG
                ).setAction(getString(R.string.btn_open_file)) {
                    openSavedFile(saved.uri, saved.mimeType)
                }.show()
            } catch (e: Exception) {
                showSnackbar("Save failed: ${e.message ?: "Unknown error"}")
            } finally {
                setLoading(false)
            }
        }
    }

    private fun executeDownload(track: CaptionTrack) {
        val result = currentResult ?: return
        val format = selectedFormat
        val translateLang = selectedTranslateLang
        val includeTimestamps = binding.timestampsSwitch.isChecked

        setLoading(true)
        showSnackbar(getString(R.string.msg_downloading, "${track.name} (${format.label})"))

        uiScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    val raw = fetchRawForFormat(track, format, translateLang)
                    val converted = SubtitleConverter.convert(
                        rawPayload = raw,
                        targetFormat = format,
                        includeTimestampsInTxt = includeTimestamps
                    )
                    if (converted.isBlank()) {
                        throw YouTubeCaptionFetcher.CaptionFetchException("Subtitle content was empty.")
                    }
                    val fileName = SubtitleLinkBuilder.buildFileName(
                        videoTitle = result.title,
                        track = track,
                        format = format,
                        translateToLang = translateLang
                    )
                    FileSaver.saveToDownloads(
                        context = this@MainActivity,
                        fileName = fileName,
                        mimeType = format.mimeType,
                        content = converted
                    )
                }

                Snackbar.make(
                    binding.root,
                    getString(R.string.msg_saved_format, saved.displayPath),
                    Snackbar.LENGTH_LONG
                ).setAction(getString(R.string.btn_open_file)) {
                    openSavedFile(saved.uri, saved.mimeType)
                }.show()
            } catch (e: Exception) {
                showSnackbar("Download failed: ${e.message ?: "Unknown error"}")
            } finally {
                setLoading(false)
            }
        }
    }

    private fun previewTrack(track: CaptionTrack) {
        val format = selectedFormat
        val translateLang = selectedTranslateLang
        val includeTimestamps = binding.timestampsSwitch.isChecked

        setLoading(true)
        uiScope.launch {
            try {
                val formatted = withContext(Dispatchers.IO) {
                    val raw = fetchRawForFormat(track, format, translateLang)
                    SubtitleConverter.convert(raw, format, includeTimestamps)
                }
                showPreviewDialog(track, format, formatted)
            } catch (e: Exception) {
                showSnackbar("Preview failed: ${e.message ?: "Unknown error"}")
            } finally {
                setLoading(false)
            }
        }
    }

    private fun fetchRawForFormat(
        track: CaptionTrack,
        format: SubtitleFormat,
        translateLang: String?
    ): String {
        val preferredFmt = when (format) {
            SubtitleFormat.XML -> "srv1"
            SubtitleFormat.JSON3, SubtitleFormat.TXT, SubtitleFormat.SRT -> "json3"
            SubtitleFormat.VTT -> "json3"
        }
        return YouTubeCaptionFetcher.downloadSubtitlePayload(track, preferredFmt, translateLang)
    }

    private fun showPreviewDialog(track: CaptionTrack, format: SubtitleFormat, content: String) {
        val dialogBinding = DialogPreviewBinding.inflate(layoutInflater)
        val truncated = if (content.length > PREVIEW_CHAR_LIMIT) {
            content.take(PREVIEW_CHAR_LIMIT) + "\n\n… (preview truncated — download file for full subtitles)"
        } else {
            content
        }
        dialogBinding.previewContentText.text = truncated

        MaterialAlertDialogBuilder(this)
            .setTitle("${track.displayLabel} • ${format.label}")
            .setView(dialogBinding.root)
            .setPositiveButton(getString(R.string.btn_copy_text)) { _, _ ->
                copyText("Subtitle preview", content, getString(R.string.msg_preview_copied))
            }
            .setNeutralButton(getString(R.string.btn_download_file)) { _, _ ->
                requestDownload(track)
            }
            .setNegativeButton(getString(R.string.btn_close), null)
            .show()
    }

    private fun loadThumbnail(url: String) {
        binding.thumbnailImage.setImageDrawable(null)
        uiScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                try {
                    val bytes = YouTubeCaptionFetcher.downloadBytes(url)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                } catch (_: Exception) {
                    null
                }
            }
            if (bitmap != null && currentResult?.thumbnailUrl == url) {
                binding.thumbnailImage.setImageBitmap(bitmap)
            }
        }
    }

    private fun openSavedFile(uri: Uri, mimeType: String) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, "Open subtitle file"))
        } catch (_: ActivityNotFoundException) {
            val fallback = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "text/plain")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                startActivity(Intent.createChooser(fallback, "Open subtitle file"))
            } catch (_: ActivityNotFoundException) {
                showSnackbar("File saved in Downloads/YouTubeSubtitles")
            }
        }
    }

    private fun openUrlInBrowser(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            showSnackbar(getString(R.string.msg_no_browser))
        }
    }

    private fun copyText(label: String, text: String, toastMessage: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, toastMessage, Toast.LENGTH_SHORT).show()
    }

    private fun refreshHistoryUi() {
        val items = historyStore.load()
        historyAdapter.submit(items)
        binding.historyCard.visibility = if (items.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun setLoading(loading: Boolean) {
        binding.progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        binding.fetchButton.isEnabled = !loading
        binding.fetchButton.text = if (loading) {
            getString(R.string.btn_fetching)
        } else {
            getString(R.string.btn_fetch)
        }
    }

    private fun showError(message: String) {
        binding.errorCard.visibility = View.VISIBLE
        binding.errorText.text = message
    }

    private fun hideError() {
        binding.errorCard.visibility = View.GONE
    }

    private fun clearResults() {
        currentResult = null
        selectedTrack = null
        cachedCuesKey = null
        cachedCues = null
        binding.aiPromptHintText.visibility = View.GONE
        binding.videoCard.visibility = View.GONE
        binding.optionsCard.visibility = View.GONE
        binding.directLinkCard.visibility = View.GONE
        binding.aiEditingCard.visibility = View.GONE
        binding.tracksCard.visibility = View.GONE
    }

    private fun showSnackbar(message: String) {
        Snackbar.make(binding.root, message, Snackbar.LENGTH_SHORT).show()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val focus = currentFocus ?: binding.urlEditText
        imm.hideSoftInputFromWindow(focus.windowToken, 0)
    }

    companion object {
        private const val PREVIEW_CHAR_LIMIT = 16_000
        private val DEFAULT_TRANSLATION_LANGUAGES = listOf(
            TranslationLanguage("en", "English"),
            TranslationLanguage("hi", "Hindi"),
            TranslationLanguage("es", "Spanish"),
            TranslationLanguage("fr", "French"),
            TranslationLanguage("de", "German"),
            TranslationLanguage("pt", "Portuguese"),
            TranslationLanguage("ru", "Russian"),
            TranslationLanguage("ja", "Japanese"),
            TranslationLanguage("ko", "Korean"),
            TranslationLanguage("zh-Hans", "Chinese (Simplified)"),
            TranslationLanguage("ar", "Arabic"),
            TranslationLanguage("id", "Indonesian"),
            TranslationLanguage("it", "Italian"),
            TranslationLanguage("tr", "Turkish"),
            TranslationLanguage("vi", "Vietnamese")
        )
    }
}
