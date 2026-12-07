package com.nx.optimizer.presentation.viewmodels

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nx.optimizer.NXOptimizerApp
import com.nx.optimizer.data.local.GameEntity
import com.nx.optimizer.data.local.GamingSessionEntity
import com.nx.optimizer.domain.SessionAnalytics
import com.nx.optimizer.domain.usecases.ManageGamesUseCase
import com.nx.optimizer.platform.AppUsageInfo
import com.nx.optimizer.platform.ForegroundAppsResult
import com.nx.optimizer.platform.UsageStatsHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.TimeZone

/**
 * ViewModel for the Game Library ([com.nx.optimizer.presentation.screens.GamesScreen])
 * and the Game Profile Editor
 * ([com.nx.optimizer.presentation.screens.GameProfileEditorScreen]).
 *
 * Extracted from Gaming.kt, mirroring DashboardViewModel / BenchmarkViewModel:
 * an [AndroidViewModel] that owns every piece of non-UI state the library
 * screen used to hold in `remember { }` blocks, exposes repository data as
 * flows, and performs every write through [ManageGamesUseCase] inside
 * [viewModelScope]. Behaviour is identical to the pre-refactor screen:
 *
 *  - the saved-games list is the Room `games` table, observed live;
 *  - per-game play totals come from the newest 200 recorded sessions, run
 *    through [SessionAnalytics] exactly as the screen did;
 *  - the launchable-app list is queried once from PackageManager with the
 *    ACTION_MAIN / CATEGORY_LAUNCHER intent, de-duplicated by package and
 *    sorted by label;
 *  - the usage-stats card is backed by one
 *    [UsageStatsHelper.queryForegroundApps] call for the last 7 days plus one
 *    [UsageStatsHelper.currentForegroundPackage] lookup;
 *  - profile and favourite changes go through [ManageGamesUseCase] so the
 *    profile/category validation rules stay in the use-case layer, while the
 *    "Add" action on a usage-detected game still saves a plain Balanced
 *    [GameEntity] directly through the repository, as before.
 *
 * One-shot platform queries (launchable apps, usage stats, foreground
 * package) run once from [init] on Dispatchers.IO — never synchronously on
 * the main thread — which replaces the screen's `remember { }` one-shot
 * semantics with the ViewModel's longer lifetime: rotating or navigating
 * away and back no longer re-queries PackageManager.
 */
class GamesViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as NXOptimizerApp).repository

    /** Use-case that owns every profile / favourite / category write. */
    val manageGames = ManageGamesUseCase(repository.games)

    // ------------------------------------------------------------------
    // Library state: live flows straight from the repositories.
    // ------------------------------------------------------------------

    /** Every saved (profiled) game, ordered by label — the Room games table. */
    val savedGames: Flow<List<GameEntity>> = repository.games.all()

    /**
     * Every recorded gaming session (newest 200), used for the per-game
     * totals, last-played timestamps and profile splits on library rows.
     * The same flow instance the screen collected before the refactor.
     */
    val allSessions: Flow<List<GamingSessionEntity>> = repository.sessions.recent(200)

    // ------------------------------------------------------------------
    // Search state.
    // ------------------------------------------------------------------

    /** Current text of the "Search games" field. */
    var query by mutableStateOf("")
        private set

    /** Updates [query]; called from the search field's onValueChange. */
    fun onQueryChange(value: String) {
        query = value
    }

    /**
     * [launchableAll] filtered by [query] (case-insensitive label match),
     * or the full list when the query is blank — the exact filter the
     * screen applied inline before the refactor.
     */
    val launchable: List<Pair<String, String>>
        get() = if (query.isBlank()) launchableAll
        else launchableAll.filter { it.first.contains(query, ignoreCase = true) }

    // ------------------------------------------------------------------
    // One-shot platform state, loaded once in init.
    // ------------------------------------------------------------------

    /**
     * Launchable apps detected on this device as (label, packageName)
     * pairs, de-duplicated by package and sorted by label. Empty when the
     * PackageManager query fails for any reason (fail closed, as before).
     */
    var launchableAll by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set

    /**
     * Result of the 7-day foreground-usage query, or null until it has run.
     * `hasAccess == false` is a real, displayable state (the screen shows
     * the "grant usage access" prompt for it), not an error.
     */
    var usage by mutableStateOf<ForegroundAppsResult?>(null)
        private set

    /** Package of the app most recently brought to the foreground, if any. */
    var currentForegroundPackage by mutableStateOf<String?>(null)
        private set

    init {
        // Loaded ASYNCHRONOUSLY off the main thread: these are PackageManager /
        // UsageStats binder queries whose latency is unbounded on slow devices
        // (cold PackageManager caches on low-end emulators took >90s in CI,
        // freezing the Game Library's first composition because ViewModels are
        // constructed during composition on the main thread). The screen
        // renders its loading/empty states first; the state properties below
        // fill in when the queries return. Same one-shot semantics as before.
        val context: Context = getApplication()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            launchableAll = loadLaunchableApps(context)
            usage = UsageStatsHelper.queryForegroundApps(context, 7)
            currentForegroundPackage = UsageStatsHelper.currentForegroundPackage(context)
        }
    }

    /**
     * The ACTION_MAIN / CATEGORY_LAUNCHER query the screen used to run in a
     * `remember { }` block. Any exception yields an empty library list
     * rather than crashing the screen.
     */
    private fun loadLaunchableApps(context: Context): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try {
            context.packageManager.queryIntentActivities(intent, 0)
                .map { it.loadLabel(context.packageManager).toString() to it.activityInfo.packageName }
                .distinctBy { it.second }
                .sortedBy { it.first }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ------------------------------------------------------------------
    // Derived session analytics (pure functions over the sessions flow).
    //
    // The screen previously computed these with remember(allSessions) { };
    // they live here now so the composable only renders the results. Each
    // function is deterministic over its input list and allocates no state.
    // ------------------------------------------------------------------

    /** Full [SessionAnalytics] bundle for [sessions] in the device timezone. */
    fun sessionStats(sessions: List<GamingSessionEntity>): SessionAnalytics.SessionStats =
        SessionAnalytics.analyze(SessionAnalytics.fromEntities(sessions), TimeZone.getDefault())

    /** Per-game totals keyed by package name, for O(1) row lookups. */
    fun totalsByPackage(
        stats: SessionAnalytics.SessionStats
    ): Map<String, SessionAnalytics.GameTotals> = stats.perGame.associateBy { it.packageName }

    /**
     * Most recent session start per package, over completed sessions only
     * (endMs > startMs) — unfinished rows never count as "last played".
     */
    fun lastPlayedByPackage(sessions: List<GamingSessionEntity>): Map<String, Long> =
        sessions.filter { it.endMs > it.startMs }
            .groupBy { it.packageName }
            .mapValues { (_, list) -> list.maxOf { it.startMs } }

    /**
     * How each game's completed sessions split across the three profiles,
     * e.g. "Performance × 3 · Balanced × 1": most-used profile first,
     * ties broken by profile name, exactly as the screen formatted it.
     */
    fun profileSplitByPackage(sessions: List<GamingSessionEntity>): Map<String, String> =
        sessions.filter { it.endMs > it.startMs }
            .groupBy { it.packageName }
            .mapValues { (_, list) ->
                list.groupingBy { it.profile }.eachCount().entries
                    .sortedWith(
                        compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }
                    )
                    .joinToString(" · ") { (profile, count) -> "$profile × $count" }
            }

    // ------------------------------------------------------------------
    // Usage-detection helpers used by the "Detected by usage" card.
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // Launch flow (v1.1.1 correction): the v1.1.0 Launch button fired a bare
    // intent — it never started the floating sidebar, never checked the
    // overlay permission, and silently did nothing when a game had no
    // launch intent. The flow now returns an explicit result the UI renders.
    // ------------------------------------------------------------------

    sealed interface LaunchResult {
        data class Launched(val label: String) : LaunchResult
        data class NeedsOverlay(val label: String) : LaunchResult
        data class NotLaunchable(val label: String) : LaunchResult
        data class Failed(val label: String, val reason: String) : LaunchResult
    }

    var launchStatus by mutableStateOf<String?>(null)
        private set
    var launchNeedsOverlay by mutableStateOf(false)
        private set

    /**
     * Launch [packageName]: verify a launch intent exists, verify the overlay
     * permission (the sidebar is the point of launching from NX), start the
     * FloatingAssistantService, then open the game. Every failure is a typed
     * result with a user-facing status — never a silent no-op.
     */
    fun launchGame(context: Context, packageName: String, label: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            launchStatus = "$label has no launchable entry point on this device — it cannot be opened."
            launchNeedsOverlay = false
            return
        }
        if (!android.provider.Settings.canDrawOverlays(context)) {
            launchStatus = "The gaming sidebar needs the 'Display over other apps' permission before $label can launch with NX. Grant it, then tap Launch again."
            launchNeedsOverlay = true
            return
        }
        try {
            androidx.core.content.ContextCompat.startForegroundService(
                context, Intent(context, com.nx.optimizer.services.overlay.FloatingAssistantService::class.java))
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            launchStatus = "Launched $label with the NX sidebar. Session recording starts when the sidebar detects the game (usage access on)."
            launchNeedsOverlay = false
        } catch (e: Exception) {
            launchStatus = "Could not launch $label: ${e.message}"
            launchNeedsOverlay = false
        }
    }

    fun overlaySettingsIntent(context: Context): Intent =
        Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            android.net.Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Package names of every launchable app, for intersecting with usage. */
    fun launchablePackages(): Set<String> = launchableAll.map { it.second }.toSet()

    /**
     * Usage rows whose package is also launchable — the intersection the
     * screen displayed as the "most-played apps" list (capped by the UI).
     */
    fun usageAppsLaunchable(result: ForegroundAppsResult): List<AppUsageInfo> {
        val pkgs = launchablePackages()
        return result.apps.filter { it.packageName in pkgs }
    }

    /**
     * The same usage result filtered to apps Android itself categorises as
     * games (ApplicationInfo.CATEGORY_GAME) — the system's own
     * classification, never a guess from names or icons. A null result
     * (query not run yet) yields an empty list.
     */
    fun detectedGames(result: ForegroundAppsResult?): List<AppUsageInfo> =
        result?.apps?.filter { isGameCategory(getApplication(), it.packageName) } ?: emptyList()

    /** Total foreground time across [games], for the summary metric row. */
    fun detectedGamesTotalMs(games: List<AppUsageInfo>): Long =
        games.sumOf { it.totalForegroundMs }

    /** How many of [games] are not in [savedGames] yet. */
    fun detectedNotSavedCount(
        games: List<AppUsageInfo>,
        savedGames: List<GameEntity>
    ): Int = games.count { dg -> savedGames.none { it.packageName == dg.packageName } }

    /** The saved row for a usage-detected package, or null when unsaved. */
    fun savedGameFor(
        savedGames: List<GameEntity>,
        packageName: String
    ): GameEntity? = savedGames.find { it.packageName == packageName }

    /**
     * True when Android's own app-category for [packageName] is "game"
     * (ApplicationInfo.CATEGORY_GAME). Any lookup failure means "not
     * confirmed as a game" — fail closed rather than guessing.
     *
     * (Moved verbatim from Gaming.kt, where it was a file-private helper
     * used only by the library screen's detection card.)
     */
    fun isGameCategory(context: Context, packageName: String): Boolean = try {
        context.packageManager.getApplicationInfo(packageName, 0).category ==
            ApplicationInfo.CATEGORY_GAME
    } catch (e: Exception) {
        false
    }

    // ------------------------------------------------------------------
    // Actions: every write goes through viewModelScope.
    // ------------------------------------------------------------------

    /**
     * Sets [profile] on the saved row for a library entry, creating the row
     * (with the entry's label and the default category) when the game has
     * not been saved yet — the chip-tap behaviour of the library rows.
     */
    fun setProfile(saved: GameEntity?, packageName: String, label: String, profile: String) {
        viewModelScope.launch {
            manageGames.setProfile(saved ?: GameEntity(packageName = packageName, label = label), profile)
        }
    }

    /** Sets [profile] on an already-saved game (profile editor rows). */
    fun setProfile(game: GameEntity, profile: String) {
        viewModelScope.launch { manageGames.setProfile(game, profile) }
    }

    /** Sets [category] on an already-saved game (profile editor rows). */
    fun setCategory(game: GameEntity, category: String) {
        viewModelScope.launch { manageGames.setCategory(game, category) }
    }

    /**
     * Toggles the favourite flag of a library entry. A saved row goes
     * through [ManageGamesUseCase.toggleFavorite]; an unsaved entry is
     * first saved with `favorite = true`, exactly as the screen did.
     */
    fun toggleFavorite(saved: GameEntity?, packageName: String, label: String) {
        viewModelScope.launch {
            if (saved != null) manageGames.toggleFavorite(saved)
            else repository.games.save(
                GameEntity(packageName = packageName, label = label, favorite = true)
            )
        }
    }

    /** Toggles the favourite flag of an already-saved game. */
    fun toggleFavorite(game: GameEntity) {
        viewModelScope.launch { manageGames.toggleFavorite(game) }
    }

    /**
     * Adds a usage-detected game to the library with the defaults the
     * screen used for its "Add" button: category "General", profile
     * "Balanced", saved directly through the repository.
     */
    fun addDetectedGame(usageApp: AppUsageInfo) {
        viewModelScope.launch {
            repository.games.save(
                GameEntity(
                    packageName = usageApp.packageName,
                    label = usageApp.label,
                    category = "General",
                    profile = "Balanced"
                )
            )
        }
    }

    /** Saves an arbitrary (packageName, label) pair with explicit defaults. */
    fun addGame(packageName: String, label: String) {
        viewModelScope.launch {
            repository.games.save(
                GameEntity(
                    packageName = packageName,
                    label = label,
                    category = "General",
                    profile = "Balanced"
                )
            )
        }
    }

    // ------------------------------------------------------------------
    // Session-derived live state.
    //
    // SessionHistorySection / GamingSessionSection keep their own flows
    // (they are separate composables with separate limits); the state
    // below is the library screen's view of the same tables, kept in a
    // StateFlow so a future collector can observe it without re-querying.
    // ------------------------------------------------------------------

    private val _sessionStats =
        MutableStateFlow<SessionAnalytics.SessionStats?>(null)

    /** Latest analytics bundle computed from [allSessions], once collected. */
    val sessionStatsFlow: StateFlow<SessionAnalytics.SessionStats?> = _sessionStats

    /**
     * Starts collecting [allSessions] into [sessionStatsFlow]. Not called
     * from [init]: the library composable collects the flow itself (as it
     * did before the refactor) and passes the list to the pure helpers
     * above, so calling this is opt-in for non-composable consumers.
     */
    fun startSessionStatsCollection() {
        viewModelScope.launch {
            allSessions.collect { sessions -> _sessionStats.value = sessionStats(sessions) }
        }
    }
}
