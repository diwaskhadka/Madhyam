package dev.madhyam

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.madhyam.ui.dayLabel
import dev.madhyam.ui.hhmm
import dev.madhyam.core.IptvException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Top-level pages of the app. */
sealed interface Screen {
    data object Loading : Screen
    data object Setup : Screen
    data object Main : Screen
    /** Full-screen video; Back returns to [Screen.Main]. */
    data object Player : Screen
}

/** Entries of the navigation rail. */
enum class Section(val label: String, val kind: String?) {
    Home("Home", null),
    Live("Live TV", "live"),
    Movies("Movies", "movie"),
    Series("Series", "series"),
    Favorites("Favorites", null),
    Recent("Recent", null),
    Search("Search", null),
    Settings("Settings", null),
}

/** What the Home page shows (each row can be switched off in Settings › Home). */
data class HomeData(
    val continueWatching: List<Item> = emptyList(),
    val favoriteLive: List<Item> = emptyList(),
    val recentLive: List<Item> = emptyList(),
    val favoriteVod: List<Item> = emptyList(),
    val addedMovies: List<Item> = emptyList(),
    val addedSeries: List<Item> = emptyList(),
    val loaded: Boolean = false,
)

/** Where Undo is, after a hide. */
private const val UNDO_HINT = "Hold OK on a category to undo."

/** A row of the category panel; [isAll] is the synthetic "All" entry (group = null). */
data class Category(val name: String, val count: Int, val isAll: Boolean = false)

/** The search page's first language chip: the languages in [AppSettings.searchLanguages] together. */
const val MY_LANGUAGES = "#mine"

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as App).repo
    val settings: AppSettings = repo.settings
    val playback = Playback(app, settings)

    var screen by mutableStateOf<Screen>(Screen.Loading)
        private set
    var sources by mutableStateOf<List<Source>>(emptyList())
        private set
    var source by mutableStateOf<Source?>(null)
        private set
    var section by mutableStateOf(Section.Live)
        private set

    // Category panel and the list beside it.
    var categories by mutableStateOf<List<Category>>(emptyList())
        private set
    /** Selected category name; null = all. */
    var group by mutableStateOf<String?>(null)
        private set
    var items by mutableStateOf<List<Item>>(emptyList())
        private set
    var total by mutableStateOf(0)
        private set
    /** Free TV in Live TV: "category" or "country". */
    var liveGroupBy by mutableStateOf(settings.freeTvGroupBy)
        private set

    // Details page of a film or series (Movies, Series, Favorites…); null = the grid or list.
    var details by mutableStateOf<Item?>(null)
        private set
    var detailsInfo by mutableStateOf<DetailsInfo?>(null)
        private set
    /** IMDb / Rotten Tomatoes ratings of the open details page (needs an OMDb key). */
    var ratings by mutableStateOf<ExternalRatings?>(null)
        private set
    var detailsLoading by mutableStateOf(false)
        private set
    var episodes by mutableStateOf<List<Item>>(emptyList())
        private set
    /** Season tab shown on a series page. */
    var season by mutableStateOf<String?>(null)
        private set
    /** The poster last opened, so the grid puts the focus back on it. */
    var lastOpenedId by mutableStateOf<String?>(null)
        private set
    /** "Continue watching" row above the Movies and Series grids. */
    var continueItems by mutableStateOf<List<Item>>(emptyList())
        private set
    var query by mutableStateOf("")
        private set

    // Live TV info pane: the channel under the focus.
    var focused by mutableStateOf<Item?>(null)
        private set
    var upcoming by mutableStateOf<List<Programme>>(emptyList())
        private set

    var favorites by mutableStateOf<Set<String>>(emptySet())
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    /** Bumped whenever settings change, for screens that show the settings' collections (hidden categories, extra guides…); the simple settings are snapshot state themselves. */
    var settingsVersion by mutableStateOf(0)
        private set
    val nowNext = mutableStateMapOf<String, NowNext>()

    val engineVersion: String get() = repo.version

    /** Settings › Appearance (snapshot state, so only a theme change recomposes the theme, not every setting). */
    val themeName: String get() = settings.theme
    val customColor: String get() = settings.customColor
    val customLight: Boolean get() = settings.customLight

    private var itemsJob: Job? = null
    private var searchJob: Job? = null
    private var focusJob: Job? = null
    private var detailsJob: Job? = null
    private var loadingMore = false

    init {
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            repo.init()
            // Remembered for next time's progress bar (only when there was a catalog to load).
            if (repo.hasSnapshot) changeSettings { lastLoadMs = System.currentTimeMillis() - started }
            sources = repo.sources()
            favorites = repo.favoriteIds()
            if (sources.isEmpty()) {
                screen = Screen.Setup
                if (!settings.freeTvPreinstalled) preinstallFreeTv()
            } else {
                // Upgrading with playlists already set up: their choice stands, nothing is added.
                if (!settings.freeTvPreinstalled) changeSettings { freeTvPreinstalled = true }
                screen = Screen.Main
                val start = settings.lastSourceId?.let { id -> sources.firstOrNull { it.id == id } } ?: sources.first()
                section = startSection()
                selectSource(start)
            }
            // Guides last: the pages show first, now/next fills in when they are in.
            repo.loadCachedGuides()
            refreshNowNext()
            refreshStaleGuides()
        }
        // The shared player only runs while it is on screen (#25): leaving the player from Search,
        // Favorites, Recent or Home, or Live TV for another section, stops the stream. Otherwise it
        // decodes into no surface and holds the provider's only connection.
        viewModelScope.launch {
            snapshotFlow { playerShown }.collect { shown -> if (!shown) stopHiddenPlayer() }
        }
        // Keep "now playing" fresh while the app is open.
        viewModelScope.launch {
            while (isActive) {
                delay(60_000)
                refreshNowNext()
            }
        }
    }

    private fun startSection(): Section {
        val name = if (settings.startupSection == "Last") settings.lastSection else settings.startupSection
        return Section.entries.firstOrNull { it.name == name && it != Section.Settings && it != Section.Search } ?: Section.Live
    }

    override fun onCleared() {
        playback.release()
    }

    /** Re-download guides older than the configured age in the background; never blocks watching. */
    private suspend fun refreshStaleGuides() {
        for (s in sources) {
            try {
                val age = repo.epgAgeMs(s.id)
                if (age != null && age < settings.epgRefreshHours * 3600_000L) continue
                if (!repo.hasEpg(s.id)) continue
                repo.refreshEpg(s.id)
                refreshNowNext()
            } catch (e: Exception) {
                android.util.Log.w(Repository.TAG, "background guide refresh failed for ${s.name}", e)
            }
        }
        // Settings › Guide › Extra guide URLs, on the same schedule (Windows does the same).
        val urls = settings.extraEpgUrls.toList()
        val age = repo.extraEpgAgeMs()
        if (urls.isNotEmpty() && (age == null || age > settings.epgRefreshHours * 3600_000L)) {
            try {
                repo.refreshExtraEpg(urls)
                refreshNowNext()
            } catch (e: Exception) {
                android.util.Log.w(Repository.TAG, "extra guide refresh failed", e)
            }
        }
    }

    private fun explain(e: Throwable): String = when (e) {
        is IptvException -> when (e.code) {
            "api" -> "The server refused the request: ${e.message?.substringAfter(": ")}"
            "parse" -> "The server's answer could not be read: ${e.message?.substringAfter(": ")}"
            else -> e.message ?: e.code
        }
        is java.net.UnknownHostException -> "Server not found. Check the address and your connection."
        is java.net.SocketTimeoutException -> "The server took too long to answer."
        is java.io.IOException -> if (e.message?.startsWith("OpenSubtitles") == true) e.message!! else "Network error: ${e.message}"
        else -> e.message ?: e.javaClass.simpleName
    }

    /** Run a long task with a status line; errors become a readable message. */
    private fun task(label: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            busy = label
            message = null
            try {
                block()
            } catch (e: Exception) {
                message = explain(e)
            } finally {
                busy = null
            }
        }
    }

    fun dismissMessage() {
        message = null
    }

    fun toast(text: String) {
        message = text
    }

    /** Change settings and save them (settings.json is written in the background). */
    fun changeSettings(block: AppSettings.() -> Unit) {
        settings.block()
        settings.save()
        settingsVersion++
    }

    // ------------------------------------------------------------- sources

    fun showSetup() = withPin("Enter the PIN to add a playlist") {
        screen = Screen.Setup
    }

    fun cancelSetup() {
        if (sources.isNotEmpty()) screen = Screen.Main
    }

    /** The "Adding playlist" pop-up while a playlist loads (null: none). */
    var loading by mutableStateOf<LoadState?>(null)
        private set

    fun closeLoading() {
        loading = null
    }

    /**
     * Add a playlist with the loading pop-up: each step ticked as it finishes, the size
     * downloaded and how many channels, movies and series came in. A failure stays on the
     * pop-up until it is closed.
     */
    private fun addWithProgress(label: String, name: String, xtream: Boolean, add: suspend ((LoadStatus) -> Unit) -> Int) {
        val state = LoadState(name, xtream)
        loading = state
        val report: (LoadStatus) -> Unit = { s -> viewModelScope.launch(Dispatchers.Main) { state.report(s) } }
        task(label) {
            try {
                val id = add(report)
                state.report(LoadStatus(LoadStatus.Step.Pages))
                afterAdd(id)
                state.done()
                // Long enough to read the counts (the status line is already gone).
                viewModelScope.launch {
                    delay(4000)
                    if (loading === state) loading = null
                }
            } catch (e: Exception) {
                state.failed(explain(e))
                throw e
            }
        }
    }

    fun addM3u(name: String, url: String) = name.ifBlank { "Playlist" }.let { n ->
        addWithProgress("Downloading playlist…", n, xtream = false) { repo.addM3u(n, url.trim(), it) }
    }

    fun addXtream(name: String, server: String, user: String, pass: String) = name.ifBlank { "Provider" }.let { n ->
        addWithProgress("Logging in and downloading the catalog…", n, xtream = true) { repo.addXtream(n, server.trim(), user.trim(), pass, it) }
    }

    fun addFreeTv() = addWithProgress("Downloading Free TV channels…", FreeTv.NAME, xtream = false) { report ->
        repo.addFreeTv(report).also { id -> changeSettings { freeTvSourceId = id } }
    }

    /** First start: Free TV comes preinstalled, so there is something to watch at once. Tried again on the next start if it fails (offline). */
    private fun preinstallFreeTv() = task("Setting up Free TV channels…") {
        val id = repo.addFreeTv()
        changeSettings {
            freeTvSourceId = id
            freeTvPreinstalled = true
        }
        afterAdd(id)
    }

    private suspend fun afterAdd(id: Int) {
        sources = repo.sources()
        screen = Screen.Main
        sources.firstOrNull { it.id == id }?.let {
            section = Section.Live
            selectSource(it)
        }
    }

    fun selectSource(s: Source) {
        source = s
        changeSettings { lastSourceId = s.id }
        liveGroupBy = if (s.isFreeTv) settings.freeTvGroupBy else "category"
        selectSection(if (section == Section.Search || section == Section.Settings) Section.Live else section)
    }

    fun refreshSource(s: Source) = task("Refreshing ${s.name}…") {
        val hid = hidingNewCategories(s.id) { repo.refresh(s.id) }
        sources = repo.sources()
        if (s.id == source?.id) reloadSection()
        message = "${s.name} is up to date." + if (hid > 0) " Hid ${categoryCount(hid, "new ")}." else ""
    }

    fun refreshGuide(s: Source) = task("Downloading the guide for ${s.name}…") {
        repo.refreshEpg(s.id)
        refreshNowNext()
        message = "Guide updated."
    }

    fun updateSource(s: Source, name: String, location: String?, server: String?, user: String?, pass: String?) =
        task("Saving ${s.name}…") {
            hidingNewCategories(s.id) { repo.updateSource(s.id, name, location, server, user, pass) }
            sources = repo.sources()
            sources.firstOrNull { it.id == source?.id }?.let { source = it }
            reloadSection()
            message = "Saved."
        }

    fun removeSource(s: Source) = task("Removing ${s.name}…") {
        repo.removeSource(s.id)
        if (settings.freeTvSourceId == s.id) changeSettings { freeTvSourceId = null }
        settings.hiddenCategories.keys.removeAll { it.startsWith("${s.id}:") }
        settings.keepRules.keys.removeAll { it.startsWith("${s.id}:") }
        settings.hideUndo = settings.hideUndo?.takeIf { u -> (u.hid.keys + u.shown.keys).none { it.startsWith("${s.id}:") } }
        settings.save()
        sources = repo.sources()
        if (source?.id == s.id) {
            source = null
            playback.stop()
        }
        when {
            sources.isEmpty() -> screen = Screen.Setup
            source == null -> selectSource(sources.first())
        }
    }

    /** Turn the Free TV playlist on or off (Settings). */
    fun setFreeTv(on: Boolean) {
        val existing = sources.firstOrNull { it.isFreeTv }
        if (on && existing == null) addFreeTv()
        if (!on && existing != null) removeSource(existing)
    }

    suspend fun account(s: Source): Account = repo.account(s.id)

    suspend fun groupsOf(s: Source, kind: String, field: String? = null): List<Group> = repo.groups(s.id, kind, field)

    fun setHidden(s: Source, kind: String, name: String, hidden: Boolean) {
        val change = mapOf(AppSettings.hiddenKey(s.id, kind) to setOf(name))
        if (hidden) changeHidden(hide = change) else changeHidden(show = change)
        if (s.id == source?.id) reloadSection()
    }

    fun clearHistory() = task("Clearing history…") {
        repo.clearHistory()
        message = "Watch history cleared."
    }

    // ------------------------------------------------------------ browsing

    private val kindKey: String?
        get() = section.kind?.let { if (it == "live" && liveGroupBy == "country") "live:country" else it }

    private val groupField: String? get() = if (section == Section.Live && liveGroupBy == "country") FreeTv.COUNTRY_FIELD else null

    fun selectSection(s: Section) {
        stopSelecting() // a selection belongs to the page it was made on
        if (s == Section.Settings && section != Section.Settings && settings.parentalLockSettings && parentalActive && !unlocked) {
            withPin("Enter the PIN to open Settings") { selectSection(s) }
            return
        }
        if (s != section) {
            // The page changes now, its data a moment later: never draw the old section's list
            // (or a focusable row of it) in the new page.
            itemsJob?.cancel()
            categories = emptyList()
            items = emptyList()
            continueItems = emptyList()
            total = 0
            loadedRows = 0
            group = null
            lockedGroup = false
            categoriesOpen = true
            previewFocused = false
        }
        sectionLoading = true
        section = s
        if (s != Section.Live) guideOpen = false
        if (s != Section.Settings && s != Section.Search) changeSettings { lastSection = s.name }
        reloadSection()
    }

    private fun reloadSection() {
        closeDetailsSilently()
        itemsJob?.cancel()
        itemsJob = viewModelScope.launch {
            val src = source
            val s = section
            when {
                s.kind != null && src != null -> {
                    categories = buildCategories(src, s)
                    loadContinue()
                    // Keep the selected category if it still exists.
                    val keep = group?.takeIf { g -> categories.any { !it.isAll && it.name == g } }
                    loadGroup(keep)
                }
                s == Section.Home -> loadHome()
                s == Section.Favorites -> setItems(byPageKind(repo.favorites()))
                s == Section.Recent -> setItems(byPageKind(repo.recent()))
                else -> setItems(emptyList())
            }
            sectionLoading = false
        }
    }

    /** "All …" first, then the section's categories that are not hidden, in the chosen order. */
    private suspend fun buildCategories(src: Source, s: Section): List<Category> {
        val kind = s.kind ?: return emptyList()
        val hidden = settings.hidden(src.id, kindKey!!)
        val groups = repo.groups(src.id, kind, groupField).filter { it.name !in hidden }
            .let { sortCategories(it, kind) }
        // Not the sum of the groups: a channel can be in several countries.
        val allCount = repo.query(src.id, kind, null, hidden, "provider", 0, 1, groupField).total
        val all = Category(
            when (s) {
                Section.Live -> if (groupField != null) "All countries" else "All channels"
                Section.Movies -> "All movies"
                else -> "All series"
            },
            allCount,
            isAll = true,
        )
        return listOf(all) + groups.map { Category(it.name, it.count) }
    }

    /** The current section's first load is still running (the rail waits before moving in). */
    var sectionLoading by mutableStateOf(false)
        private set

    /** Live TV, Movies, Series: the category column is showing (else the content has the room). */
    var categoriesOpen by mutableStateOf(true)

    /** The column was reopened with Left: it takes the focus once it is composed. */
    var focusCategories by mutableStateOf(false)

    /** The rail is about to move the focus into Live TV: the channel list must not take it. */
    var skipChannelFocus = false

    /** OK on a menu entry is moving the focus into its page (not a D-pad Right). */
    var enteringPage = false

    /** Home's banner opened a details page: the focus comes back to its Details button. */
    var heroDetailsOpened = false

    /** Set while Live TV hands the focus to one row: the way into the channels must not redirect it. */
    var channelEntry: androidx.compose.ui.focus.FocusRequester? = null

    /** Live TV: the preview has the focus, so the channels shrink to their logos. */
    var previewFocused by mutableStateOf(false)

    /** Remember a search for the list on the search page (newest first). */
    fun addSearchHistory(q: String) {
        val text = q.trim()
        if (text.isEmpty()) return
        changeSettings {
            searchHistory.removeAll { it.equals(text, ignoreCase = true) }
            searchHistory.add(0, text)
            while (searchHistory.size > 14) searchHistory.removeAt(searchHistory.lastIndex)
        }
    }

    fun clearSearchHistory() = changeSettings { searchHistory.clear() }

    fun openCategories() {
        categoriesOpen = true
        focusCategories = true
    }

    /**
     * Show a category. Moving the focus over a locked one only says it is locked; OK on it
     * ([fromClick]) asks for the PIN.
     */
    private var previewJob: Job? = null

    /**
     * The focus moved onto a category: show it once the focus rests there. Passing over categories
     * (pressing or holding Down) loads nothing, so the grid isn't rebuilt on every step.
     */
    fun previewCategory(c: Category) {
        previewJob?.cancel()
        val name = if (c.isAll) null else c.name
        if (name == group && !lockedGroup && items.isNotEmpty()) return
        pendingCategory = c
        previewJob = viewModelScope.launch {
            delay(CATEGORY_SETTLE_MS)
            pendingCategory = null
            selectCategory(c, fromPreview = true)
        }
    }

    private var pendingCategory: Category? = null

    /** The focused category is still waiting or loading: entering its list now would land in the old one. */
    val categoryPending: Boolean get() = previewJob?.isActive == true || itemsJob?.isActive == true

    /** Show the focused category now (no more waiting) and return once its items are in. */
    suspend fun awaitCategory() {
        val c = pendingCategory
        if (c != null && previewJob?.isActive == true) selectCategory(c)
        itemsJob?.join()
    }

    fun selectCategory(c: Category, fromClick: Boolean = false, fromPreview: Boolean = false) {
        if (!fromPreview) {
            previewJob?.cancel()
            pendingCategory = null
        }
        val name = if (c.isAll) null else c.name
        if (name != null && isCategoryLocked(name)) {
            if (fromClick) {
                withPin("Enter the PIN to open “$name”") { selectCategory(c, fromClick = true) }
            } else {
                itemsJob?.cancel()
                group = name
                lockedGroup = true
                items = emptyList()
                listGroup = name
                total = 0
                loadedRows = 0
            }
            return
        }
        if (name == group && details == null && items.isNotEmpty() && !lockedGroup) return
        itemsJob?.cancel()
        sectionLoading = false
        itemsJob = viewModelScope.launch { loadGroup(name) }
    }

    /** The selected category is locked and shown empty until the PIN is entered. */
    var lockedGroup by mutableStateOf(false)
        private set

    fun groupLiveBy(by: String) {
        if (by == liveGroupBy) return
        liveGroupBy = by
        group = null
        changeSettings { freeTvGroupBy = by }
        reloadSection()
    }

    private val isVod get() = section == Section.Movies || section == Section.Series

    private val sort: String
        get() = when {
            isVod -> settings.vodSort
            section == Section.Live && settings.liveSortAz -> "name_asc"
            else -> "provider"
        }

    private val minRating: Double get() = if (isVod) settings.vodMinRating.toDouble() else 0.0

    fun setVodSort(sort: String) {
        if (sort == settings.vodSort) return
        changeSettings { vodSort = sort }
        reloadGrid()
    }

    fun setVodMinRating(rating: Int) {
        if (rating == settings.vodMinRating) return
        changeSettings { vodMinRating = rating }
        reloadGrid()
    }

    private fun reloadGrid() {
        lastOpenedId = null
        itemsJob?.cancel()
        itemsJob = viewModelScope.launch { loadGroup(group) }
    }

    /** Films (Movies) or episodes (Series) started but not finished. */
    private suspend fun loadContinue() {
        val want = when (section) {
            Section.Movies -> "movie"
            Section.Series -> "episode"
            else -> null
        }
        continueItems = if (want == null) emptyList() else repo.continueWatching(40).filter { it.kind == want && it.durationSec > 0 }
    }

    private suspend fun loadGroup(name: String?) {
        val src = source ?: return
        val kind = section.kind ?: return
        group = name
        closeDetailsSilently()
        // A locked category stays empty with its note until the PIN is entered.
        lockedGroup = name != null && isCategoryLocked(name)
        if (lockedGroup) {
            setItems(emptyList())
            return
        }
        val hidden = if (name == null) settings.hidden(src.id, kindKey!!) + lockedCategoryNames() else emptySet()
        val page = repo.query(src.id, kind, name, hidden, sort, 0, PAGE, groupField, minRating)
        total = page.total
        setItems(page.items.filterNot { itemLocked(it) }, page.total, rows = page.items.size)
        // The info pane follows the list: drop a channel that is not in it (unless it is playing).
        if (focused != null && focused?.id != playback.current?.id && page.items.none { it.id == focused?.id }) {
            focused = null
            upcoming = emptyList()
        }
    }

    /** Called by lists when the focus nears the end of what is loaded. */
    fun loadMore() {
        val src = source ?: return
        val kind = section.kind ?: return
        if (loadingMore || loadedRows >= total) return
        loadingMore = true
        viewModelScope.launch {
            try {
                val hidden = if (group == null) settings.hidden(src.id, kindKey!!) + lockedCategoryNames() else emptySet()
                val page = repo.query(src.id, kind, group, hidden, sort, loadedRows, PAGE, groupField, minRating)
                loadedRows += page.items.size
                items = items + page.items.filterNot { itemLocked(it) }
                fetchNowNext(page.items)
                if (guideOpen) guideData = guideData + repo.guide(page.items.filter { it.isLive }.map { it.id }, guideFrom, guideTo)
            } finally {
                loadingMore = false
            }
        }
    }

    /** Every row of the current list is loaded. */
    val allLoaded: Boolean get() = loadedRows >= total

    /** Load the rest of the current list in one go (wrap-around from the top to the very end). */
    suspend fun loadAll() {
        val src = source ?: return
        val kind = section.kind ?: return
        while (loadingMore) delay(20)
        if (loadedRows >= total) return
        loadingMore = true
        try {
            val hidden = if (group == null) settings.hidden(src.id, kindKey!!) + lockedCategoryNames() else emptySet()
            val page = repo.query(src.id, kind, group, hidden, sort, loadedRows, total - loadedRows, groupField, minRating)
            loadedRows += page.items.size
            items = items + page.items.filterNot { itemLocked(it) }
            // Only the end shows: guide data for it alone, not for tens of thousands of channels.
            val end = page.items.takeLast(PAGE)
            fetchNowNext(end)
            if (guideOpen) guideData = guideData + repo.guide(end.filter { it.isLive }.map { it.id }, guideFrom, guideTo)
        } finally {
            loadingMore = false
        }
    }

    /** [rows]: how many rows of the engine's list [list] came from (locked items are left out). */
    /**
     * The category [items] belong to. [group] changes as soon as a category is chosen; this one only
     * when its items arrive, so a list keyed on it is rebuilt once per category, not twice.
     */
    var listGroup by mutableStateOf<String?>(null)
        private set

    private suspend fun setItems(list: List<Item>, count: Int = list.size, rows: Int = list.size) {
        items = list
        listGroup = group
        loadedRows = rows
        total = count
        fetchNowNext(list)
    }

    private suspend fun fetchNowNext(list: List<Item>) {
        val live = list.filter { it.isLive }.map { it.id }
        live.chunked(300).forEach { nowNext.putAll(repo.nowNext(it)) }
    }

    private suspend fun refreshNowNext() {
        fetchNowNext(items.take(600))
        playback.current?.takeIf { it.isLive }?.let { fetchNowNext(listOf(it)) }
    }

    /** The search page is open; [searchScoped]: over the current section and category only. */
    var searchOpen by mutableStateOf(false)
        private set
    var searchScoped by mutableStateOf(false)
        private set
    var searchResults by mutableStateOf<List<Item>>(emptyList())
        private set

    /** Each result's picture quality, guessed from its name and category tags (see [Quality]). */
    var searchQualities by mutableStateOf<Map<String, Quality>>(emptyMap())
        private set

    /** The quality chip picked over the results; null = All. */
    var searchQuality by mutableStateOf<Quality?>(null)

    /** Each result's language, guessed from its category and name tags (see [Language]). */
    var searchLanguages by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    /** The language chip picked over the results; null = All, [MY_LANGUAGES] = English + Hindi (the start). */
    var searchLanguage by mutableStateOf<String?>(MY_LANGUAGES)

    /** [searchResults] without the languages hidden from search (hold OK on a language chip). */
    val visibleSearchResults: List<Item>
        get() {
            @Suppress("UNUSED_EXPRESSION") settingsVersion
            val hidden = settings.hiddenLanguages
            if (hidden.isEmpty()) return searchResults
            return searchResults.filter { searchLanguages[it.id] !in hidden }
        }

    /** [visibleSearchResults] narrowed to the picked language chip (all of them when it has none left). */
    val languageSearchResults: List<Item>
        get() {
            val visible = visibleSearchResults
            val l = searchLanguage ?: return visible
            val mine = settings.searchLanguages
            return visible.filter { if (l == MY_LANGUAGES) searchLanguages[it.id] in mine else searchLanguages[it.id] == l }.ifEmpty { visible }
        }

    /** [languageSearchResults] narrowed to the picked quality chip (all of them when it has none left). */
    val shownSearchResults: List<Item>
        get() {
            val byLanguage = languageSearchResults
            val q = searchQuality ?: return byLanguage
            return byLanguage.filter { searchQualities[it.id] == q }.ifEmpty { byLanguage }
        }

    /** Leave [language] out of search results from now on. */
    fun hideLanguage(language: String) {
        if (searchLanguage == language) searchLanguage = null
        changeSettings { hiddenLanguages += language }
    }

    /** Show every hidden language in search results again. */
    fun showHiddenLanguages() = changeSettings { hiddenLanguages.clear() }

    /** The text [searchResults] are for, so "No results" doesn't flash while typing. */
    var searchedFor by mutableStateOf("")
        private set

    fun openSearch(scoped: Boolean) {
        searchJob?.cancel()
        searchScoped = scoped
        query = ""
        searchedFor = ""
        searchResults = emptyList()
        searchQualities = emptyMap()
        searchQuality = null
        searchLanguages = emptyMap()
        searchLanguage = MY_LANGUAGES
        searchOpen = true
    }

    fun closeSearch() {
        searchJob?.cancel()
        searchOpen = false
    }

    /** Runs off the main thread (the engine calls are on the IO dispatcher), after a typing pause. */
    fun search(q: String) {
        query = q
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(300)
            val hits = if (searchScoped) sectionHits(q) else searchHits(q)
            val (qualities, languages) = withContext(Dispatchers.Default) {
                hits.associate { it.id to Quality.of(it) } to hits.associate { it.id to Language.of(it) }
            }
            searchQualities = qualities
            searchLanguages = languages
            searchResults = hits
            searchedFor = q
            fetchNowNext(hits.take(300))
        }
    }

    /** Matches in the current section and category. */
    private suspend fun sectionHits(q: String): List<Item> {
        val src = source ?: return emptyList()
        val kind = section.kind ?: return emptyList()
        if (q.isBlank()) return emptyList()
        val hidden = if (group == null) settings.hidden(src.id, kindKey!!) + lockedCategoryNames() else emptySet()
        return repo.query(src.id, kind, group, hidden, sort, 0, PAGE, groupField, minRating, q).items.filterNot { itemLocked(it) }
    }

    /** The focus moved onto a channel: show its programme in the info pane. */
    fun focus(item: Item) {
        if (focused?.id == item.id) return
        focused = item
        focusJob?.cancel()
        focusJob = viewModelScope.launch {
            upcoming = emptyList()
            delay(150) // scrolling fast through a list should not query every row
            if (item.isLive) upcoming = repo.upcoming(item.id).take(8)
        }
    }

    /**
     * OK on an item. Live TV: the first press plays the channel in the preview window, a second
     * press on the playing channel goes full screen. Films and series open their details page;
     * episodes play full screen.
     */
    fun open(item: Item) {
        if (searchOpen) addSearchHistory(query)
        if (itemLocked(item)) {
            withPin("Enter the PIN to open “${item.name}”") { open(item) }
            return
        }
        when {
            item.isSeries || item.kind == "movie" -> showDetails(item)
            item.isEpisode -> resume(item)
            item.isLive && section == Section.Live && !searchOpen && settings.previewOnSelect && playback.current?.id != item.id -> {
                playback.play(item, items.filter { it.isLive })
                viewModelScope.launch { repo.recordPlay(item.id) }
            }
            item.isLive && playback.current?.id == item.id -> screen = Screen.Player
            else -> viewModelScope.launch {
                playback.play(item, (if (searchOpen) shownSearchResults else items).filter { it.isLive })
                repo.recordPlay(item.id)
                screen = Screen.Player
            }
        }
    }

    // ------------------------------------------------------------ details

    /** Open the details page of a film or series and load its details (and episodes). */
    fun showDetails(item: Item, then: (suspend () -> Unit)? = null) {
        if (itemLocked(item)) {
            withPin("Enter the PIN to open “${item.name}”") { showDetails(item, then) }
            return
        }
        lastOpenedId = item.id
        detailsJob?.cancel()
        details = item
        detailsInfo = null
        ratings = null
        episodes = emptyList()
        season = null
        detailsLoading = true
        detailsJob = viewModelScope.launch {
            try {
                val fresh = repo.item(item.id) ?: item
                details = fresh
                val info = repo.details(fresh)
                // Above the age limit: the page closes and asks for the PIN.
                val age = Parental.age(info?.ageRating)
                if (age != null && settings.parentalMaxAge > 0 && age > settings.parentalMaxAge && parentalActive && !unlocked) {
                    closeDetailsSilently()
                    withPin("“${fresh.name}” is rated $age+. Enter the PIN to open it") { showDetails(item, then) }
                    return@launch
                }
                detailsInfo = info
                if (settings.omdbApiKey.isNotBlank()) {
                    val info = detailsInfo
                    viewModelScope.launch { ratings = repo.ratings(fresh, info).takeIf { details?.id == fresh.id } }
                }
                if (fresh.isSeries) {
                    episodes = try {
                        repo.episodes(fresh)
                    } catch (e: Exception) {
                        message = "Episodes could not be loaded: ${explain(e)}"
                        emptyList()
                    }
                    season = resumeEpisode()?.season ?: episodes.firstOrNull()?.season
                }
            } finally {
                detailsLoading = false
            }
            then?.invoke()
        }
    }

    /**
     * Set by the page under a details page (Movies and Series): moves the focus back to the poster
     * that was opened, before the details page goes, so it never lands anywhere else in between.
     */
    var detailsReturn: (() -> Unit)? = null

    /** True while [detailsReturn] runs: the details page lets the focus go. */
    var leavingDetails = false
        private set

    /** Back on the details page. */
    fun closeDetails() {
        leavingDetails = true
        detailsReturn?.let { runCatching { it() } }
        leavingDetails = false
        closeDetailsSilently()
        viewModelScope.launch { loadContinue() }
    }

    private fun closeDetailsSilently() {
        detailsJob?.cancel()
        details = null
        detailsInfo = null
        episodes = emptyList()
        season = null
        detailsLoading = false
    }

    fun selectSeason(s: String) {
        season = s
    }

    /** Episode to offer as "Resume": started but unfinished, else the first unwatched one after a watched one. */
    fun resumeEpisode(): Item? =
        episodes.firstOrNull { it.isStarted }
            ?: if (episodes.any { it.isWatched }) episodes.firstOrNull { !it.isWatched } else null

    fun playMovie(startOver: Boolean = false) {
        val it = details?.takeIf { !it.isSeries } ?: return
        viewModelScope.launch {
            val resume = if (!startOver && settings.resumePlayback && it.isStarted) (it.positionSec * 1000).toLong() else 0L
            playback.play(it, listOf(it), resume)
            repo.recordPlay(it.id)
            screen = Screen.Player
        }
    }

    fun playEpisode(ep: Item, startOver: Boolean = false) {
        season = ep.season
        viewModelScope.launch {
            val resume = if (!startOver && settings.resumePlayback && ep.isStarted) (ep.positionSec * 1000).toLong() else 0L
            playback.play(ep, episodes.ifEmpty { listOf(ep) }, resume)
            repo.recordPlay(ep.id)
            screen = Screen.Player
        }
    }

    /** Continue watching / Recent: resume a film or an episode, with its details page behind the player. */
    fun resume(item: Item) {
        if (itemLocked(item)) {
            withPin("Enter the PIN to watch “${item.name}”") { resume(item) }
            return
        }
        when {
            item.isEpisode -> viewModelScope.launch {
                val series = item.seriesId?.let { repo.item(it) }
                if (series == null) {
                    // The series is gone from the catalog: just play the episode.
                    val resume = if (settings.resumePlayback) repo.resumePositionMs(item.id) else 0L
                    playback.play(item, listOf(item), resume)
                    repo.recordPlay(item.id)
                    screen = Screen.Player
                } else {
                    showDetails(series) { playEpisode(episodes.firstOrNull { it.id == item.id } ?: item) }
                }
            }
            else -> showDetails(item) { playMovie() }
        }
    }

    /** Watched mark on one film or episode. */
    fun toggleWatched(item: Item) = setWatched(listOf(item), !item.isWatched)

    fun setWatched(list: List<Item>, watched: Boolean) {
        viewModelScope.launch {
            repo.setWatched(list, watched)
            reloadDetailsProgress()
            // The lists on screen show watched marks too.
            val fresh = list.mapNotNull { repo.item(it.id) }.associateBy { it.id }
            items = items.map { fresh[it.id] ?: it }
            searchResults = searchResults.map { fresh[it.id] ?: it }
            continueItems = continueItems.map { fresh[it.id] ?: it }
        }
    }

    // ------------------------------------------------------------ options (hold OK)

    var optionsItem by mutableStateOf<Item?>(null)
        private set
    var optionsCategory by mutableStateOf<Category?>(null)
        private set

    fun showOptions(item: Item) {
        viewModelScope.launch {
            // Rows can be older than the last play or watched mark.
            optionsItem = repo.item(item.id) ?: item
        }
    }

    fun showOptions(c: Category) {
        optionsCategory = c
    }

    fun closeOptions() {
        optionsItem = null
        optionsCategory = null
    }

    // ------------------------------------------------------------ select multiple (hold OK)

    /** Ticking several items, then one action for all of them (hold OK › Select multiple). */
    var selecting by mutableStateOf(false)
        private set
    private var picked by mutableStateOf<Map<String, Item>>(emptyMap())
    val selectedCount get() = picked.size
    val selectedItems: List<Item> get() = picked.values.toList()

    fun isSelected(item: Item) = selecting && item.id in picked

    fun startSelecting(item: Item) {
        picked = mapOf(item.id to item)
        selecting = true
    }

    fun toggleSelected(item: Item) {
        picked = if (item.id in picked) picked - item.id else picked + (item.id to item)
    }

    fun stopSelecting() {
        selecting = false
        picked = emptyMap()
    }

    /** OK on an item: ticks or unticks it while selecting, else [action]. */
    fun pick(item: Item, action: () -> Unit) {
        if (selecting) toggleSelected(item) else action()
    }

    private fun count(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

    fun favoriteSelected(on: Boolean) {
        val list = selectedItems.filter { (it.id in favorites) != on }
        stopSelecting()
        viewModelScope.launch {
            list.forEach { repo.setFavorite(it.id, on) }
            favorites = if (on) favorites + list.map { it.id } else favorites - list.map { it.id }.toSet()
            if (section == Section.Favorites) setItems(repo.favorites())
            message = if (on) "Added ${count(list.size, "item")} to favorites" else "Removed ${count(list.size, "item")} from favorites"
        }
    }

    fun markSelectedWatched(watched: Boolean) {
        val list = selectedItems.filter { it.kind == "movie" || it.isEpisode }
        stopSelecting()
        setWatched(list, watched)
        message = "Marked ${count(list.size, "item")} as ${if (watched) "watched" else "not watched"}"
    }

    fun removeSelectedFromHistory() {
        val list = selectedItems
        stopSelecting()
        viewModelScope.launch {
            list.forEach { repo.removeFromHistory(it.id) }
            if (section == Section.Recent) setItems(byPageKind(repo.recent()))
            message = "Removed ${count(list.size, "item")} from Recent"
        }
    }

    fun watchFromOptions(item: Item) {
        if (searchOpen) addSearchHistory(query)
        val list = (if (searchOpen) shownSearchResults else items).filter { it.isLive }
        watchChannel(item, list.ifEmpty { listOf(item) })
    }

    fun hideCategory(name: String) {
        setCategoriesHidden(hide = listOf(name))
        message = "Hidden $name. $UNDO_HINT"
    }

    /**
     * Hide and show categories of the page at once. The focus stays in the category list: when the
     * open category goes, the next one still shown opens (else the one before). The rows go only
     * once the focus has left them; a focused row that disappears drops the focus to the menu.
     * (Before, hiding cancelled its own list refresh, so the category stayed until the next one.)
     */
    fun setCategoriesHidden(hide: Collection<String> = emptyList(), show: Collection<String> = emptyList()) {
        val src = source ?: return
        val key = AppSettings.hiddenKey(src.id, kindKey ?: return)
        if (hide.isEmpty() && show.isEmpty()) return
        changeHidden(mapOf(key to hide.toSet()), mapOf(key to show.toSet()))
        categoriesChanged(hide.toSet())
    }

    /** Hide and show categories ("source:kind" → names) and remember what really changed, for Undo. */
    private fun changeHidden(
        hide: Map<String, Set<String>> = emptyMap(),
        show: Map<String, Set<String>> = emptyMap(),
        rules: Map<String, KeepRule> = emptyMap(),
    ) = changeSettings {
        val hid = hide.mapValues { (k, v) -> v - hiddenCategories[k].orEmpty() }.filterValues { it.isNotEmpty() }
        val shown = show.mapValues { (k, v) -> v intersect hiddenCategories[k].orEmpty() }.filterValues { it.isNotEmpty() }
        if (hid.isNotEmpty() || shown.isNotEmpty()) hideUndo = HideUndo(hid, shown, keepRules.toMap())
        hid.forEach { (k, v) -> hiddenCategories.getOrPut(k) { mutableSetOf() } += v }
        shown.forEach { (k, v) -> hiddenCategories[k]?.removeAll(v) }
        keepRules += rules
    }

    /** Take back the last hide or show, in every section it changed. */
    fun undoHide() {
        val undo = settings.hideUndo ?: return
        changeSettings {
            undo.hid.forEach { (k, v) -> hiddenCategories[k]?.removeAll(v) }
            undo.shown.forEach { (k, v) -> hiddenCategories.getOrPut(k) { mutableSetOf() } += v }
            keepRules.clear()
            keepRules += undo.rules
            hideUndo = null
        }
        val back = undo.hid.values.sumOf { it.size }
        val away = undo.shown.values.sumOf { it.size }
        message = "Undone: " + listOfNotNull(
            if (back > 0) "${categoryCount(back)} back" else null,
            if (away > 0) "${categoryCount(away)} hidden again" else null,
        ).joinToString(", ") + "."
        val key = AppSettings.hiddenKey(source?.id ?: return, kindKey ?: return)
        if (key in undo.hid || key in undo.shown) categoriesChanged(undo.shown[key].orEmpty())
    }

    private fun categoryCount(n: Int, what: String = "") = if (n == 1) "1 ${what}category" else "$n ${what}categories"

    /** The category column after [gone] were hidden (see [setCategoriesHidden]) or others came back. */
    private fun categoriesChanged(gone: Set<String>) {
        val src = source ?: return
        val sec = section
        if (sec.kind == null) return
        val cats = categories
        val here = cats.indexOfFirst { if (it.isAll) group == null else it.name == group }.coerceAtLeast(0)
        val stay = cats.filter { it.isAll || it.name !in gone }
        if (group != null && group in gone) {
            val next = cats.drop(here).firstOrNull { it.isAll || it.name !in gone } ?: stay.lastOrNull()
            next?.let { selectCategory(it) }
        }
        focusCategories = true
        categoriesJob?.cancel()
        categoriesJob = viewModelScope.launch {
            withTimeoutOrNull(1500) { snapshotFlow { focusCategories }.first { !it } }
            if (section != sec || source?.id != src.id) return@launch
            categories = stay
            // Then the counts ("All" drops what was hidden) and the categories shown again.
            categories = buildCategories(src, sec)
            // "All …" lists what is hidden now, not what was when it was opened.
            if (group == null && pendingCategory == null) {
                itemsJob?.cancel()
                itemsJob = viewModelScope.launch { loadGroup(null) }
            }
        }
    }

    private var categoriesJob: kotlinx.coroutines.Job? = null

    /** Every category of the page, hidden ones too (Show and hide categories). */
    suspend fun allCategoriesHere(): List<Group> {
        val src = source ?: return emptyList()
        val kind = section.kind ?: return emptyList()
        return sortCategories(repo.groups(src.id, kind, groupField), kind)
    }

    fun isCategoryHidden(name: String): Boolean {
        val src = source ?: return false
        val key = kindKey ?: return false
        return settings.isHidden(src.id, key, name)
    }

    /** Hold OK › Show and hide categories: the dialog with every category of the page. */
    var editingCategories by mutableStateOf(false)

    /** The dialog's Hide N / Show N. */
    fun applyCategoryChoice(hide: Collection<String>, show: Collection<String>) {
        editingCategories = false
        setCategoriesHidden(hide, show)
        message = when {
            hide.isNotEmpty() && show.isNotEmpty() -> "Hid ${categoryCount(hide.size)}, showing ${categoryCount(show.size)} again."
            hide.isNotEmpty() -> "Hid ${categoryCount(hide.size)}. $UNDO_HINT"
            else -> "Showing ${categoryCount(show.size)} again."
        }
    }

    /** The group of a category in the list now (its "US|"), or null when it is alone or has none. */
    fun shownGroupOf(name: String): CategoryGroup? =
        CategoryGroups.rows(categories.filter { !it.isAll }.map { Group(it.name, it.count) })
            .firstOrNull { g -> g.key != CategoryGroups.OTHER && g.categories.size > 1 && g.categories.any { it.name == name } }

    // ------------------------------------------------------------ keep only

    /** The Keep only dialog is open. */
    var keepingOnly by mutableStateOf(false)

    /** One section in the Keep only dialog, with the language and the group of each category. */
    class KeepSection(val section: Section, val key: String, val byLanguage: Map<String, String>, val byGroup: Map<String, String>) {
        fun keys(language: Boolean) = if (language) byLanguage else byGroup
    }

    /** Live TV, Movies and Series of the current playlist (those it has). */
    suspend fun keepSections(): List<KeepSection> {
        val src = source ?: return emptyList()
        return Section.entries.mapNotNull { s ->
            val kind = s.kind ?: return@mapNotNull null
            val country = s == Section.Live && liveGroupBy == "country"
            val names = repo.groups(src.id, kind, if (country) FreeTv.COUNTRY_FIELD else null).map { it.name }
            if (names.isEmpty()) return@mapNotNull null
            withContext(Dispatchers.Default) {
                KeepSection(
                    s, AppSettings.hiddenKey(src.id, if (country) "live:country" else kind),
                    CategoryGroups.keys(names, byLanguage = true), CategoryGroups.keys(names, byLanguage = false),
                )
            }
        }
    }

    /** What Keep only would still hide in a section: categories outside [keep] that show now. */
    fun keepOnlyHides(s: KeepSection, byLanguage: Boolean, keep: Set<String>): Set<String> {
        val hidden = settings.hiddenCategories[s.key].orEmpty()
        return s.keys(byLanguage).filter { (name, key) -> key !in keep && name !in hidden }.keys
    }

    /** Hide everything outside [keep] in [sections]. What was hidden before stays hidden. */
    fun keepOnly(sections: List<KeepSection>, byLanguage: Boolean, keep: Set<String>) {
        keepingOnly = false
        if (keep.isEmpty()) return
        val hide = sections.associate { it.key to keepOnlyHides(it, byLanguage, keep) }
        changeHidden(hide, rules = sections.associate { it.key to KeepRule(byLanguage, it.keys(byLanguage).values.toSet() - keep) })
        val hid = sections.filter { hide.getValue(it.key).isNotEmpty() }
        message = if (hid.isEmpty()) "Nothing more to hide."
        else "Hid ${hid.joinToString(", ") { "${hide.getValue(it.key).size} in ${it.section.label}" }}. $UNDO_HINT"
        val here = AppSettings.hiddenKey(source?.id ?: return, kindKey ?: return)
        hide[here]?.takeIf { it.isNotEmpty() }?.let { categoriesChanged(it) }
    }

    /** Runs [refresh], then hides the categories it added to groups Keep only hid; how many. */
    private suspend fun hidingNewCategories(source: Int, refresh: suspend () -> Unit): Int {
        val rules = if (settings.keepRulesHideNew) settings.keepRules.filterKeys { it.startsWith("$source:") } else emptyMap()
        suspend fun names(key: String): Set<String> {
            val kind = key.substringAfter(':')
            return repo.groups(source, kind.substringBefore(':'), if (kind == "live:country") FreeTv.COUNTRY_FIELD else null).map { it.name }.toSet()
        }
        val before = rules.mapValues { names(it.key) }
        refresh()
        val new = rules.mapValues { (key, rule) ->
            val after = names(key)
            val hidden = settings.hiddenCategories[key].orEmpty().toSet()
            withContext(Dispatchers.Default) { CategoryGroups.newToHide(before.getValue(key), after, hidden, rule) }
        }.filterValues { it.isNotEmpty() }
        // Not a hide of the user's: Undo keeps taking back the last one of those.
        if (new.isNotEmpty()) changeSettings { new.forEach { (k, v) -> hiddenCategories.getOrPut(k) { mutableSetOf() } += v } }
        return new.values.sumOf { it.size }
    }

    fun categoryIsLockedSetting(name: String): Boolean {
        val s = source ?: return false
        val kind = section.kind ?: return false
        return categoryLockSetting(s.id, kind, name) != null
    }

    fun toggleCategoryLock(name: String) {
        val s = source ?: return
        val kind = section.kind ?: return
        val lock = !categoryIsLockedSetting(name)
        withPin("Enter the PIN to ${if (lock) "lock" else "unlock"} “$name”") {
            setCategoryLock(s.id, Parental.kindKey(kind), name, lock)
        }
    }

    /** Re-read progress after playing or marking (the page shows resume points and watched marks). */
    private suspend fun reloadDetailsProgress() {
        val d = details ?: return
        val fresh = repo.item(d.id)
        val eps = if (d.isSeries) repo.episodes(d) else episodes
        if (details?.id != d.id) return
        if (fresh != null) details = fresh
        episodes = eps
    }

    fun toggleFavorite(item: Item) {
        viewModelScope.launch {
            val on = item.id !in favorites
            repo.setFavorite(item.id, on)
            favorites = if (on) favorites + item.id else favorites - item.id
            if (section == Section.Favorites) setItems(repo.favorites())
            message = if (on) "Added ${item.name} to favorites" else "Removed ${item.name} from favorites"
        }
    }

    fun isFavorite(item: Item) = item.id in favorites

    // ------------------------------------------------------------- player

    fun zap(delta: Int) {
        val prev = playback.current
        saveProgress(prev)
        playback.zap(delta) { itemLocked(it) }?.let { next ->
            focused = next
            viewModelScope.launch {
                repo.recordPlay(next.id)
                fetchNowNext(listOf(next))
            }
        }
    }

    /** Back from full screen: live keeps playing in the preview; films and episodes stop. */
    fun closePlayer() {
        val cur = playback.current
        screen = Screen.Main
        val pos = playback.positionMs
        val dur = playback.durationMs
        if (cur != null && !cur.isLive) playback.stop()
        viewModelScope.launch {
            if (cur != null && !cur.isLive && !cur.isCatchup && dur > 0) repo.setProgress(cur.id, pos, dur)
            repo.persist()
            reloadDetailsProgress()
            if (isVod) loadContinue()
            if (section == Section.Home) loadHome()
        }
    }

    /** The episode after the playing one (the player's list is the whole series, in order), or null. */
    val nextEpisode: Item?
        get() = playback.current?.takeIf { it.isEpisode }?.let { playback.playlist.getOrNull(playback.index + 1) }

    /** Up next / Next episode: keep the finished one's progress, then play the next from its resume point. */
    fun playNextEpisode() {
        val cur = playback.current ?: return
        val next = nextEpisode ?: return
        val pos = playback.positionMs
        val dur = playback.durationMs
        val list = playback.playlist
        viewModelScope.launch {
            if (dur > 0) repo.setProgress(cur.id, pos, dur)
            val resume = if (settings.resumePlayback) repo.resumePositionMs(next.id) else 0L
            season = next.season
            playback.play(next, list, resume)
            repo.recordPlay(next.id)
            reloadDetailsProgress()
        }
    }

    fun saveProgress(item: Item? = playback.current) {
        if (item == null || item.isLive || item.isCatchup) return
        val pos = playback.positionMs
        val dur = playback.durationMs
        if (dur <= 0) return
        viewModelScope.launch { repo.setProgress(item.id, pos, dur) }
    }

    /** False between onStop and onStart (the stream is suspended, not stopped, meanwhile). */
    private var appVisible = true

    /** Whether a page that shows the shared player is open: full screen, or Live TV's preview. */
    private val playerShown: Boolean
        get() = screen == Screen.Player || (screen == Screen.Main && section == Section.Live && !guideOpen)

    /** Stop the stream nobody sees; films and episodes keep their resume position. */
    private fun stopHiddenPlayer() {
        if (playback.current == null) return
        saveProgress()
        playback.stop()
    }

    /**
     * The app went to the background (Home button, another app, screen saver): stop the stream
     * and let go of the connection, but keep what was playing so [onAppShown] can start it again.
     */
    fun onAppHidden() {
        appVisible = false
        saveProgress()
        playback.suspend()
        viewModelScope.launch { repo.persist() }
    }

    /** Back in front: restart what was on screen (live at the live edge, films where they were). */
    fun onAppShown() {
        if (appVisible) return
        appVisible = true
        if (playerShown) playback.resume() else playback.stop()
    }

    // -------------------------------------------- 0.9.0: Windows parity settings

    /** Settings › Categories › Order (per kind); countries default to A–Z, "Undefined" last. */
    private fun sortCategories(groups: List<Group>, kind: String): List<Group> {
        val byCountry = groupField != null
        val order = settings.categorySort[kind] ?: if (byCountry) "name_asc" else "provider"
        val sorted = when (order) {
            "name_asc" -> groups.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            "name_desc" -> groups.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name })
            else -> groups
        }
        return if (byCountry) sorted.sortedBy { if (it.name == "Undefined") 1 else 0 } else sorted
    }

    fun setCategoryOrder(kind: String, order: String) {
        changeSettings { categorySort[kind.substringBefore(':')] = order }
        reloadSection()
    }

    suspend fun testConnection(s: Source): String = try {
        repo.testConnection(s)
    } catch (e: Exception) {
        explain(e)
    }

    fun setSourceUserAgent(s: Source, ua: String) = changeSettings {
        if (ua.isBlank()) sourceUserAgent.remove(s.id) else sourceUserAgent[s.id] = ua.trim()
    }

    fun addExtraEpg(url: String) {
        val u = url.trim()
        if (u.isEmpty() || u in settings.extraEpgUrls) return
        changeSettings { extraEpgUrls += u }
        refreshExtraGuides()
    }

    fun removeExtraEpg(url: String) {
        changeSettings { extraEpgUrls -= url }
        refreshExtraGuides()
    }

    fun refreshExtraGuides() = task("Downloading extra guides…") {
        val n = repo.refreshExtraEpg(settings.extraEpgUrls.toList())
        refreshNowNext()
        message = if (settings.extraEpgUrls.isEmpty()) "Extra guides removed." else "$n of ${settings.extraEpgUrls.size} extra guides loaded."
    }

    /** Settings › Guide › Time offset: guide times move at once. */
    fun setEpgOffset(minutes: Int) {
        changeSettings { epgOffsetMinutes = minutes }
        nowNext.clear()
        viewModelScope.launch {
            refreshNowNext()
            if (guideOpen) moveGuideTo(guideFrom)
        }
    }

    // ------------------------------------------------------- home, filters

    /** Rows of the Home page (Windows dashboard). */
    var home by mutableStateOf(HomeData())
        private set

    private suspend fun loadHome() {
        val src = source
        val cont = repo.continueWatching(20).filter { !it.isLive && it.durationSec > 0 && !it.isWatched }
        val favs = repo.favorites()
        val recentLive = repo.recent("live", 30)
        val addedMovies = if (src != null && settings.dashRecentlyAdded) {
            repo.query(src.id, "movie", null, settings.hidden(src.id, "movie"), "added_desc", 0, 20).items
        } else {
            emptyList()
        }
        val addedSeries = if (src != null && settings.dashRecentlyAdded) {
            repo.query(src.id, "series", null, settings.hidden(src.id, "series"), "added_desc", 0, 20).items
        } else {
            emptyList()
        }
        val ok = { it: Item -> !itemLocked(it) }
        home = HomeData(
            continueWatching = cont.filter(ok),
            favoriteLive = favs.filter { it.isLive && ok(it) },
            recentLive = recentLive.filter(ok),
            favoriteVod = favs.filter { (it.kind == "movie" || it.isSeries) && ok(it) },
            addedMovies = addedMovies.filter(ok),
            addedSeries = addedSeries.filter(ok),
            loaded = true,
        )
        fetchNowNext(home.favoriteLive + home.recentLive)
    }

    /** Favorites / Recent: "live", "vod" (films, series, episodes) or null for everything. */
    var pageKind by mutableStateOf<String?>(null)
        private set

    fun changePageKind(kind: String?) {
        pageKind = kind
        reloadSection()
    }

    private fun byPageKind(list: List<Item>): List<Item> = when (pageKind) {
        "live" -> list.filter { it.isLive }
        "vod" -> list.filter { !it.isLive }
        else -> list
    }

    /** Search across the kinds and playlists chosen with the filter chips, grouped by kind. */
    private suspend fun searchHits(q: String): List<Item> {
        if (q.isBlank()) return emptyList()
        val kinds = buildList {
            if (settings.searchLive) add("live")
            if (settings.searchMovies) add("movie")
            if (settings.searchSeries) add("series")
        }
        val src = source
        return kinds.flatMap { repo.search(q, it) }
            .filter { settings.searchAllSources || src == null || it.sourceId == src.id }
            .filterNot { itemLocked(it) }
    }

    fun changeSearchFilter(block: AppSettings.() -> Unit) {
        changeSettings(block)
        search(query)
    }

    /** Watch a channel full screen; Up/Down zap through [list] (a Home row, for example). */
    fun watchChannel(channel: Item, list: List<Item>) {
        if (itemLocked(channel)) {
            withPin("Enter the PIN to watch “${channel.name}”") { watchChannel(channel, list) }
            return
        }
        viewModelScope.launch {
            focused = channel
            playback.play(channel, list.filter { it.isLive })
            repo.recordPlay(channel.id)
            screen = Screen.Player
        }
    }

    /** Details page of the series an episode belongs to. */
    fun openSeriesOf(episode: Item) {
        viewModelScope.launch {
            val series = episode.seriesId?.let { repo.item(it) }
            if (series != null) showDetails(series) else message = "The series of this episode is no longer in the playlist."
        }
    }

    /** Recent: an entry leaves the history (hold OK for the menu). */
    fun removeFromHistory(item: Item) {
        viewModelScope.launch {
            repo.removeFromHistory(item.id)
            if (section == Section.Recent) setItems(byPageKind(repo.recent()))
            message = "Removed ${item.name} from Recent"
        }
    }

    fun clearHistoryHere() = task("Clearing history…") {
        repo.clearHistory()
        if (section == Section.Recent) setItems(emptyList())
        message = "Recent is empty. Favorites and resume positions are kept."
    }

    // ----------------------------------------------------- online subtitles

    /** OpenSubtitles search needs an API key (Settings › Online services). */
    val subtitleSearchAvailable: Boolean get() = settings.osApiKey.isNotBlank()

    /** Results of the subtitle search; null while the search dialog is closed. */
    var subtitleResults by mutableStateOf<List<SubtitleHit>?>(null)
        private set
    var subtitleSearching by mutableStateOf(false)
        private set
    var subtitleError by mutableStateOf<String?>(null)
        private set
    var subtitleQuery by mutableStateOf("")
        private set

    /** Open the search for the playing film or episode, with its title as the query. */
    fun openSubtitleSearch() {
        val item = playback.current ?: return
        val title = if (item.isEpisode) details?.name ?: item.name else item.name
        searchSubtitles(Ratings.cleanTitle(title))
    }

    fun searchSubtitles(query: String) {
        val item = playback.current ?: return
        subtitleQuery = query
        subtitleResults = emptyList()
        subtitleError = null
        subtitleSearching = true
        viewModelScope.launch {
            try {
                val season = if (item.isEpisode) item.season?.toIntOrNull() else null
                val episode = if (item.isEpisode) item.episode?.toIntOrNull() else null
                subtitleResults = repo.searchSubtitles(query, season, episode)
                    .sortedByDescending { it.downloads }
                    .take(60)
            } catch (e: Exception) {
                subtitleError = explain(e)
            } finally {
                subtitleSearching = false
            }
        }
    }

    fun closeSubtitleSearch() {
        subtitleResults = null
        subtitleError = null
    }

    fun useSubtitle(hit: SubtitleHit) {
        closeSubtitleSearch()
        task("Downloading the subtitle…") {
            val (sub, remaining) = repo.downloadSubtitle(hit)
            playback.addSubtitle(sub)
            message = "Subtitle added · $remaining downloads left today"
        }
    }

    /** The OpenSubtitles login password (kept encrypted, never in settings.json). */
    var openSubtitlesPassword: String
        get() = repo.openSubtitlesPassword
        set(value) {
            repo.openSubtitlesPassword = value
            settingsVersion++
        }

    // ------------------------------------------------------------ TV guide

    /** The channels × time grid is showing in Live TV. */
    var guideOpen by mutableStateOf(false)
        private set
    /** Start of the visible window (Unix seconds, on a half hour). */
    var guideFrom by mutableLongStateOf(0L)
        private set
    val guideTo: Long get() = guideFrom + GUIDE_SPAN_MIN * 60L
    var guideData by mutableStateOf<Map<String, List<Programme>>>(emptyMap())
        private set
    private var guideJob: Job? = null

    /**
     * The channel the guide opens at: the one playing when it was opened, else the focused one.
     * (The guide has no preview, so the stream stops as it opens.)
     */
    var guideStartId by mutableStateOf<String?>(null)
        private set

    fun openGuide() {
        guideStartId = playback.current?.takeIf { it.isLive }?.id ?: focused?.id
        if (section != Section.Live) selectSection(Section.Live)
        guideOpen = true
        guideNow()
    }

    fun closeGuide() {
        guideOpen = false
        guideJob?.cancel()
    }

    /** Back to "now": the window starts half an hour before the current half hour. */
    fun guideNow() {
        val now = System.currentTimeMillis() / 1000
        moveGuideTo(now - now % 1800 - 1800)
    }

    /** Move the window by [minutes]; never before the archive (or a day back) nor past two days ahead. */
    fun shiftGuide(minutes: Int) {
        val now = System.currentTimeMillis() / 1000
        val archive = items.maxOfOrNull { it.archiveDays }?.coerceAtLeast(1) ?: 1
        val earliest = now - now % 1800 - archive * 86_400L
        val latest = now + 2 * 86_400L
        moveGuideTo((guideFrom + minutes * 60L).coerceIn(earliest, latest))
    }

    private fun moveGuideTo(from: Long) {
        guideFrom = from
        guideJob?.cancel()
        guideJob = viewModelScope.launch {
            guideData = repo.guide(items.filter { it.isLive }.map { it.id }, guideFrom, guideTo)
        }
    }

    /** Whether a past programme can be played from the provider's archive (Xtream catch-up). */
    fun canCatchup(channel: Item, p: Programme): Boolean = source?.isXtream == true && repo.canCatchup(channel, p)

    /** OK on a guide cell: live now plays the channel, a recorded past programme plays as catch-up. */
    fun openFromGuide(channel: Item, p: Programme?) {
        if (itemLocked(channel)) {
            withPin("Enter the PIN to watch “${channel.name}”") { openFromGuide(channel, p) }
            return
        }
        val now = System.currentTimeMillis() / 1000
        when {
            p == null || (p.start <= now && now < p.stop) -> viewModelScope.launch {
                focused = channel
                playback.play(channel, items.filter { it.isLive })
                repo.recordPlay(channel.id)
                screen = Screen.Player
            }
            p.stop <= now && canCatchup(channel, p) -> playCatchup(channel, p)
            p.stop <= now -> message = "${channel.name} keeps no recording of “${p.title}”."
            else -> message = "“${p.title}” starts ${dayLabel(p.start).lowercase()} at ${hhmm(p.start)}."
        }
    }

    fun playCatchup(channel: Item, p: Programme) = task("Opening the recording…") {
        val rec = repo.catchup(channel, p) ?: throw IllegalStateException("No recording of “${p.title}” is available.")
        playback.play(rec, listOf(rec))
        screen = Screen.Player
    }

    fun enterFullScreen() {
        if (playback.current != null) screen = Screen.Player
    }

    // ------------------------------------------------- 1.1.1: parental controls

    /** The PIN dialog the screen shows; [onOk] runs once the right PIN is entered. */
    class PinRequest(val title: String, val onOk: () -> Unit)

    var pinRequest by mutableStateOf<PinRequest?>(null)
        private set

    /** The PIN was entered in this session (until the app closes or 10 idle minutes pass). */
    var unlocked by mutableStateOf(false)
        private set
    private var relockJob: Job? = null
    private var wrongPins = 0
    private var pinWaitUntil = 0L

    /** Rows of the current list already read from the engine (locked items are left out of [items]). */
    private var loadedRows = 0

    val parentalActive: Boolean get() = settings.parentalOn && settings.parentalPinHash.isNotEmpty()

    /** Run [action] now, or once the PIN is entered when parental controls are on and locked. */
    fun withPin(title: String, action: () -> Unit) {
        if (!parentalActive || unlocked) {
            if (unlocked) touchUnlock()
            action()
        } else {
            pinRequest = PinRequest(title, action)
        }
    }

    /** Ask for the PIN even while unlocked (turning parental controls off, changing the PIN). */
    fun requirePin(title: String, action: () -> Unit) {
        pinRequest = PinRequest(title, action)
    }

    fun cancelPin() {
        pinRequest = null
    }

    sealed interface PinCheck {
        data object Ok : PinCheck
        data class Wrong(val triesLeft: Int) : PinCheck
        data class Wait(val seconds: Int) : PinCheck
    }

    /** Check a PIN typed in the dialog; the right one unlocks the session and runs the request. */
    fun checkPin(pin: String): PinCheck {
        val now = System.currentTimeMillis()
        if (now < pinWaitUntil) return PinCheck.Wait(((pinWaitUntil - now + 999) / 1000).toInt())
        if (Parental.hash(settings.parentalPinSalt, pin) != settings.parentalPinHash) {
            wrongPins++
            if (wrongPins >= Parental.MAX_TRIES) {
                wrongPins = 0
                pinWaitUntil = now + Parental.WAIT_MS
                return PinCheck.Wait((Parental.WAIT_MS / 1000).toInt())
            }
            return PinCheck.Wrong(Parental.MAX_TRIES - wrongPins)
        }
        wrongPins = 0
        unlocked = true
        touchUnlock()
        val req = pinRequest
        pinRequest = null
        req?.onOk?.invoke()
        return PinCheck.Ok
    }

    /** Seconds to wait before the next try (after five wrong PINs), or 0. */
    fun pinWaitSeconds(): Int = ((pinWaitUntil - System.currentTimeMillis() + 999) / 1000).toInt().coerceAtLeast(0)

    private fun touchUnlock() {
        relockJob?.cancel()
        relockJob = viewModelScope.launch {
            delay(Parental.UNLOCK_MS)
            lockNow()
        }
    }

    /** Lock again (the open lock in the rail, or 10 idle minutes); lists drop locked items again. */
    fun lockNow() {
        relockJob?.cancel()
        if (!unlocked) return
        unlocked = false
        if (playback.current?.let { itemLocked(it) } == true) {
            if (screen == Screen.Player) closePlayer()
            playback.stop()
        }
        if (section == Section.Settings && settings.parentalLockSettings && parentalActive) selectSection(Section.Home)
        else reloadSection()
    }

    /** Why a category is locked ("Locked" or "Adult"), whether or not the session is unlocked. */
    fun categoryLockReason(sourceId: Int, kind: String, name: String): String? =
        if (parentalActive) categoryLockSetting(sourceId, kind, name) else null

    /** The lock set up for a category ("Locked", "Adult" or null), even while parental controls are off. */
    fun categoryLockSetting(sourceId: Int, kind: String, name: String): String? {
        val key = AppSettings.hiddenKey(sourceId, Parental.kindKey(kind))
        if (settings.lockedCategories[key]?.contains(name) == true) return "Locked"
        if (settings.parentalAutoAdult && Parental.looksAdult(name) && settings.unlockedCategories[key]?.contains(name) != true) return "Adult"
        return null
    }

    /** A category of the current list that needs the PIN now. */
    fun isCategoryLocked(name: String): Boolean {
        val src = source ?: return false
        val kind = section.kind ?: return false
        return !unlocked && categoryLockReason(src.id, kind, name) != null
    }

    private fun lockedCategoryNames(): Set<String> =
        if (unlocked || !parentalActive) emptySet() else categories.filter { !it.isAll && isCategoryLocked(it.name) }.map { it.name }.toSet()

    /** An item that needs the PIN now: its category is locked, or its name looks adult. */
    fun itemLocked(item: Item): Boolean {
        if (!parentalActive || unlocked) return false
        if (categoryLockReason(item.sourceId, item.kind, item.group) != null) return true
        if (!settings.parentalAutoAdult || !Parental.looksAdult(item.name)) return false
        // An adult-looking channel in a category the user unlocked follows its category.
        val key = AppSettings.hiddenKey(item.sourceId, Parental.kindKey(item.kind))
        return settings.unlockedCategories[key]?.contains(item.group) != true
    }

    /** Lock or unlock a category in Settings › Parental controls › Locked categories. */
    fun setCategoryLock(sourceId: Int, kind: String, name: String, locked: Boolean) {
        changeSettings {
            val key = AppSettings.hiddenKey(sourceId, kind)
            val lockedSet = lockedCategories.getOrPut(key) { mutableSetOf() }
            val unlockedSet = unlockedCategories.getOrPut(key) { mutableSetOf() }
            if (locked) {
                lockedSet += name
                unlockedSet -= name
            } else {
                lockedSet -= name
                // An adult-looking category stays open only with an explicit unlock.
                if (Parental.looksAdult(name)) unlockedSet += name
            }
        }
        if (sourceId == source?.id) reloadSection()
    }

    fun setPin(pin: String) {
        changeSettings {
            parentalPinSalt = Parental.newSalt()
            parentalPinHash = Parental.hash(parentalPinSalt, pin)
        }
    }

    fun setParentalOn(on: Boolean) {
        changeSettings { parentalOn = on }
        if (on) {
            unlocked = true // the PIN was just entered: this session stays open
            touchUnlock()
        } else {
            relockJob?.cancel()
            unlocked = false
        }
        reloadSection()
    }

    /** Forgotten PIN: remove the PIN and every lock (after the user typed RESET). */
    fun resetParental() {
        android.util.Log.i(Repository.TAG, "parental controls reset: PIN and locks removed")
        changeSettings {
            parentalOn = false
            parentalPinHash = ""
            parentalPinSalt = ""
            parentalAutoAdult = true
            parentalLockSettings = false
            parentalMaxAge = 0
            lockedCategories.clear()
            unlockedCategories.clear()
        }
        relockJob?.cancel()
        unlocked = false
        reloadSection()
        message = "Parental controls were reset."
    }


    private companion object {
        const val PAGE = 200
        /** How long the focus rests on a category before its contents load. */
        const val CATEGORY_SETTLE_MS = 250L
        const val GUIDE_SPAN_MIN = 150
    }
}
