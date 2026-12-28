package uk.co.dbak91.fastfiles

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.io.File
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private enum class Screen { HOME, BROWSER, SETTINGS, TEXT_VIEWER }

    private sealed class NavState {
        data object Home : NavState()
        data class Folder(val dir: File) : NavState()
        data class Category(val category: FileCategory) : NavState()
        data class Search(val rootDir: File, val query: String) : NavState()
        data class TextViewer(val file: File) : NavState()
        data object Settings : NavState()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val storageRoot: File get() = Environment.getExternalStorageDirectory()

    private lateinit var rootContainer: FrameLayout
    private lateinit var palette: Palette

    private val navStack = ArrayDeque<NavState>().apply { addLast(NavState.Home) }
    private var screen: Screen = Screen.HOME
    private var currentDir: File = Environment.getExternalStorageDirectory()
    private var activeCategory: FileCategory? = null
    private var sortMode: SortMode = SortMode.NAME_ASC
    private var showHidden: Boolean = false
    private var searchOpen: Boolean = false
    private var searchQuery: String = ""
    private var isRecursiveSearch: Boolean = false
    private var textViewerFile: File? = null

    private val selectedFiles = LinkedHashSet<String>()
    private var clipOp: ClipOp = ClipOp.NONE
    private val clipFiles = ArrayList<File>()

    private var currentRows: List<FileRow> = emptyList()
    private var cachedSummaries: Map<FileCategory, CategorySummary> = emptyMap()
    private var cachedRecent: List<FileRow> = emptyList()

    private var browserAdapter: FileListAdapter? = null
    private var selectionBarRef: LinearLayout? = null
    private var selectionCountRef: TextView? = null
    private var clipboardBarRef: LinearLayout? = null
    private var clipboardLabelRef: TextView? = null
    private var breadcrumbRef: TextView? = null
    private var emptyRef: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        Dbak91Splash.restoreTheme(this)
        super.onCreate(savedInstanceState)
        Dbak91Splash.restoreBackground(this)
        rootContainer = FrameLayout(this)
        setContentView(rootContainer)

        // Apply exact system bar insets (top status bar + bottom 3-button nav bar) on Android 15/16.
        rootContainer.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }

        palette = ThemeStore.resolvePalette(this)
        sortMode = ThemeStore.getDefaultSort(this)
        showHidden = ThemeStore.getDefaultShowHidden(this)
        ThemeStore.applySystemBars(this, palette)

        // Android 13-16+ (targetSdk 36 predictive back) dispatches Back to OnBackInvokedDispatcher
        // instead of legacy onBackPressed().
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                handleBackNavigation()
            }
        }

        renderCurrentScreen()
    }

    override fun onResume() {
        super.onResume()
        palette = ThemeStore.resolvePalette(this)
        ThemeStore.applySystemBars(this, palette)
        if (screen == Screen.HOME) {
            renderHome()
            refreshHomeDataAsync()
        } else if (screen == Screen.BROWSER) {
            reloadBrowserData()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (ThemeStore.getMode(this) == ThemeMode.SYSTEM) {
            palette = ThemeStore.resolvePalette(this)
            ThemeStore.applySystemBars(this, palette)
            renderCurrentScreen()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        handleBackNavigation()
    }

    private fun pushState(state: NavState) {
        if (navStack.lastOrNull() == state) {
            applyState(state)
            return
        }
        navStack.addLast(state)
        applyState(state)
    }

    private fun resetToHome() {
        navStack.clear()
        navStack.addLast(NavState.Home)
        applyState(NavState.Home)
    }

    private fun applyState(state: NavState) {
        selectedFiles.clear()
        when (state) {
            NavState.Home -> {
                screen = Screen.HOME
                activeCategory = null
                searchQuery = ""
                searchOpen = false
                isRecursiveSearch = false
            }
            is NavState.Folder -> {
                screen = Screen.BROWSER
                currentDir = if (state.dir.exists()) state.dir else storageRoot
                activeCategory = null
                searchQuery = ""
                searchOpen = false
                isRecursiveSearch = false
            }
            is NavState.Category -> {
                screen = Screen.BROWSER
                currentDir = storageRoot
                activeCategory = state.category
                searchQuery = ""
                searchOpen = false
                isRecursiveSearch = false
            }
            is NavState.Search -> {
                screen = Screen.BROWSER
                currentDir = state.rootDir
                activeCategory = null
                searchQuery = state.query
                searchOpen = true
                isRecursiveSearch = true
            }
            is NavState.TextViewer -> {
                screen = Screen.TEXT_VIEWER
                textViewerFile = state.file
            }
            NavState.Settings -> {
                screen = Screen.SETTINGS
            }
        }
        renderCurrentScreen()
    }

    private fun handleBackNavigation() {
        if (screen == Screen.BROWSER && selectedFiles.isNotEmpty()) {
            selectedFiles.clear()
            browserAdapter?.notifyDataSetChanged()
            refreshBrowserBars()
            return
        }

        if (navStack.size > 1) {
            navStack.removeLast()
            applyState(navStack.last())
            return
        }

        finish()
    }

    private fun renderCurrentScreen() {
        rootContainer.setBackgroundColor(palette.pageBg)
        when (screen) {
            Screen.HOME -> {
                renderHome()
                refreshHomeDataAsync()
            }
            Screen.BROWSER -> renderBrowser()
            Screen.SETTINGS -> renderSettings()
            Screen.TEXT_VIEWER -> renderTextViewer()
        }
    }

    // =========================================================================
    // HOME SCREEN (Clean light/dark File Manager flow)
    // =========================================================================
    private fun renderHome() {
        rootContainer.removeAllViews()
        val p = palette

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.pageBg)
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(10), dp(12))
            setBackgroundColor(p.pageBg)
        }
        topBar.addView(TextView(this).apply {
            text = "Fast Files"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        topBar.addView(makeTopTextBtn("Search", p.textPrimary) { promptGlobalSearch() })
        topBar.addView(makeTopTextBtn("Settings", p.textPrimary) {
            pushState(NavState.Settings)
        })
        outer.addView(topBar)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(p.sectionBg)
            isFillViewport = true
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.sectionBg)
        }

        // White top block (Permission banner + Internal storage card + 3x2 grid)
        val topBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.pageBg)
            setPadding(0, 0, 0, dp(16))
        }

        if (!hasAllFilesAccess()) {
            val permCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBox(p.accentSoftBg, p.accentSoftBorder, dp(14), dp(1))
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }
            permCard.addView(TextView(this).apply {
                text = "Storage access required"
                setTextColor(p.accentSoftText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
            })
            permCard.addView(TextView(this).apply {
                text = "Allow all-files access to browse internal storage. 100% offline — zero internet permission and zero ads."
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(4), 0, dp(10))
            })
            permCard.addView(makePillBtn("Allow All-Files Access", p.accent, p.accentText) {
                requestAllFilesAccess()
            })
            topBlock.addView(permCard, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(16), dp(4), dp(16), dp(8)) })
        }

        // Internal storage card
        val stats = FileOps.storageStats(storageRoot)
        val storageCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBox(p.cardBg, p.cardBorder, dp(16), dp(1))
            setPadding(dp(16), dp(18), dp(16), dp(18))
            setOnClickListener { openFolder(storageRoot) }
        }
        storageCard.addView(ImageView(this).apply {
            setImageDrawable(DriveDrawable())
        }, LinearLayout.LayoutParams(dp(56), dp(48)))

        val storageMeta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
        }
        storageMeta.addView(TextView(this).apply {
            text = "Internal storage"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
        })
        storageMeta.addView(TextView(this).apply {
            text = "${FileOps.formatSize(stats.usedBytes)} / ${FileOps.formatSize(stats.totalBytes)}"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(3), 0, 0)
        })
        storageCard.addView(storageMeta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val storageRight = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        storageRight.addView(TextView(this).apply {
            text = "${stats.usedPercent}%"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = roundedBox(p.pillBg, 0, dp(10), 0)
            setPadding(dp(8), dp(2), dp(8), dp(2))
        })
        storageRight.addView(TextView(this).apply {
            text = "›"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            gravity = Gravity.CENTER
            background = roundedBox(p.pillBg, 0, dp(14), 0)
        }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { topMargin = dp(10) })
        storageCard.addView(storageRight)

        topBlock.addView(storageCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(16), dp(6), dp(16), dp(10)) })

        // 3x2 Category Grid
        val cats = FileCategory.entries
        for (rowIdx in 0..1) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(10), dp(10), dp(10), dp(6))
            }
            for (colIdx in 0..2) {
                val cat = cats[rowIdx * 3 + colIdx]
                val sum = cachedSummaries[cat]
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    setOnClickListener { openCategory(cat) }
                }
                tile.addView(ImageView(this).apply {
                    setImageDrawable(CategoryDrawable(cat))
                }, LinearLayout.LayoutParams(dp(34), dp(34)))
                tile.addView(TextView(this).apply {
                    text = cat.title
                    setTextColor(p.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(6), 0, dp(2))
                })
                tile.addView(TextView(this).apply {
                    text = if (sum != null) FileOps.formatSize(sum.totalBytes) else " "
                    setTextColor(p.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    gravity = Gravity.CENTER
                })
                row.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            topBlock.addView(row)
        }
        body.addView(topBlock)

        // NEW FILES section
        val recentSec = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        headerRow.addView(View(this).apply {
            setBackgroundColor(p.accent)
        }, LinearLayout.LayoutParams(dp(3.5f), dp(16)).apply { rightMargin = dp(8) })
        headerRow.addView(TextView(this).apply {
            text = "NEW FILES"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        })
        recentSec.addView(headerRow)

        if (cachedRecent.isEmpty()) {
            recentSec.addView(TextView(this).apply {
                text = if (hasAllFilesAccess()) "Scanning recent files..." else "Grant storage access above to see recent files."
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            })
        } else {
            for (item in cachedRecent) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedBox(p.cardBg, p.cardBorder, dp(14), dp(1))
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    setOnClickListener { openEntry(item) }
                    setOnLongClickListener { showHoldMenu(item); true }
                }
                val iconView = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                bindRowIcon(iconView, item)
                card.addView(iconView, LinearLayout.LayoutParams(dp(38), dp(38)))

                val meta = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, dp(8), 0)
                }
                meta.addView(TextView(this).apply {
                    text = item.name
                    setTextColor(p.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                })
                val parentName = item.file.parentFile?.name ?: "Internal"
                meta.addView(TextView(this).apply {
                    text = "${FileOps.formatRelativeTime(item.lastModified)} • $parentName • ${FileOps.formatSize(item.sizeBytes)}"
                    setTextColor(p.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                card.addView(meta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                card.addView(TextView(this).apply {
                    text = "›"
                    setTextColor(p.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                })
                recentSec.addView(card, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) })
            }
        }
        body.addView(recentSec)
        scroll.addView(body)
        outer.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        rootContainer.addView(outer)
    }

    private fun refreshHomeDataAsync() {
        if (!hasAllFilesAccess()) return
        ioExecutor.execute {
            val (summaries, recent) = FileOps.computeSummaries(storageRoot)
            mainHandler.post {
                cachedSummaries = summaries
                cachedRecent = recent
                if (screen == Screen.HOME) renderHome()
            }
        }
    }

    // =========================================================================
    // FOLDER / CATEGORY BROWSER (Blazing fast native ListView + LruCache thumbs)
    // =========================================================================
    private fun renderBrowser() {
        rootContainer.removeAllViews()
        val p = palette

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.pageBg)
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(10))
            setBackgroundColor(p.pageBg)
        }
        topBar.addView(makeTopTextBtn("←", p.textPrimary, 20f) { handleBackNavigation() })

        val titleView = TextView(this).apply {
            text = when {
                isRecursiveSearch -> "Search"
                activeCategory != null -> activeCategory!!.title
                currentDir.canonicalPath == storageRoot.canonicalPath -> "Internal storage"
                else -> currentDir.name
            }
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(6), 0, dp(8), 0)
        }
        topBar.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        topBar.addView(makeTopTextBtn("Search", p.textPrimary) {
            searchOpen = !searchOpen
            if (!searchOpen) {
                searchQuery = ""
                isRecursiveSearch = false
            }
            renderBrowser()
        })
        topBar.addView(makeTopTextBtn("⋮", p.textPrimary, 20f) { showBrowserOptionsDialog() })
        outer.addView(topBar)

        // Breadcrumb row
        val crumbRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(8))
            setBackgroundColor(p.pageBg)
        }
        crumbRow.addView(makeTopTextBtn("⌂", p.textSecondary, 18f) {
            resetToHome()
        })
        breadcrumbRef = TextView(this).apply {
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            setPadding(dp(4), 0, dp(8), 0)
            setOnClickListener {
                if (activeCategory == null && currentDir.canonicalPath != storageRoot.canonicalPath) {
                    currentDir.parentFile?.let { parent ->
                        if (parent.canonicalPath.length >= storageRoot.canonicalPath.length) {
                            openFolder(parent)
                        }
                    }
                }
            }
        }
        crumbRow.addView(breadcrumbRef, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val stats = FileOps.storageStats(storageRoot)
        crumbRow.addView(TextView(this).apply {
            text = "${stats.usedPercent}%"
            setTextColor(p.accentSoftText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBox(p.accentSoftBg, p.accentSoftBorder, dp(10), dp(1))
            setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        outer.addView(crumbRow)

        // Optional Search Row
        if (searchOpen) {
            val sRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), 0, dp(14), dp(8))
            }
            val edit = EditText(this).apply {
                setText(searchQuery)
                hint = "Filter folder..."
                setHintTextColor(p.textSecondary)
                setTextColor(p.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                background = roundedBox(p.inputBg, 0, dp(10), 0)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                isSingleLine = true
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        searchQuery = s?.toString() ?: ""
                        if (!isRecursiveSearch) reloadBrowserData()
                    }
                    override fun afterTextChanged(s: Editable?) {}
                })
            }
            sRow.addView(edit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
            sRow.addView(makePillBtn("Deep", p.accentSoftBg, p.accentSoftText) {
                val q = searchQuery.trim()
                if (q.isNotEmpty()) pushState(NavState.Search(currentDir, q))
            })
            outer.addView(sRow)
        }

        outer.addView(View(this).apply { setBackgroundColor(p.divider) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))

        // List host
        val listHost = FrameLayout(this)
        val adapter = FileListAdapter()
        browserAdapter = adapter

        val listView = ListView(this).apply {
            this.adapter = adapter
            divider = null
            dividerHeight = 0
            setBackgroundColor(p.pageBg)
        }
        emptyRef = TextView(this).apply {
            text = "Empty folder"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        listHost.addView(listView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        listHost.addView(emptyRef, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        outer.addView(listHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Selection Bottom Bar (automatically lifted cleanly above 3-button nav bar by rootContainer insets)
        val selBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.cardBg)
            visibility = View.GONE
        }
        selBar.addView(View(this).apply { setBackgroundColor(p.cardBorder) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
        val selTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(6))
        }
        selectionCountRef = TextView(this).apply {
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        selTop.addView(selectionCountRef, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        selTop.addView(makePillBtn("Select All", p.pillBg, p.textPrimary) {
            if (selectedFiles.size == currentRows.size) selectedFiles.clear()
            else currentRows.forEach { selectedFiles.add(it.file.absolutePath) }
            browserAdapter?.notifyDataSetChanged()
            refreshBrowserBars()
        }.apply { setMarginsRight(dp(6)) })
        selTop.addView(makePillBtn("Clear", p.pillBg, p.textSecondary) {
            selectedFiles.clear()
            browserAdapter?.notifyDataSetChanged()
            refreshBrowserBars()
        })
        selBar.addView(selTop)

        val actScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val actRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), 0, dp(14), dp(10))
        }
        actRow.addView(makePillBtn("Copy", p.accentSoftBg, p.accentSoftText) { stageClipboard(ClipOp.COPY) }.apply { setMarginsRight(dp(6)) })
        actRow.addView(makePillBtn("Move", p.accentSoftBg, p.accentSoftText) { stageClipboard(ClipOp.MOVE) }.apply { setMarginsRight(dp(6)) })
        actRow.addView(makePillBtn("Zip", p.pillBg, p.textPrimary) { promptZipSelected() }.apply { setMarginsRight(dp(6)) })
        actRow.addView(makePillBtn("Share", p.pillBg, p.textPrimary) { shareFiles(selectedFiles.map { File(it) }) }.apply { setMarginsRight(dp(6)) })
        actRow.addView(makePillBtn("Delete", p.dangerSoftBg, p.dangerText) { confirmDelete(selectedFiles.map { File(it) }) })
        actScroll.addView(actRow)
        selBar.addView(actScroll)
        selectionBarRef = selBar
        outer.addView(selBar)

        // Clipboard Paste Bottom Bar
        val clipBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.cardBg)
            visibility = View.GONE
        }
        clipBar.addView(View(this).apply { setBackgroundColor(p.cardBorder) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
        val clipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        clipboardLabelRef = TextView(this).apply {
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        clipRow.addView(clipboardLabelRef, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        clipRow.addView(makePillBtn("Paste here", p.accent, p.accentText) { executePaste() }.apply { setMarginsRight(dp(6)) })
        clipRow.addView(makePillBtn("Cancel", p.pillBg, p.textSecondary) {
            clipOp = ClipOp.NONE
            clipFiles.clear()
            refreshBrowserBars()
        })
        clipBar.addView(clipRow)
        clipboardBarRef = clipBar
        outer.addView(clipBar)

        rootContainer.addView(outer)
        reloadBrowserData()
    }

    private fun reloadBrowserData() {
        val dir = currentDir
        val cat = activeCategory
        val query = searchQuery
        val rec = isRecursiveSearch
        val hidden = showHidden
        val sort = sortMode
        val isRoot = dir.canonicalPath == storageRoot.canonicalPath

        breadcrumbRef?.text = when {
            rec -> "›  Searching \"$query\"..."
            cat != null -> "›  ${cat.title}"
            else -> "›  " + dir.absolutePath.replace(storageRoot.absolutePath, "Internal storage").replace("/", "  ›  ")
        }

        ioExecutor.execute {
            val rows = when {
                rec && query.isNotBlank() -> FileOps.searchRecursive(dir, query, hidden)
                cat != null -> FileOps.listCategory(storageRoot, cat, sort).let { list ->
                    if (query.isBlank()) list else list.filter { it.name.contains(query, ignoreCase = true) }
                }
                else -> FileOps.listDirectory(dir, hidden, sort, query, pinCommonFolders = isRoot)
            }
            mainHandler.post {
                currentRows = rows
                if (rec) breadcrumbRef?.text = "›  ${rows.size} match(es) for \"$query\""
                browserAdapter?.notifyDataSetChanged()
                emptyRef?.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
                refreshBrowserBars()
            }
        }
    }

    private fun refreshBrowserBars() {
        val selCount = selectedFiles.size
        selectionBarRef?.visibility = if (selCount > 0) View.VISIBLE else View.GONE
        if (selCount > 0) selectionCountRef?.text = "$selCount selected"

        val showClip = clipOp != ClipOp.NONE && clipFiles.isNotEmpty() && activeCategory == null
        clipboardBarRef?.visibility = if (showClip) View.VISIBLE else View.GONE
        if (showClip) {
            val verb = if (clipOp == ClipOp.MOVE) "Moving" else "Copying"
            clipboardLabelRef?.text = "$verb ${clipFiles.size} item(s)"
        }
    }

    private inner class FileListAdapter : BaseAdapter() {
        override fun getCount(): Int = currentRows.size
        override fun getItem(position: Int): FileRow = currentRows[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val p = palette
            val holder: RowHolder
            val view: LinearLayout

            if (convertView == null) {
                view = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(p.pageBg)
                }
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(10), dp(10), dp(10))
                }
                val icon = ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                row.addView(icon, LinearLayout.LayoutParams(dp(40), dp(38)))

                val textCol = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, dp(8), 0)
                }
                val nameTv = TextView(this@MainActivity).apply {
                    setTextColor(p.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                }
                val dateTv = TextView(this@MainActivity).apply {
                    setTextColor(p.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(0, dp(2), 0, 0)
                }
                textCol.addView(nameTv)
                textCol.addView(dateTv)
                row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                val metaTv = TextView(this@MainActivity).apply {
                    setTextColor(p.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(0, 0, dp(10), 0)
                }
                row.addView(metaTv)

                val radio = TextView(this@MainActivity).apply {
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.DEFAULT_BOLD
                }
                val radioHost = FrameLayout(this@MainActivity).apply {
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                }
                radioHost.addView(radio, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
                row.addView(radioHost)

                view.addView(row)
                view.addView(View(this@MainActivity).apply { setBackgroundColor(p.divider) }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
                ).apply { leftMargin = dp(68) })

                holder = RowHolder(row, icon, nameTv, dateTv, metaTv, radio, radioHost)
                view.tag = holder
            } else {
                view = convertView as LinearLayout
                holder = view.tag as RowHolder
            }

            val item = currentRows[position]
            holder.name.text = item.name
            holder.date.text = FileOps.formatDate(item.lastModified)
            holder.meta.text = if (item.isDir) {
                "${item.childCount} item${if (item.childCount == 1) "" else "s"}"
            } else {
                FileOps.formatSize(item.sizeBytes)
            }

            bindRowIcon(holder.icon, item)

            val isSel = selectedFiles.contains(item.file.absolutePath)
            holder.radio.background = roundedBox(
                if (isSel) p.accent else Color.TRANSPARENT,
                if (isSel) p.accent else p.radioBorder,
                dp(11),
                dp(1.5f)
            )
            holder.radio.setTextColor(p.accentText)
            holder.radio.text = if (isSel) "✓" else ""

            holder.radioHost.setOnClickListener {
                toggleSelect(item.file.absolutePath)
            }
            holder.row.setOnClickListener {
                if (selectedFiles.isNotEmpty()) toggleSelect(item.file.absolutePath)
                else openEntry(item)
            }
            holder.row.setOnLongClickListener {
                showHoldMenu(item)
                true
            }

            return view
        }
    }

    private data class RowHolder(
        val row: LinearLayout,
        val icon: ImageView,
        val name: TextView,
        val date: TextView,
        val meta: TextView,
        val radio: TextView,
        val radioHost: FrameLayout
    )

    private fun bindRowIcon(imageView: ImageView, item: FileRow) {
        if (!item.isDir && item.ext in FileOps.imageExts) {
            ThumbCache.load(imageView, item.file, dp(8).toFloat()) {
                imageView.setImageDrawable(RowBadgeDrawable(false, false, item.ext, palette))
            }
        } else {
            imageView.tag = null
            imageView.setImageDrawable(RowBadgeDrawable(item.isDir, item.name.startsWith("."), item.ext, palette))
        }
    }

    // =========================================================================
    // SETTINGS SCREEN (Light default / Dark / Match Phone Setting)
    // =========================================================================
    private fun renderSettings() {
        rootContainer.removeAllViews()
        val p = palette
        val currentMode = ThemeStore.getMode(this)

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.sectionBg)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(14), dp(10))
            setBackgroundColor(p.pageBg)
        }
        topBar.addView(makeTopTextBtn("←", p.textPrimary, 20f) { handleBackNavigation() })
        topBar.addView(TextView(this).apply {
            text = "Settings"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(6), 0, 0, 0)
        })
        outer.addView(topBar)
        outer.addView(View(this).apply { setBackgroundColor(p.divider) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(p.cardBg, p.cardBorder, dp(16), dp(1))
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        card.addView(TextView(this).apply {
            text = "Appearance"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(12))
        })

        val choices = listOf(
            Triple(ThemeMode.LIGHT, "Light (Default)", "Always use the clean light theme, independent of phone settings"),
            Triple(ThemeMode.DARK, "Dark", "Always use the dark theme, independent of phone settings"),
            Triple(ThemeMode.SYSTEM, "Match phone setting", "Automatically follow your Pixel's light or dark system theme")
        )
        for ((mode, title, desc) in choices) {
            val isSel = mode == currentMode
            val opt = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBox(
                    if (isSel) p.accentSoftBg else p.sectionBg,
                    if (isSel) p.accentSoftBorder else p.cardBorder,
                    dp(12),
                    dp(1)
                )
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setOnClickListener {
                    ThemeStore.setMode(this@MainActivity, mode)
                    palette = ThemeStore.resolvePalette(this@MainActivity)
                    ThemeStore.applySystemBars(this@MainActivity, palette)
                    renderSettings()
                }
            }
            val meta = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            meta.addView(TextView(this).apply {
                text = title
                setTextColor(p.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
            })
            meta.addView(TextView(this).apply {
                text = desc
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(2), 0, 0)
            })
            opt.addView(meta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(10) })
            opt.addView(TextView(this).apply {
                text = if (isSel) "✓" else ""
                setTextColor(p.accentText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = roundedBox(
                    if (isSel) p.accent else Color.TRANSPARENT,
                    if (isSel) p.accent else p.radioBorder,
                    dp(10),
                    dp(1.5f)
                )
            }, LinearLayout.LayoutParams(dp(20), dp(20)))
            card.addView(opt, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) })
        }
        body.addView(card)

        // Default Sorting & Browsing card
        val defaultSort = ThemeStore.getDefaultSort(this)
        val defaultHidden = ThemeStore.getDefaultShowHidden(this)
        val sortCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(p.cardBg, p.cardBorder, dp(16), dp(1))
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        sortCard.addView(TextView(this).apply {
            text = "Browsing & Default Sorting"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(12))
        })

        val sortRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBox(p.sectionBg, p.cardBorder, dp(12), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener { showSortPickerDialog(saveAsDefault = true) }
        }
        val sortMeta = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sortMeta.addView(TextView(this).apply {
            text = "Default sort order"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        })
        sortMeta.addView(TextView(this).apply {
            text = defaultSort.label
            setTextColor(p.accentSoftText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(2), 0, 0)
        })
        sortRow.addView(sortMeta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sortRow.addView(TextView(this).apply {
            text = "›"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        })
        sortCard.addView(sortRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        val hiddenRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBox(
                if (defaultHidden) p.accentSoftBg else p.sectionBg,
                if (defaultHidden) p.accentSoftBorder else p.cardBorder,
                dp(12),
                dp(1)
            )
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener {
                val next = !defaultHidden
                ThemeStore.setDefaultShowHidden(this@MainActivity, next)
                showHidden = next
                renderSettings()
            }
        }
        val hiddenMeta = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        hiddenMeta.addView(TextView(this).apply {
            text = "Show hidden files by default"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        })
        hiddenMeta.addView(TextView(this).apply {
            text = if (defaultHidden) "Showing .dotfiles automatically" else "Hiding .dotfiles by default"
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, 0)
        })
        hiddenRow.addView(hiddenMeta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(10) })
        hiddenRow.addView(TextView(this).apply {
            text = if (defaultHidden) "✓" else ""
            setTextColor(p.accentText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedBox(
                if (defaultHidden) p.accent else Color.TRANSPARENT,
                if (defaultHidden) p.accent else p.radioBorder,
                dp(10),
                dp(1.5f)
            )
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        sortCard.addView(hiddenRow)

        body.addView(sortCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(14) })

        val about = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(p.cardBg, p.cardBorder, dp(16), dp(1))
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        about.addView(TextView(this).apply {
            text = "Fast Files v2.1 (Native Kotlin)"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        })
        about.addView(TextView(this).apply {
            text = "100% offline • Zero internet permission • Zero ads\nHold any file or folder for Open with, Open as, Copy, Move, Rename, Share & Delete."
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4), 0, 0)
        })
        body.addView(about, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(14) })

        val scroll = ScrollView(this).apply { setBackgroundColor(p.sectionBg) }
        scroll.addView(body)
        outer.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        rootContainer.addView(outer)
    }

    private fun showSortPickerDialog(saveAsDefault: Boolean) {
        val modes = SortMode.entries
        val labels = modes.map { it.label }.toTypedArray()
        val currentIdx = modes.indexOf(if (saveAsDefault) ThemeStore.getDefaultSort(this) else sortMode).coerceAtLeast(0)

        AlertDialog.Builder(this, palette.dialogTheme)
            .setTitle(if (saveAsDefault) "Default sort order" else "Sort by")
            .setSingleChoiceItems(labels, currentIdx) { dialog, idx ->
                val chosen = modes[idx]
                sortMode = chosen
                if (saveAsDefault) {
                    ThemeStore.setDefaultSort(this, chosen)
                    dialog.dismiss()
                    renderSettings()
                } else {
                    dialog.dismiss()
                    reloadBrowserData()
                }
            }
            .apply {
                if (!saveAsDefault) {
                    setNeutralButton("Set current as default") { _, _ ->
                        ThemeStore.setDefaultSort(this@MainActivity, sortMode)
                        toast("Default sort set to ${sortMode.label}")
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // =========================================================================
    // BUILT-IN TEXT VIEWER
    // =========================================================================
    private fun renderTextViewer() {
        val file = textViewerFile ?: return
        rootContainer.removeAllViews()
        val p = palette

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.pageBg)
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(10), dp(10))
        }
        topBar.addView(makeTopTextBtn("←", p.textPrimary, 20f) { handleBackNavigation() })
        topBar.addView(TextView(this).apply {
            text = file.name
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(dp(6), 0, dp(8), 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(makeTopTextBtn("Open with", p.accentSoftText) { openFileExternal(file, forceChooser = true) })
        outer.addView(topBar)
        outer.addView(View(this).apply { setBackgroundColor(p.divider) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))

        val text = try {
            val max = 512 * 1024
            if (file.length() > max) {
                val buf = ByteArray(max)
                val read = file.inputStream().use { it.read(buf) }
                String(buf, 0, read.coerceAtLeast(0)) + "\n\n--- Truncated (showing first 512 KB of ${FileOps.formatSize(file.length())}) ---"
            } else {
                file.readText()
            }
        } catch (e: Throwable) {
            "Unable to read file: ${e.message}"
        }

        val sv = ScrollView(this).apply { setPadding(dp(14), dp(12), dp(14), dp(20)) }
        sv.addView(TextView(this).apply {
            this.text = text
            setTextColor(p.textPrimary)
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextIsSelectable(true)
        })
        outer.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        rootContainer.addView(outer)
    }

    // =========================================================================
    // ACTIONS, HOLD MENU (CENTERED DIALOG — NEVER CUT OFF BY 3-BUTTON NAV)
    // =========================================================================
    private fun openFolder(dir: File) {
        pushState(NavState.Folder(if (dir.exists()) dir else storageRoot))
    }

    private fun openCategory(cat: FileCategory) {
        if (cat == FileCategory.DOWNLOADS) {
            openFolder(File(storageRoot, "Download"))
            return
        }
        pushState(NavState.Category(cat))
    }

    private fun openEntry(item: FileRow) {
        if (item.isDir) {
            openFolder(item.file)
            return
        }
        if (item.ext == "zip") {
            showHoldMenu(item)
            return
        }
        if (item.ext in FileOps.inlineTextExts) {
            pushState(NavState.TextViewer(item.file))
            return
        }
        openFileExternal(item.file, forceChooser = false)
    }

    private fun showHoldMenu(item: FileRow) {
        val actions = ArrayList<Pair<String, String>>()
        actions.add("open" to "Open")
        if (!item.isDir) {
            actions.add("open_with" to "Open with...")
            actions.add("open_as" to "Open as...")
            if (item.ext == "zip") actions.add("extract" to "Extract ZIP here")
            actions.add("share" to "Share")
        }
        actions.add("copy" to "Copy")
        actions.add("move" to "Move")
        actions.add("rename" to "Rename")
        actions.add("details" to "Details")
        actions.add("delete" to "Delete")

        val labels = actions.map { it.second }.toTypedArray()
        AlertDialog.Builder(this, palette.dialogTheme)
            .setTitle(item.name)
            .setItems(labels) { _, idx ->
                when (actions[idx].first) {
                    "open" -> openEntry(item)
                    "open_with" -> openFileExternal(item.file, forceChooser = true)
                    "open_as" -> showOpenAsDialog(item.file)
                    "extract" -> extractZip(item.file)
                    "share" -> shareFiles(listOf(item.file))
                    "copy" -> {
                        clipOp = ClipOp.COPY
                        clipFiles.clear(); clipFiles.add(item.file)
                        refreshBrowserBars()
                        toast("Copied — navigate to target folder and tap Paste here")
                    }
                    "move" -> {
                        clipOp = ClipOp.MOVE
                        clipFiles.clear(); clipFiles.add(item.file)
                        refreshBrowserBars()
                        toast("Cut — navigate to target folder and tap Paste here")
                    }
                    "rename" -> promptRename(item.file)
                    "details" -> showDetailsDialog(item)
                    "delete" -> confirmDelete(listOf(item.file))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showOpenAsDialog(file: File) {
        val modes = listOf(
            "text_inline" to "Text (built-in viewer)",
            "text/*" to "Text (external app)",
            "image/*" to "Image",
            "audio/*" to "Audio",
            "video/*" to "Video",
            "*/*" to "Other (*/*)"
        )
        AlertDialog.Builder(this, palette.dialogTheme)
            .setTitle("Open as — ${file.name}")
            .setItems(modes.map { it.second }.toTypedArray()) { _, idx ->
                val mime = modes[idx].first
                if (mime == "text_inline") {
                    pushState(NavState.TextViewer(file))
                } else {
                    openFileExternal(file, forceChooser = true, overrideMime = mime)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showBrowserOptionsDialog() {
        val opts = ArrayList<Pair<String, String>>()
        if (activeCategory == null) opts.add("new_folder" to "New folder")
        opts.add("sort" to "Sort by: ${sortMode.label}")
        opts.add("hidden" to if (showHidden) "Hide hidden files (.dotfiles)" else "Show hidden files (.dotfiles)")
        if (selectedFiles.size == 1) {
            opts.add("rename" to "Rename selected")
        }

        AlertDialog.Builder(this, palette.dialogTheme)
            .setTitle("Options")
            .setItems(opts.map { it.second }.toTypedArray()) { _, idx ->
                when (opts[idx].first) {
                    "new_folder" -> promptNewFolder()
                    "sort" -> showSortPickerDialog(saveAsDefault = false)
                    "hidden" -> {
                        showHidden = !showHidden
                        reloadBrowserData()
                    }
                    "rename" -> promptRename(File(selectedFiles.first()))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openFileExternal(file: File, forceChooser: Boolean, overrideMime: String? = null) {
        try {
            val uri = LocalFileProvider.uriFor(file)
            val mime = overrideMime ?: LocalFileProvider.mimeTypeFor(file.name)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (forceChooser || overrideMime != null) {
                startActivity(Intent.createChooser(intent, "Open with"))
            } else {
                try {
                    startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    startActivity(Intent.createChooser(intent, "Open with"))
                }
            }
        } catch (e: Throwable) {
            toast("Cannot open: ${e.message}")
        }
    }

    private fun shareFiles(files: List<File>) {
        val realFiles = files.filter { it.isFile }
        if (realFiles.isEmpty()) return
        try {
            if (realFiles.size == 1) {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = LocalFileProvider.mimeTypeFor(realFiles[0].name)
                    putExtra(Intent.EXTRA_STREAM, LocalFileProvider.uriFor(realFiles[0]))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "Share"))
            } else {
                val uris = ArrayList<Uri>(realFiles.map { LocalFileProvider.uriFor(it) })
                val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "Share ${realFiles.size} files"))
            }
            selectedFiles.clear()
            browserAdapter?.notifyDataSetChanged()
            refreshBrowserBars()
        } catch (e: Throwable) {
            toast("Share failed: ${e.message}")
        }
    }

    private fun toggleSelect(path: String) {
        if (!selectedFiles.add(path)) selectedFiles.remove(path)
        browserAdapter?.notifyDataSetChanged()
        refreshBrowserBars()
    }

    private fun stageClipboard(op: ClipOp) {
        if (selectedFiles.isEmpty()) return
        clipOp = op
        clipFiles.clear()
        clipFiles.addAll(selectedFiles.map { File(it) })
        selectedFiles.clear()
        browserAdapter?.notifyDataSetChanged()
        refreshBrowserBars()
    }

    private fun executePaste() {
        if (clipOp == ClipOp.NONE || clipFiles.isEmpty()) return
        val op = clipOp
        val sources = clipFiles.toList()
        val dest = currentDir
        ioExecutor.execute {
            try {
                FileOps.copyOrMove(sources, dest, op)
                mainHandler.post {
                    clipOp = ClipOp.NONE
                    clipFiles.clear()
                    reloadBrowserData()
                    toast("Done")
                }
            } catch (e: Throwable) {
                mainHandler.post { toast("Paste failed: ${e.message}") }
            }
        }
    }

    private fun extractZip(zipFile: File) {
        val dest = zipFile.parentFile ?: currentDir
        ioExecutor.execute {
            try {
                val out = FileOps.extractZip(zipFile, dest)
                mainHandler.post {
                    reloadBrowserData()
                    toast("Extracted to ${out.name}")
                }
            } catch (e: Throwable) {
                mainHandler.post { toast("Extract failed: ${e.message}") }
            }
        }
    }

    private fun promptGlobalSearch() {
        val edit = EditText(this).apply { hint = "e.g. pdf, photo, mp3" }
        AlertDialog.Builder(this, palette.dialogTheme)
            .setTitle("Search files")
            .setView(wrapDialogEdit(edit))
            .setPositiveButton("Search") { _, _ ->
                val q = edit.text.toString().trim()
                if (q.isNotEmpty()) {
                    pushState(NavState.Search(storageRoot, q))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptNewFolder() {
        val edit = EditText(this).apply { hint = "Folder name" }
        AlertDialog.Builder(this, palette.dialogTheme)
            .setTitle("New folder")
            .setView(wrapDialogEdit(edit))
            .setPositiveButton("Create") { _, _ ->
                val name = edit.text.toString().trim()
                if (name.isNotEmpty()) {
                    File(currentDir, name).mkdirs()
                    reloadBrowserData()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptRename(file: File) {
        val edit = EditText(this).apply { setText(file.name) }
        AlertDialog.Builder(this, palette.dialogTheme)
            .setTitle("Rename")
            .setView(wrapDialogEdit(edit))
            .setPositiveButton("Rename") { _, _ ->
                val newName = edit.text.toString().trim()
                if (newName.isNotEmpty() && newName != file.name) {
                    val target = File(file.parentFile, newName)
                    if (file.renameTo(target)) {
                        selectedFiles.clear()
                        if (screen == Screen.BROWSER) reloadBrowserData() else refreshHomeDataAsync()
                    } else {
                        toast("Rename failed")
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptZipSelected() {
        if (selectedFiles.isEmpty()) return
        val edit = EditText(this).apply { setText("archive.zip") }
        AlertDialog.Builder(this, palette.dialogTheme)
            .setTitle("Compress to ZIP")
            .setView(wrapDialogEdit(edit))
            .setPositiveButton("Create") { _, _ ->
                val name = edit.text.toString().trim()
                if (name.isNotEmpty()) {
                    val srcs = selectedFiles.map { File(it) }
                    val dest = if (activeCategory == null) currentDir else File(storageRoot, "Download")
                    ioExecutor.execute {
                        try {
                            val out = FileOps.createZip(srcs, dest, name)
                            mainHandler.post {
                                selectedFiles.clear()
                                reloadBrowserData()
                                toast("Created ${out.name}")
                            }
                        } catch (e: Throwable) {
                            mainHandler.post { toast("ZIP failed: ${e.message}") }
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDelete(files: List<File>) {
        if (files.isEmpty()) return
        val msg = if (files.size == 1) "Delete \"${files[0].name}\"?" else "Delete ${files.size} selected item(s)?"
        AlertDialog.Builder(this, palette.dialogTheme)
            .setTitle("Delete")
            .setMessage(msg)
            .setPositiveButton("Delete") { _, _ ->
                ioExecutor.execute {
                    files.forEach { if (it.isDirectory) it.deleteRecursively() else it.delete() }
                    mainHandler.post {
                        selectedFiles.clear()
                        if (screen == Screen.BROWSER) reloadBrowserData() else refreshHomeDataAsync()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDetailsDialog(item: FileRow) {
        val msg = buildString {
            append("Path:\n${item.file.absolutePath}\n\n")
            append("Type: ${if (item.isDir) "Folder" else item.ext.uppercase().ifEmpty { "File" }}\n")
            if (item.isDir) append("Items: ${item.childCount}\n")
            else append("Size: ${FileOps.formatSize(item.sizeBytes)} (${item.sizeBytes} bytes)\n")
            append("Modified: ${FileOps.formatDate(item.lastModified)}")
        }
        AlertDialog.Builder(this, palette.dialogTheme)
            .setTitle(item.name)
            .setMessage(msg)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true

    private fun requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } catch (_: Throwable) {
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    // =========================================================================
    // UI HELPERS
    // =========================================================================
    private fun wrapDialogEdit(edit: EditText): FrameLayout = FrameLayout(this).apply {
        setPadding(dp(20), dp(12), dp(20), dp(4))
        addView(edit)
    }

    private fun makeTopTextBtn(label: String, textColor: Int, sizeSp: Float = 14f, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { onClick() }
        }

    private fun makePillBtn(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedBox(bg, 0, dp(10), 0)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { onClick() }
        }

    private fun View.setMarginsRight(px: Int) {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = px }
    }

    private fun roundedBox(fillColor: Int, strokeColor: Int, radiusPx: Int, strokeWidthPx: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(fillColor)
            if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dp(v: Float): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
