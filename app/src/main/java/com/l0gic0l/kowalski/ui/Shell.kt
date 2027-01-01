package com.l0gic0l.kowalski.ui

import androidx.activity.compose.BackHandler
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.key
import com.l0gic0l.kowalski.ui.adaptive.splitAt
import com.l0gic0l.kowalski.ui.adaptive.currentFold
import com.l0gic0l.kowalski.ui.settings.SETTINGS_FIRST
import com.l0gic0l.kowalski.ui.settings.SettingsPageScreen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.l0gic0l.kowalski.Backstage
import com.l0gic0l.kowalski.data.Clip
import com.l0gic0l.kowalski.post.Request
import com.l0gic0l.kowalski.ui.post.RequestScreen
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.l0gic0l.kowalski.data.*
import com.l0gic0l.kowalski.ui.AppModel
import com.l0gic0l.kowalski.ui.adaptive.*
import com.l0gic0l.kowalski.ui.components.*
import com.l0gic0l.kowalski.ui.expressive.*
import com.l0gic0l.kowalski.ui.motion.*
import com.l0gic0l.kowalski.ui.theme.*
import androidx.compose.foundation.layout.Arrangement

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.EaseInCubic
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TheaterComedy
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigationevent.NavigationEvent
import com.l0gic0l.kowalski.clip.YouTube
import com.l0gic0l.kowalski.ui.clips.*
import com.l0gic0l.kowalski.ui.dubs.*
import com.l0gic0l.kowalski.ui.effects.PageBackdrop
import com.l0gic0l.kowalski.ui.home.*
import com.l0gic0l.kowalski.ui.settings.SettingsScreen
import com.l0gic0l.kowalski.ui.show.ShowScreen

internal enum class Tab(val label: String, val icon: ImageVector, val chosen: ImageVector, val route: String) {
    STAGE("Stage", Icons.Outlined.TheaterComedy, Icons.Rounded.TheaterComedy, "stage"),
    CLIPS("Clips", Icons.Outlined.ContentCut, Icons.Rounded.ContentCut, "clips"),
    DUBS("Dubs", Icons.Outlined.Movie, Icons.Rounded.Movie, "dubs"),
    SETTINGS("Settings", Icons.Outlined.Settings, Icons.Rounded.Settings, "settings"),
}

/** What the app was opened for: a shared [text] with a link in it, the [code] of a show, or a [file] of the app. */
data class Opening(val text: String? = null, val code: String? = null, val file: android.net.Uri? = null)

/** The whole app. [opening] is what it was opened for, until that has been done. */
@Composable
fun Shell(model: AppModel, opening: MutableState<Opening?>, fold: Fold = rememberFold()) {
    val prefs by model.prefs.collectAsStateWithLifecycle()
    SideEffect { AnimationSpeed.user = prefs.motionSpeed.factor }
    KowalskiTheme(prefs) {
        BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            CompositionLocalProvider(LocalFold provides fold, LocalRoom provides roomFor(maxWidth, maxHeight, fold)) { Frame(model, prefs, opening) }
        }
    }
}

@Composable
private fun Frame(model: AppModel, prefs: UiPrefs, opening: MutableState<Opening?>) {
    val nav = rememberNavController()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    var tab by rememberSaveable { mutableStateOf(Tab.STAGE) }
    Tab.entries.firstOrNull { it.route == route }?.let { if (it != tab) SideEffect { tab = it } }
    val messages = remember { SnackbarHostState() }
    val motion = rememberScreenMotion(prefs.transition)
    val session by model.session.collectAsStateWithLifecycle()
    // The page of Settings that is open.
    var setting by rememberSaveable { mutableStateOf<String?>(null) }
    var profile by rememberSaveable { mutableStateOf(prefs.name.isEmpty()) }
    // A clip can be made while a room waits for it. The show then stands back for as long as that takes.
    var aside by rememberSaveable { mutableStateOf(false) }
    var cutting by rememberSaveable { mutableStateOf(false) }
    fun add() = nav.navigate("add") { launchSingleTop = true }

    fun edit(clip: Clip) = nav.navigate("clip/${clip.id}") { launchSingleTop = true; popUpTo("add") { inclusive = true } }
    fun request(r: Request) = nav.navigate("request/${r.id}") { launchSingleTop = true }
    Notices(model)

    LaunchedEffect(opening.value) {
        val o = opening.value ?: return@LaunchedEffect
        opening.value = null
        o.code?.let { if (model.inTheMiddle) model.tell("Leave this show first") else if (!model.join(it)) model.tell("No show has that code") }
        o.file?.let { if (model.session.value != null) model.tell("Leave this show first") else model.openPack(it, ::add, ::edit, ::request) }
        o.text?.let { t -> val link = YouTube.linkIn(t); if (link == null) model.tell("There is no YouTube link in that") else if (model.session.value != null && !aside) model.tell("Leave this show first") else { model.openLink(link); add() } }
    }
    LaunchedEffect(Unit) { model.told.collect { messages.showSnackbar(it) } }
    LaunchedEffect(session) { if (session == null) aside = false }
    LaunchedEffect(aside) { if (!aside) cutting = false else if (!cutting) add() }
    LaunchedEffect(aside, route) { if (aside) { if (route == "add") cutting = true else if (cutting && route != null) aside = false } }
    Bars()

    val room = LocalRoom.current
    val wide = room == Room.RAIL || room == Room.PAIR || room == Room.BOOK
    val pair = room == Room.PAIR || room == Room.BOOK
    fun go(t: Tab) { if (t == Tab.SETTINGS && t == tab) setting = null; nav.toTab(t.route, t == tab) }
    val drift by animateFloatAsState(if ((route ?: "stage") == "stage") 1f else 0f, tween(220), label = "backdrop")
    val s = session
    Box(Modifier.fillMaxSize()) {
        if (s == null || aside) {
            if (drift > 0) PageBackdrop(prefs.backdrop, Modifier.fillMaxSize().graphicsLayer { alpha = drift })
            Row(Modifier.fillMaxSize()) {
                if (wide) NavigationRail(containerColor = Color.Transparent) {
                    Spacer(Modifier.weight(1f))
                    for (t in Tab.entries) NavigationRailItem(t == tab, { go(t) }, { TabIcon(t, t == tab) }, label = { Text(t.label) })
                    Spacer(Modifier.weight(1f))
                }
                Column(Modifier.weight(1f).then(if (wide) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)) else Modifier)) {
                    Box(Modifier.weight(1f).notesTouch(motion).then(if (wide) Modifier else Modifier.consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)))) {
                        CompositionLocalProvider(LocalReachesBottom provides wide) {
                            Pages(nav, "stage", motion, { 1 - drift }) { gesture ->
                                screen("stage", gesture, motion) { StageScreen(model, onClips = { go(Tab.CLIPS) }, onRequest = ::request, onAdd = ::add, onClip = ::edit) { nav.navigate("dub/${it.id}") } }
                                screen("clips", gesture, motion) { ClipsScreen(model, ::add) { nav.navigate("clip/${it.id}") { launchSingleTop = true } } }
                                screen("dubs", gesture, motion) { DubsScreen(model, { go(Tab.STAGE) }, { nav.navigate("evening/${it.id}") { launchSingleTop = true } }) { nav.navigate("dub/${it.id}") { launchSingleTop = true } } }
                                screen("settings", gesture, motion) {
                                    // Beside the list there is always a page.
                                    val page = setting ?: if (pair) SETTINGS_FIRST else null
                                    BackHandler(setting != null) { setting = null }
                                    ListAndPage(page, pair, { SettingsScreen(model, page.takeIf { pair }, setting == null || pair) { setting = it } }) { id -> SettingsPageScreen(model, id, if (pair) null else ({ setting = null })) }
                                }
                                screen("add", gesture, motion) { e -> AddScreen(model, { if (e.resumed) nav.popBackStack() }, ::request) { clip -> if (aside) { model.choose(clip); nav.popBackStack() } else nav.navigate("clip/${clip.id}") { popUpTo("add") { inclusive = true } } } }
                                screen("clip/{id}", gesture, motion) { e -> EditorScreen(model, e.arguments?.getString("id").orEmpty(), { if (e.resumed) nav.popBackStack() }, { clip -> model.askOthers(clip, ::request) }) { clip -> model.host(alone = false, clip) } }
                                screen("request/{id}", gesture, motion) { e -> RequestScreen(model, e.arguments?.getString("id").orEmpty(), { if (e.resumed) nav.popBackStack() }, ::edit, ::request) { id -> nav.navigate("dub/$id") { launchSingleTop = true } } }
                                screen("evening/{id}", gesture, motion) { e -> ProgrammeScreen(model, e.arguments?.getString("id").orEmpty()) { if (e.resumed) nav.popBackStack() } }
                                screen("dub/{id}", gesture, motion) { e -> DubScreen(model, e.arguments?.getString("id").orEmpty()) { if (e.resumed) nav.popBackStack() } }
                            }
                        }
                    }
                    if (!wide && !keyboardUp) ShortNavigationBar(containerColor = ShortNavigationBarDefaults.containerColor.let { it.copy(alpha = it.alpha * (1 - drift)) }) { for (t in Tab.entries) ShortNavigationBarItem(t == tab, { go(t) }, { TabIcon(t, t == tab) }, { Text(t.label) }) }
                }
            }
        } else ShowScreen(model, s) { aside = true }
        SnackbarHost(messages, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = if (s == null && !wide) 72.dp else 0.dp))
    }
    if (profile && s == null) ProfileSheet(prefs, { profile = false }) { name, face -> model.app.prefs.change { copy(name = name, face = face) } }
}

private val NavBackStackEntry.resumed get() = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

/** Asks once whether the app may show notices, as soon as there is something to show. */
@Composable
private fun Notices(model: AppModel) {
    val works by model.app.backstage.works.collectAsStateWithLifecycle()
    val context = LocalView.current.context
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(works.isNotEmpty()) { if (works.isNotEmpty() && !model.prefs.value.askedNotices && !Backstage.mayCall(context)) { model.app.prefs.change { copy(askedNotices = true) }; ask.launch(android.Manifest.permission.POST_NOTIFICATIONS) } }
}

/** Opens a tab as it was left, or, touched [again], at its first page. */
private fun NavController.toTab(route: String, again: Boolean) {
    if (again && popBackStack(route, false)) return
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** An icon that does a small hop or turn when it is chosen. */
@Composable
private fun TabIcon(tab: Tab, chosen: Boolean) {
    val at by animateFloatAsState(if (chosen) 1f else 0f, MaterialTheme.motionScheme.slowSpatialSpec(), label = "tab")
    Icon(if (chosen) tab.chosen else tab.icon, null, Modifier.graphicsLayer {
        when (tab) {
            Tab.STAGE, Tab.DUBS -> translationY = -8.dp.toPx() * at * (1 - at) * 4
            Tab.CLIPS -> rotationZ = 360 * at
            Tab.SETTINGS -> rotationZ = 90 * at
        }
    })
}

/*
 * The back gesture scrubs these with the finger, like Android's Settings: the shrink shows from the start of the drag,
 * the slide and the fade come once the finger lets go.
 */
private const val GESTURE = 400
private val gestureExit: AnimatedContentTransitionScope<NavBackStackEntry>.(Int) -> ExitTransition = { edge ->
    val side = if (edge == NavigationEvent.EDGE_RIGHT) -1 else 1
    scaleOut(tween(GESTURE, easing = LinearOutSlowInEasing), targetScale = 0.9f, transformOrigin = TransformOrigin.Center) +
        slideOutHorizontally(tween(GESTURE, easing = EaseInCubic)) { side * it / 3 } +
        fadeOut(keyframes { durationMillis = GESTURE; 1f at GESTURE / 2 using LinearEasing })
}
private val gestureEnter: AnimatedContentTransitionScope<NavBackStackEntry>.(Int) -> EnterTransition = { fadeIn(tween(GESTURE, easing = LinearEasing), initialAlpha = 0.5f) }

private val TABS = Tab.entries.map { it.route }
/** From one tab to another is no way deeper into the app, so the new one only fades in, a little smaller at first. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.betweenTabs() = initialState.destination.route in TABS && targetState.destination.route in TABS

@Composable
private fun Pages(nav: NavHostController, start: String, motion: ScreenMotion, ground: () -> Float, build: NavGraphBuilder.(BackGestureState) -> Unit) {
    val gesture = rememberBackGesture()
    val come = fadeIn(tween(220, 60)) + scaleIn(tween(280, 60, LinearOutSlowInEasing), 0.96f)
    val go = fadeOut(tween(90))
    NavHost(
        nav, start,
        // A solid background so screens never show through each other mid-transition, but for the page with a backdrop.
        MaterialTheme.colorScheme.background.let { c -> Modifier.fillMaxSize().drawBehind { drawRect(c, alpha = ground()) } },
        enterTransition = { if (betweenTabs()) come else motion.enter(targetState.id) },
        exitTransition = { if (betweenTabs()) go else motion.exit(targetState.id) },
        popEnterTransition = { if (betweenTabs()) come else motion.popEnter(initialState.id) },
        popExitTransition = { if (betweenTabs()) go else motion.popExit(initialState.id) },
        predictivePopEnterTransition = gestureEnter,
        predictivePopExitTransition = { edge -> motion.gestureStarted(); gestureExit(edge) },
    ) { build(gesture) }
}

private fun NavGraphBuilder.screen(route: String, gesture: BackGestureState, motion: ScreenMotion, content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit) {
    composable(route) { entry ->
        val settled = transition.currentState == transition.targetState
        Box(Modifier.fillMaxSize().roundedWhileMoving(this, motion, entry.id).predictiveBack(this, gesture)) {
            CompositionLocalProvider(LocalScreenSettled provides settled) { content(entry) }
        }
    }
}

/** A list, and [beside] it the page that was opened from it, on either side of a fold. Where there is no room for both, the page lies on top. */
@Composable
private fun ListAndPage(beside: String?, pair: Boolean, list: @Composable () -> Unit, page: @Composable (String) -> Unit) {
    var origin by remember { mutableStateOf<Offset?>(null) }
    val settled = LocalScreenSettled.current
    val hinge = currentFold().hinge
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { if (settled) origin = it.positionInWindow() }) {
        val (from, to) = splitAt(hinge, origin, true, constraints.maxWidth)
        val density = LocalDensity.current
        // The list stays the same one, so that it keeps its place when a page opens and closes.
        Box(if (beside != null && pair) Modifier.fillMaxHeight().width(with(density) { from.toDp() }) else Modifier.fillMaxSize()) { list() }
        if (beside != null) Box((if (pair) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(with(density) { (constraints.maxWidth - to).toDp() }) else Modifier.fillMaxSize()).background(MaterialTheme.colorScheme.background)) { key(beside) { page(beside) } }
    }
}

/** The icons in the bars of the phone suit the theme of the app, not that of the phone. */
@Composable
private fun Bars() {
    val view = LocalView.current
    val dark = LocalDark.current
    val activity = LocalActivity.current
    LaunchedEffect(activity, dark) {
        val window = activity?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(window, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
}
