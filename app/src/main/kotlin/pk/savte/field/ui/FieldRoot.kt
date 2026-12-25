package pk.savte.field.ui

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import pk.savte.field.data.session.LockState
import pk.savte.field.di.AppContainer
import pk.savte.field.domain.model.SightingStatus
import pk.savte.field.ui.activity.ActivityScreen
import pk.savte.field.ui.auth.CreatePinScreen
import pk.savte.field.ui.auth.LoginScreen
import pk.savte.field.ui.auth.UnlockScreen
import pk.savte.field.ui.components.Glyphs
import pk.savte.field.ui.feed.FeedScreen
import pk.savte.field.ui.map.MapScreen
import pk.savte.field.ui.settings.SettingsScreen
import pk.savte.field.ui.sighting.SightingScreen
import pk.savte.field.ui.targets.TargetEditScreen
import pk.savte.field.ui.targets.TargetScreen
import pk.savte.field.ui.targets.TargetsScreen
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.theme.Motion

val LocalContainer = staticCompositionLocalOf<AppContainer> { error("No container provided") }

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalShared = compositionLocalOf<SharedTransitionScope?> { null }
val LocalScreen = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Lets a picture travel between two screens. Without a shared scope, as in previews, it does nothing. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.travels(key: String): Modifier {
    val shared = LocalShared.current ?: return this
    val screen = LocalScreen.current ?: return this
    return with(shared) { this@travels.sharedElement(rememberSharedContentState(key), screen, boundsTransform = { _, _ -> Motion.settle() }) }
}

private enum class Gate { SIGN_IN, CREATE_PIN, LOCKED, INSIDE }

/** Decides what may be on screen at all: nothing inside is composed until someone is signed in and unlocked. */
@Composable
fun FieldRoot(requested: StateFlow<String?>, onRequestHandled: () -> Unit) {
    val container = LocalContainer.current
    val session by container.session.session.collectAsStateWithLifecycle()
    val lock by container.pin.state.collectAsStateWithLifecycle()
    val gate = when {
        session == null -> Gate.SIGN_IN
        lock == LockState.NO_PIN -> Gate.CREATE_PIN
        lock == LockState.LOCKED -> Gate.LOCKED
        else -> Gate.INSIDE
    }
    Box(Modifier.fillMaxSize().background(Field.colors.road)) {
        AnimatedContent(
            gate, label = "gate",
            transitionSpec = { (fadeIn(Motion.enter()) + scaleIn(Motion.enter(), initialScale = 0.97f)) togetherWith (fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 1.02f)) },
        ) {
            when (it) {
                Gate.SIGN_IN -> LoginScreen()
                Gate.CREATE_PIN -> CreatePinScreen()
                Gate.LOCKED -> UnlockScreen()
                Gate.INSIDE -> Inside(requested, onRequestHandled)
            }
        }
    }
}

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    ALERTS("alerts", "Alerts", Glyphs.Alerts),
    MAP("map?target={target}", "Map", Glyphs.Map),
    TARGETS("targets", "Targets", Glyphs.Car),
    ACTIVITY("activity", "Activity", Glyphs.History),
}

private val tabRoutes = Tab.entries.map { it.route }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Inside(requested: StateFlow<String?>, onRequestHandled: () -> Unit) {
    val container = LocalContainer.current
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val pending by remember { container.sightings.feed().map { f -> f.count { it.sighting.status == SightingStatus.PENDING } } }.collectAsStateWithLifecycle(0)
    val wanted by requested.collectAsStateWithLifecycle()
    // Asked once, after sign-in, when it is clear what the notifications are for.
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> container.settings.update { it.copy(notify = ok) } }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !container.settings.settings.value.askedToNotify) {
            container.settings.update { it.copy(askedToNotify = true) }
            askNotify.launch("android.permission.POST_NOTIFICATIONS")
        }
    }
    LaunchedEffect(wanted, route != null) {
        if (wanted != null && route != null) {
            nav.navigate("sighting/$wanted") { launchSingleTop = true }
            onRequestHandled()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 640.dp
        val showTabs = route == null || route in tabRoutes
        Row(Modifier.fillMaxSize()) {
            if (wide && showTabs) SideTabs(route, pending) { nav.openTab(it) }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Box(Modifier.weight(1f)) {
                    SharedTransitionLayout {
                        CompositionLocalProvider(LocalShared provides this@SharedTransitionLayout) { Screens(nav, showTabs && !wide) }
                    }
                }
                if (!wide && showTabs) BottomTabs(route, pending) { nav.openTab(it) }
            }
        }
    }
}

private fun NavHostController.openTab(tab: Tab) = navigate(tab.route.substringBefore('?')) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
private fun Screens(nav: NavHostController, tabsBelow: Boolean) {
    val back: () -> Unit = { nav.popBackStack() }
    val openSighting: (String) -> Unit = { nav.navigate("sighting/$it") { launchSingleTop = true } }
    val openTarget: (String) -> Unit = { nav.navigate("target/$it") { launchSingleTop = true } }
    val inset = if (tabsBelow) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier

    fun tabSwitch(scope: AnimatedContentTransitionScope<NavBackStackEntry>) = scope.initialState.destination.route in tabRoutes && scope.targetState.destination.route in tabRoutes

    NavHost(
        nav, startDestination = Tab.ALERTS.route, modifier = inset.fillMaxSize(),
        // Tabs are neighbours and cross-fade. Details lie deeper and slide in from the side.
        enterTransition = { if (tabSwitch(this)) fadeIn(Motion.enter()) else slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Start, Motion.enter()) { it / 5 } + fadeIn(Motion.enter()) },
        exitTransition = { fadeOut(Motion.exit()) },
        popEnterTransition = { fadeIn(Motion.enter()) },
        popExitTransition = { if (tabSwitch(this)) fadeOut(Motion.exit()) else slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.End, Motion.exit()) { it / 5 } + fadeOut(Motion.exit()) },
    ) {
        composable(Tab.ALERTS.route) {
            CompositionLocalProvider(LocalScreen provides this) {
                FeedScreen(openSighting, { nav.navigate("map?target=$it") { launchSingleTop = true } }, { nav.navigate("settings") }, { nav.navigate("sign-in") })
            }
        }
        composable(Tab.MAP.route, listOf(navArgument("target") { type = NavType.StringType; nullable = true; defaultValue = null })) {
            MapScreen(it.arguments?.getString("target"), openSighting, openTarget)
        }
        composable(Tab.TARGETS.route) {
            CompositionLocalProvider(LocalScreen provides this) { TargetsScreen(openTarget) { nav.navigate("target-edit") } }
        }
        composable(Tab.ACTIVITY.route) { ActivityScreen(openSighting, openTarget) }
        composable("sighting/{id}") {
            CompositionLocalProvider(LocalScreen provides this) { SightingScreen(it.arguments?.getString("id").orEmpty(), back, openTarget) }
        }
        composable("target/{id}") {
            CompositionLocalProvider(LocalScreen provides this) {
                TargetScreen(it.arguments?.getString("id").orEmpty(), back, openSighting, { id -> nav.navigate("target-edit?id=$id") }, { id -> nav.navigate("map?target=$id") })
            }
        }
        composable("target-edit?id={id}", listOf(navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null })) {
            TargetEditScreen(it.arguments?.getString("id"), back)
        }
        composable("settings") { SettingsScreen(back) { nav.navigate("sign-in") } }
        composable("sign-in") { LoginScreen(returning = true, onDone = back) }
    }
}

@Composable
private fun BottomTabs(route: String?, pending: Int, onOpen: (Tab) -> Unit) {
    Column(Modifier.background(Field.colors.surface)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Field.colors.line))
        Row(Modifier.navigationBarsPadding().fillMaxWidth().height(66.dp)) {
            Tab.entries.forEach { TabItem(it, route == it.route, if (it == Tab.ALERTS) pending else 0, Modifier.weight(1f).fillMaxHeight()) { onOpen(it) } }
        }
    }
}

@Composable
private fun SideTabs(route: String?, pending: Int, onOpen: (Tab) -> Unit) {
    Row(Modifier.fillMaxHeight().background(Field.colors.surface)) {
        Column(Modifier.systemBarsPadding().width(88.dp).fillMaxHeight(), Arrangement.Center) {
            Tab.entries.forEach { TabItem(it, route == it.route, if (it == Tab.ALERTS) pending else 0, Modifier.fillMaxWidth().height(76.dp)) { onOpen(it) } }
        }
        Box(Modifier.fillMaxHeight().width(1.dp).background(Field.colors.line))
    }
}

@Composable
private fun TabItem(tab: Tab, selected: Boolean, badge: Int, modifier: Modifier, onClick: () -> Unit) {
    val tint by animateColorAsState(if (selected) Field.colors.ink else Field.colors.muted, label = "tab")
    val pill by animateDpAsState(if (selected) 56.dp else 28.dp, Motion.settle(), label = "pill")
    val fill by animateColorAsState(if (selected) Field.colors.accent.copy(alpha = 0.2f) else Field.colors.accent.copy(alpha = 0f), label = "fill")
    Column(
        modifier.selectable(selected, remember { MutableInteractionSource() }, null, role = Role.Tab, onClick = onClick)
            .semantics(mergeDescendants = true) { if (badge > 0) contentDescription = "${tab.label}, $badge to decide" },
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.width(pill).height(30.dp).clip(CircleShape).background(fill))
            Icon(tab.icon, null, Modifier.size(22.dp), tint = tint)
            if (badge > 0) {
                Box(Modifier.offset(15.dp, (-10).dp).clip(CircleShape).background(Field.colors.accent).widthIn(min = 18.dp).padding(horizontal = 5.dp, vertical = 1.dp), Alignment.Center) {
                    Text(if (badge > 99) "99+" else badge.toString(), style = Field.type.labelSmall, color = Field.colors.onAccent)
                }
            }
        }
        Text(tab.label, Modifier.padding(top = 3.dp), style = Field.type.labelSmall, color = tint)
    }
}
