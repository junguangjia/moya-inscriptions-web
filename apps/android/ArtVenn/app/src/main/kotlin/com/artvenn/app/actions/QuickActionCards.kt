package com.artvenn.app.actions

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennCardDefaults
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennMotion
import com.artvenn.designsystem.MotionDuration
import com.artvenn.designsystem.MotionEasing
import com.artvenn.designsystem.functionalGlass
import com.artvenn.designsystem.functionalGlassPill
import com.artvenn.model.ContentTarget
import com.artvenn.reading.DeviceFavorites
import com.artvenn.reading.media.QuickAction
import com.artvenn.reading.media.QuickActionGeometry
import com.artvenn.reading.media.QuickActionGesture
import com.artvenn.reading.media.QuickActionInsets
import com.artvenn.reading.media.QuickActionLayout
import com.artvenn.reading.media.QuickActionPhase
import com.artvenn.reading.media.QuickActionPoint
import com.artvenn.reading.media.QuickActionRelease
import com.artvenn.reading.media.QuickActionViewport
import com.artvenn.reading.social.ContentRelation

// The long-press quick actions (A2b B22, ruling 16): apps/web/features/quick-actions/
// quick-action-card-action.tsx and quick-action-menu.module.css (1 px = 1 dp) on the core-reading
// gesture and layout (QuickActionGesture, QuickActionGeometry, QuickActionTiming).
//
// A fan card is a 正常模式 card or a 书法模式 profile card with an opener. A short tap opens Detail;
// a 400 ms hold opens the fan (喜欢, 收藏, 分享) at the press point with the Android long-press
// haptic; the card draws its 1 dp border-strong inset border from 220 ms. Releasing over a target
// acts through the social state (signed in: the per-content state store, which does nothing while
// a command runs and refuses an unknown state with its toast) or, for a guest, through the content
// actions (喜欢 → 登录后可以喜欢内容, 收藏 → the device favorite); 分享 opens the share sheet. 分享 is
// absent (no target, no TalkBack action) without a configured Web origin (A2a: no share action
// without one); the other two keep the first two places of the fan chosen for three, so their
// geometry is the Web's. The press is cancelled by movement beyond 10 dp before the fan, a second
// pointer going down anywhere in the host (the Web's window-capture `pointerdown`), the list
// taking the touch (a scroll), a key, the activity pausing, the window losing focus, a
// configuration or window size change and the card leaving composition; a pointer that goes down
// while another is already down does not press (the Web's `isPrimary`). Once the fan is open the
// touch is the fan's: it no longer scrolls the list. TalkBack reaches the same actions as custom
// actions of the card, named as the targets (ruling 16; the Web has no assistive path to the fan).
//
// The overlay (quick-action-menu.module.css) is drawn by [QuickActionHost] above everything it
// holds and takes no touch: the 48 dp centre ring (1 px border-strong) at the press point and per
// target a 64 dp box with a 44 dp functional-glass bubble and a 22 dp glyph; the current candidate
// is seal-red at scale 1.1, changing over the fast token duration (at once with reduced motion);
// the glyph's fill previews the result of releasing (filled = liked or favorited afterwards).
private val CenterRing = 48.dp
private val TargetBox = 64.dp
private val Bubble = 44.dp
private val Glyph = 22.dp
private val RingBorder = 1.dp
private val HoldingBorder = 1.dp
private const val CANDIDATE_SCALE = 1.1f

/** The test tag of the open fan overlay (`内容快捷操作`). */
const val QUICK_ACTIONS_TAG: String = "quick-actions"

/** The test tag of one target of the open fan. */
fun quickActionTag(action: QuickAction): String = "quick-action-${action.name.lowercase()}"

/** What a fan card's targets would undo: [liked] and [favorite] are the current reader's state. */
internal data class QuickActionActive(val liked: Boolean = false, val favorite: Boolean = false, val ready: Boolean = true) {
    fun isActive(action: QuickAction): Boolean = when (action) {
        QuickAction.LIKE -> liked
        QuickAction.FAVORITE -> favorite
        QuickAction.SHARE -> false
    }
}

/** The open fan: its owner card, the bounded layout (host dp) and the current candidate. */
internal class QuickActionMenu(val card: QuickActionCard, val layout: QuickActionLayout, val candidate: QuickAction?)

/**
 * The overlay host's state: the open fan ([menu]), the card pressing now, the host's coordinates
 * (the space of every layout) and its safe-area insets in dp.
 */
@Stable
internal class QuickActionOverlay {
    var menu: QuickActionMenu? by mutableStateOf(null)
        internal set

    internal var touchExploration by mutableStateOf(false)
    internal var pressing: QuickActionCard? = null
    internal var coordinates: LayoutCoordinates? = null
    internal var insets: () -> QuickActionInsets = { QuickActionInsets.NONE }

    /** The pointers down in the host now, as its Initial pass saw them (before any card). */
    internal var pointersDown: Int = 0

    /** Ends the running press (a second pointer, lifecycle pause, focus loss, configuration change). */
    fun cancelPress() {
        pressing?.cancel()
    }
}

/** The quick-action overlay of this composition; without one, cards are plain openers. */
internal val LocalQuickActionOverlay = staticCompositionLocalOf<QuickActionOverlay?> { null }

/**
 * A box holding [content] that draws the open fan above it (the Web's portal to the document body
 * at `overlay + 20`) and cancels a press when a second pointer goes down anywhere in it, the
 * activity pauses, the window loses focus or the configuration or window size changes. Insets are
 * the window's system bars and cutout (the Web's `env(safe-area-inset-*)`).
 */
@Composable
internal fun QuickActionHost(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val overlay = remember { QuickActionOverlay() }
    // Screen readers announce the action before a hold. Keep those labels accurate.
    val services = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    DisposableEffect(services, overlay) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { overlay.touchExploration = it }
        services?.addTouchExplorationStateChangeListener(listener)
        overlay.touchExploration = services?.isTouchExplorationEnabled == true
        onDispose { services?.removeTouchExplorationStateChangeListener(listener) }
    }
    val density = LocalDensity.current
    val windowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    SideEffect {
        overlay.insets = {
            val scale = density.density
            QuickActionInsets(
                top = windowInsets.getTop(density) / scale.toDouble(),
                right = windowInsets.getRight(density, LayoutDirection.Ltr) / scale.toDouble(),
                bottom = windowInsets.getBottom(density) / scale.toDouble(),
                left = windowInsets.getLeft(density, LayoutDirection.Ltr) / scale.toDouble(),
            )
        }
    }
    Box(modifier.onPlaced { overlay.coordinates = it }.pointerInput(overlay) { watchPointers(overlay) }) {
        CompositionLocalProvider(LocalQuickActionOverlay provides overlay) { content() }
        QuickActionInterruptions(overlay)
        QuickActionMenuLayer(overlay)
    }
}

/**
 * The host's view of every pointer (the Web's window-capture `pointerdown`): on the Initial pass,
 * before any card and consuming nothing, it counts the pointers down and cancels the running press
 * when another pointer goes down, wherever it lands (a second pointer on the card itself is also
 * seen by the card's own session).
 */
private suspend fun PointerInputScope.watchPointers(overlay: QuickActionOverlay) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val down = event.changes.count { it.pressed }
            overlay.pointersDown = down
            if (down > 1 && event.changes.any { it.changedToDownIgnoreConsumed() }) overlay.cancelPress()
        }
    }
}

/** The host's cancel rules that come from outside the touch. */
@Composable
private fun QuickActionInterruptions(overlay: QuickActionOverlay) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, overlay) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) overlay.cancelPress() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            overlay.cancelPress()
        }
    }
    val window = LocalWindowInfo.current
    LaunchedEffect(window, overlay) {
        snapshotFlow { window.isWindowFocused }.collect { focused -> if (!focused) overlay.cancelPress() }
    }
    val configuration = LocalConfiguration.current
    val size = window.containerSize
    DisposableEffect(configuration, size, overlay) {
        onDispose { overlay.cancelPress() }
    }
}

/**
 * One fan card's press: the core-reading gesture driven by the card's pointer input, publishing
 * its [phase] (the holding border) and the open fan to the [overlay]. [active] is the reader's
 * state the targets preview; [act] performs a target; [haptic] is the long-press feedback.
 * [share] is whether 分享 is offered (a Web origin is configured); without it the fan and the
 * TalkBack actions have 喜欢 and 收藏 only.
 */
@Stable
internal class QuickActionCard(
    private val overlay: QuickActionOverlay,
    private val activeState: State<QuickActionActive>,
    val share: Boolean = true,
) {
    var phase: QuickActionPhase by mutableStateOf(QuickActionPhase.IDLE)
        private set

    val active: QuickActionActive get() = activeState.value

    internal var onHold: () -> Unit = {}
    internal var act: (QuickAction) -> Unit = {}

    /** An accessibility custom action: named by its label, it may read an unknown state first. */
    internal var assist: (QuickAction) -> Unit = { act(it) }
    internal var haptic: () -> Unit = {}
    internal var coordinates: LayoutCoordinates? = null
    private val gesture = QuickActionGesture()

    /** The targets offered, in the Web's order. */
    val actions: List<QuickAction> = if (share) QuickAction.entries else QuickAction.entries - QuickAction.SHARE

    /** The holding feedback shows (from 220 ms, and while the fan is open). */
    val holding: Boolean get() = phase == QuickActionPhase.HOLDING || phase == QuickActionPhase.MENU_OPEN

    internal val pressing: Boolean get() = gesture.phase != QuickActionPhase.IDLE
    internal val menuOpen: Boolean get() = gesture.phase == QuickActionPhase.MENU_OPEN
    internal val deadline: Long? get() = gesture.nextDeadline

    /** Whether a pointer going down now is the only one down (the Web's `isPrimary`). */
    internal val primary: Boolean get() = overlay.pointersDown <= 1

    internal fun press(point: QuickActionPoint, atMillis: Long) {
        overlay.pressing?.takeIf { it !== this }?.cancel()
        overlay.pressing = this
        gesture.press(point, atMillis)
        sync()
    }

    /** The timing at [nowMillis]: holding, then the fan with the long-press haptic. */
    internal fun advance(nowMillis: Long, density: Float) {
        val wasHolding = holding
        val wasOpen = menuOpen
        val viewport = viewport(density)
        if (viewport == null) {
            cancel()
            return
        }
        gesture.advance(nowMillis) { anchor -> offered(QuickActionGeometry.layout(anchor, viewport)) }
        sync()
        // Do not wait for a recomposition. A release may land in the same frame.
        if (!wasHolding && holding) onHold()
        if (!wasOpen && menuOpen) haptic()
    }

    internal fun move(point: QuickActionPoint) {
        gesture.move(point)
        sync()
    }

    internal fun release(point: QuickActionPoint): QuickActionRelease {
        val result = gesture.release(point)
        sync()
        return result
    }

    fun cancel() {
        if (!pressing && overlay.pressing !== this && overlay.menu?.card !== this) return
        gesture.cancel()
        sync()
    }

    /** [layout] (the fan chosen for all three) with only the offered targets, each in its place. */
    private fun offered(layout: QuickActionLayout): QuickActionLayout =
        if (share) layout else layout.copy(positions = layout.positions.filter { it.action in actions })

    /** [local] (pixels in the card) as a point in the host, in dp; null while either is detached. */
    internal fun point(local: Offset, density: Float): QuickActionPoint? {
        val host = overlay.coordinates?.takeIf { it.isAttached } ?: return null
        val card = coordinates?.takeIf { it.isAttached } ?: return null
        val position = host.localPositionOf(card, local)
        return QuickActionPoint(position.x / density.toDouble(), position.y / density.toDouble())
    }

    /** The host's area in dp, with its insets; null while either is detached (the Web's `isConnected`). */
    private fun viewport(density: Float): QuickActionViewport? {
        val host = overlay.coordinates?.takeIf { it.isAttached } ?: return null
        if (coordinates?.isAttached != true) return null
        val scale = density.toDouble()
        return QuickActionViewport(host.size.width / scale, host.size.height / scale, insets = overlay.insets())
    }

    private fun sync() {
        phase = gesture.phase
        val layout = gesture.layout
        if (gesture.phase == QuickActionPhase.IDLE) {
            if (overlay.pressing === this) overlay.pressing = null
            if (overlay.menu?.card === this) overlay.menu = null
            return
        }
        if (layout != null) {
            val current = overlay.menu
            if (current?.card !== this || current.layout !== layout || current.candidate != gesture.candidate) {
                overlay.menu = QuickActionMenu(this, layout, gesture.candidate)
            }
        }
    }
}

private val NoFavorites: State<DeviceFavorites?> = mutableStateOf(null)

/**
 * The quick actions of a fan card for [target] (shared as [title]), or null where the card stays a
 * plain opener: no overlay host, no social state, or a target the state store does not serve.
 * Signed in, the targets preview the store's state; a guest's 收藏 previews the device favorite.
 */
@Composable
internal fun rememberQuickActionCard(target: ContentTarget, title: String, authorId: String? = null): QuickActionCard? {
    val overlay = LocalQuickActionOverlay.current ?: return null
    val social = socialState() ?: return null
    if (!stateful(target)) return null
    val actions = contentActions()
    val snapshot = social.contents.snapshot.collectAsStateWithLifecycle()
    val session = remember(snapshot) { derivedStateOf { snapshot.value.session } }.value
    val signedIn = session.signedIn
    val favorites: State<DeviceFavorites?> = if (!signedIn && actions?.canFavorite(target) == true) {
        actions.favorites.collectAsStateWithLifecycle()
    } else {
        NoFavorites
    }
    val active = remember(snapshot, favorites, target) {
        derivedStateOf {
            val data = snapshot.value
            if (data.session.signedIn) {
                val view = data.state(target)
                QuickActionActive(
                    liked = view.known && view.liked,
                    favorite = view.known && view.favorite,
                    ready = view.ready && data.session.settled,
                )
            } else {
                QuickActionActive(liked = false, favorite = favorites.value?.contains(target) == true)
            }
        }
    }
    // An author may be viewing an edit awaiting publication. Share only the public link.
    val shareTitle = if (authorId != null && social.confirmedAccountId == authorId) {
        stringResource(R.string.profile_tab_works)
    } else title
    val link = actions?.shareLink(target)
    val card = remember(overlay, active, link != null, session) { QuickActionCard(overlay, active, share = link != null) }
    // TalkBack needs its labels before a gesture. Keep this separate from a pointer hold.
    if (signedIn && overlay.touchExploration) {
        DisposableEffect(social, target) {
            val lease = social.contents.compose(target)
            onDispose { lease.release() }
        }
    }
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    SideEffect {
        card.onHold = {
            if (signedIn && !overlay.touchExploration && social.session.value == session) {
                social.contents.confirmForHold(target)
            }
        }
        card.act = act@{ action ->
            if (social.session.value != session) return@act
            val reader = session.signedIn
            when (action) {
                QuickAction.SHARE -> if (link != null) shareContent(context, link, shareTitle)
                QuickAction.LIKE -> if (reader) social.toggle(target, ContentRelation.LIKE) else actions?.signInToLike()
                QuickAction.FAVORITE -> if (reader) {
                    social.toggle(target, ContentRelation.FAVORITE)
                } else {
                    actions?.takeIf { it.canFavorite(target) }?.toggle(target)
                }
            }
        }
        card.assist = assist@{ action ->
            val relation = when (action) {
                QuickAction.LIKE -> ContentRelation.LIKE
                QuickAction.FAVORITE -> ContentRelation.FAVORITE
                QuickAction.SHARE -> null
            }
            // Switch Access and Voice Access have no hold or lease: the label names the intent.
            if (relation == null || !signedIn) return@assist card.act(action)
            if (social.session.value == session) social.set(target, relation, !card.active.isActive(action))
        }
        card.haptic = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    }
    DisposableEffect(card) { onDispose { card.cancel() } }
    return card
}

/**
 * The card's full-card button `打开{title}` ([openLabel]): with [card], the long press, the TalkBack
 * custom actions and the keyboard activation; without it, A2a's plain clickable opener.
 */
@Composable
internal fun Modifier.cardOpener(openLabel: String, onOpen: () -> Unit, card: QuickActionCard?): Modifier {
    if (card == null) return semantics { contentDescription = openLabel }.clickable(role = Role.Button, onClick = onOpen)
    val open by rememberUpdatedState(onOpen)
    val active = card.active
    val like = stringResource(if (active.liked) R.string.quick_action_unlike else R.string.content_action_like)
    val favorite = stringResource(if (active.favorite) R.string.quick_action_unfavorite else R.string.content_action_favorite)
    val share = stringResource(R.string.content_action_share)
    return this
        .onPlaced { card.coordinates = it }
        .semantics {
            contentDescription = openLabel
            role = Role.Button
            onClick {
                open()
                true
            }
            customActions = card.actions.map { action ->
                val name = when (action) {
                    QuickAction.LIKE -> like
                    QuickAction.FAVORITE -> favorite
                    QuickAction.SHARE -> share
                }
                CustomAccessibilityAction(name) { card.assist(action); true }
            }
        }
        .onKeyEvent { event ->
            // Any key cancels a press; Enter, Space and the D-pad centre open, as the Web's button.
            if (event.type == KeyEventType.KeyDown) card.cancel()
            if (event.key !in ActivationKeys) return@onKeyEvent false
            if (event.type == KeyEventType.KeyUp) open()
            true
        }
        .focusable()
        .pointerInput(card) { trackQuickActions(card) { open() } }
}

private val ActivationKeys = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

/** The card's holding border (1 dp border-strong, inset, the card's 16 dp radius) over its content. */
@Composable
internal fun Modifier.quickActionHolding(card: QuickActionCard?): Modifier {
    if (card == null) return this
    val color = ArtVennDesign.colors.getValue("border-strong")
    return drawWithContent {
        drawContent()
        if (!card.holding) return@drawWithContent
        val stroke = HoldingBorder.toPx()
        val inset = stroke / 2f
        drawRoundRect(
            color = color,
            topLeft = Offset(inset, inset),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius((ArtVennCardDefaults.Radius.toPx() - inset).coerceAtLeast(0f)),
            style = Stroke(stroke),
        )
    }
}

/**
 * The pointer session of a fan card (`onPointerDown` and its listeners): the primary pointer
 * presses; the timing runs on the events' clock; movement, release and the cancel rules follow.
 * Before the fan opens nothing is consumed, so the list may still take the touch (which cancels);
 * once it is open every movement is consumed and the release does not reach the list.
 */
private suspend fun PointerInputScope.trackQuickActions(card: QuickActionCard, onOpen: () -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
        // A finger that lands while another is down elsewhere is not a primary press.
        if (!card.primary) return@awaitEachGesture
        val start = card.point(down.position, density) ?: return@awaitEachGesture
        card.press(start, down.uptimeMillis)
        var now = down.uptimeMillis
        while (card.pressing) {
            val deadline = card.deadline
            val event = when {
                deadline == null -> awaitPointerEvent()
                deadline - now <= 0 -> null
                else -> withTimeoutOrNull(deadline - now) { awaitPointerEvent() }
            }
            if (event == null) {
                now = deadline ?: now
                card.advance(now, density)
                continue
            }
            now = maxOf(now, event.changes.maxOfOrNull { it.uptimeMillis } ?: now)
            if (!card.pressing) break
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null || event.changes.any { it.id != down.id && it.pressed }) {
                card.cancel()
                break
            }
            // A change that arrives consumed was claimed elsewhere, and a system cancel
            // (ACTION_CANCEL) reaches here as an already-consumed up: both cancel with no action,
            // as the Web's pointercancel / lostpointercapture. The opener box has no children that
            // consume pointers, so a real release always arrives unconsumed.
            if (change.isConsumed) {
                card.cancel()
                break
            }
            val point = card.point(change.position, density)
            if (point == null) {
                card.cancel()
                break
            }
            if (!change.pressed) {
                val open = card.menuOpen
                val result = card.release(point)
                if (open) change.consume()
                when (result) {
                    QuickActionRelease.Tap -> onOpen()
                    is QuickActionRelease.Act -> card.act(result.action)
                    QuickActionRelease.None -> Unit
                }
                break
            }
            if (card.menuOpen) {
                card.move(point)
                change.consume()
                continue
            }
            card.move(point)
            if (!card.pressing) break
            // A list that starts scrolling consumes the movement after the card saw it.
            val final = awaitPointerEvent(PointerEventPass.Final)
            if (final.changes.any { it.id == down.id && it.isConsumed }) {
                card.cancel()
                break
            }
        }
    }
}

/** The open fan over everything in the host; it takes no touch. */
@Composable
private fun QuickActionMenuLayer(overlay: QuickActionOverlay) {
    val menu = overlay.menu ?: return
    val label = stringResource(R.string.quick_actions_label)
    val layout = menu.layout
    Box(
        Modifier
            .fillMaxSize()
            .testTag(QUICK_ACTIONS_TAG)
            .semantics {
                contentDescription = label
                isTraversalGroup = true
            },
    ) {
        Box(
            Modifier
                .centredAt(layout.anchor, CenterRing)
                .size(CenterRing)
                .border(RingBorder, ArtVennDesign.colors.getValue("border-strong"), CircleShape),
        )
        val active = menu.card.active
        for (target in layout.positions) {
            QuickActionTargetView(
                action = target.action,
                at = QuickActionPoint(target.x, target.y),
                selected = target.action == menu.candidate,
                active = active.isActive(target.action),
                enabled = target.action == QuickAction.SHARE || active.ready,
            )
        }
    }
}

@Composable
private fun QuickActionTargetView(action: QuickAction, at: QuickActionPoint, selected: Boolean, active: Boolean, enabled: Boolean) {
    val highlighted = enabled && selected
    val colors = ArtVennDesign.colors
    val reducedMotion = ArtVennDesign.reducedMotion
    val scale by animateFloatAsState(
        targetValue = if (highlighted) CANDIDATE_SCALE else 1f,
        animationSpec = ArtVennMotion.spec(MotionDuration.FAST, MotionEasing.STANDARD, reducedMotion),
        label = "quick-action-scale",
    )
    val tint by animateColorAsState(
        targetValue = colors.getValue(if (highlighted) "seal-red" else "text-primary"),
        animationSpec = ArtVennMotion.spec(MotionDuration.FAST, MotionEasing.STANDARD, reducedMotion),
        label = "quick-action-color",
    )
    val name = when (action) {
        QuickAction.LIKE -> stringResource(if (active) R.string.quick_action_unlike else R.string.content_action_like)
        QuickAction.FAVORITE -> stringResource(if (active) R.string.quick_action_unfavorite else R.string.content_action_favorite)
        QuickAction.SHARE -> stringResource(R.string.content_action_share)
    }
    // The glyph shows the result of releasing here: a candidate reverses the current state.
    val filled = action != QuickAction.SHARE && (if (highlighted) !active else active)
    val glyph = when (action) {
        QuickAction.LIKE -> if (filled) ArtVennIcons.PostLikeFilled else ArtVennIcons.PostLike
        QuickAction.FAVORITE -> if (filled) ArtVennIcons.PostFavoriteFilled else ArtVennIcons.PostFavorite
        QuickAction.SHARE -> ArtVennIcons.PostShare
    }
    val glass = functionalGlass()
    Box(
        Modifier
            .centredAt(at, TargetBox)
            .size(TargetBox)
            .testTag(quickActionTag(action))
            .semantics {
                contentDescription = name
                this.selected = highlighted
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .size(Bubble)
                .functionalGlassPill(glass),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = glyph, contentDescription = null, tint = tint, modifier = Modifier.size(Glyph))
        }
    }
}

/** Places a box of [size] centred on [point] (dp in the host). */
private fun Modifier.centredAt(point: QuickActionPoint, size: Dp): Modifier = offset {
    IntOffset(
        ((point.x.toFloat().dp - size / 2).roundToPx()),
        ((point.y.toFloat().dp - size / 2).roundToPx()),
    )
}
