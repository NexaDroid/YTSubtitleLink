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
    private var pendingDownloadTrack: CaptionTrack? = null

    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val track = pendingDownloadTrack
            pendingDownloadTrack = null
            if (granted && track != null) {
                executeDownload(track)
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
    }

    private fun currentDirectLink(): String? {
        val track = selectedTrack ?: return null
        return SubtitleLinkBuilder.buildDirectLink(track, selectedFormat, selectedTranslateLang)
    }

    private fun requestDownload(track: CaptionTrack) {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownloadTrack = track
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        executeDownload(track)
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
        binding.videoCard.visibility = View.GONE
        binding.optionsCard.visibility = View.GONE
        binding.directLinkCard.visibility = View.GONE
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
