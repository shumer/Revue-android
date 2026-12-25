package com.shumer.revue.ui

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import com.shumer.revue.Shortcuts
import com.shumer.revue.Shortcut
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.SpanStyle
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.input.ImeAction
import com.shumer.revue.TextSearch
import kotlinx.coroutines.launch
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import com.shumer.revue.CodeSpan
import com.shumer.revue.CodeToken
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.shumer.revue.AppSettings
import com.shumer.revue.Mention
import com.shumer.revue.Polling
import kotlinx.coroutines.delay
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.em
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import com.shumer.revue.Loadable
import com.shumer.revue.PagedState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import com.shumer.revue.ErrorText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import com.shumer.revue.IssueLabel
import com.shumer.revue.Owner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import com.shumer.revue.ui.resources.Res
import com.shumer.revue.ui.resources.ibm_plex_mono_regular
import com.shumer.revue.ui.resources.jetbrains_mono_regular
import org.jetbrains.compose.resources.Font
import androidx.compose.ui.text.font.FontWeight
import com.shumer.revue.CodeFont
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.shumer.revue.PullRequestStatus

/** A screen with nothing to list: why, and what to do about it when there is something to do. */
@Composable
fun MessageState(title: String, text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(20.dp))
            Button(onClick = onAction) { Text(action) }
        }
    }
}

/** A failure shown next to content that stays on screen. */
/**
 * The end of a paged list while GitHub has more: it asks for the next page when it scrolls into view,
 * and says why when that page failed.
 */
@Composable
fun NextPage(error: Throwable?, itemCount: Int, onLoadMore: () -> Unit) {
    if (error == null) {
        LaunchedEffect(itemCount) { onLoadMore() }
        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
    } else {
        MessageState("Could not load more", ErrorText.describe(error), Modifier.fillMaxWidth(), action = "Try again", onAction = onLoadMore)
    }
}

/** Where the screens offer their actions to a keyboard. */
val LocalShortcuts = staticCompositionLocalOf { Shortcuts() }

/**
 * Offers an action of the screen to a keyboard, next to the button that already does it. A screen kept
 * under another does not answer. Nothing presses a shortcut on a platform without them.
 */
@Composable
fun OnShortcut(shortcut: Shortcut, enabled: Boolean = true, action: () -> Unit) {
    val shortcuts = LocalShortcuts.current
    val current = rememberUpdatedState(action)
    val active = enabled && LocalScreenActive.current
    val entry = remember(shortcut) { Shortcuts.Entry(shortcut, active) { current.value() } }
    entry.enabled = active
    DisposableEffect(shortcuts, entry) {
        shortcuts.add(entry)
        onDispose { shortcuts.remove(entry) }
    }
}

/**
 * Ctrl+Enter, or Command+Enter, sends what is being written in the field in focus, as its button does.
 * It goes on the field or on the form around it, not through `Shortcuts`: a screen can show several fields
 * at once, and the one with the cursor is the one meant. While the button is disabled the key does nothing.
 */
fun Modifier.sendsOnCtrlEnter(enabled: Boolean, onSend: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val pressed = event.type == KeyEventType.KeyDown && event.key == Key.Enter && (event.isCtrlPressed || event.isMetaPressed)
    if (pressed && enabled) onSend()
    pressed
}

/** True inside `SelectionArea`, where a text is already part of what can be selected. */
private val LocalInSelectionArea = compositionLocalOf { false }

/**
 * A list to select across with a pointer, where the platform selects that way; otherwise only the content.
 * A line of a log is read with the lines around it, so a mouse has to take several at once.
 */
@Composable
fun SelectionArea(content: @Composable () -> Unit) {
    if (LocalPlatformUi.current.selectsText) {
        CompositionLocalProvider(LocalInSelectionArea provides true) { SelectionContainer(content = content) }
    } else {
        content()
    }
}

/** A text that can be selected by itself. Inside a `SelectionArea` it already can, and adds nothing. */
@Composable
fun Selectable(content: @Composable () -> Unit) {
    if (LocalInSelectionArea.current) content() else SelectionContainer(content = content)
}

/** A sheet of the app, drawn the way the platform draws one. Every sheet goes through here. */
@Composable
fun Sheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    LocalPlatformUi.current.Sheet(onDismiss, content)
}

/** False for a screen that is kept under the one on top: it stays as it was, but does not take Back. */
val LocalScreenActive = compositionLocalOf { true }

/**
 * Whether a screen draws the arrow that leaves it. A phone shows one screen at a time, so it does. A wide
 * window that puts a screen in a column next to the list it came from provides false: there is nowhere to
 * go back to. The bar itself stays: it carries the title and the actions of the screen.
 */
val LocalLeavesByArrow = compositionLocalOf { true }

/** The arrow of a top bar. `isInside` is for a step inside the screen (a file of a pull request), which always has a way back. */
@Composable
fun BackButton(onClick: () -> Unit, isInside: Boolean = false) {
    if (isInside || LocalLeavesByArrow.current) IconButton(onClick = onClick) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
}

/** Back for a screen of the stack. Only the screen on top answers. */
@Composable
fun ScreenBackHandler(onBack: () -> Unit) {
    LocalPlatformUi.current.BackHandler(enabled = LocalScreenActive.current, onBack = onBack)
}

/** Runs the block when the screen is shown and again every time it comes back on top, so what a screen above changed is seen. */
@Composable
fun OnShown(key: Any?, block: suspend () -> Unit) {
    val active = LocalScreenActive.current
    LaunchedEffect(key, active) { if (active) block() }
}

/** How wide one character of the code font is, in ems. It places the rest of a wrapped line under its code. */
private const val CHARACTER_WIDTH = 0.6f

/** The colour of each kind of token, in the tones the states use, so light and dark both read. */
@Composable
fun codePalette(): Map<CodeToken, Color> {
    val colors = LocalStateColors.current
    return mapOf(
        CodeToken.COMMENT to MaterialTheme.colorScheme.onSurfaceVariant,
        CodeToken.STRING to colors.open,
        CodeToken.NUMBER to colors.pending,
        CodeToken.KEYWORD to colors.merged,
    )
}

fun coloured(text: String, spans: List<CodeSpan>, palette: Map<CodeToken, Color>): AnnotatedString = buildAnnotatedString {
    append(text)
    for (span in spans) palette[span.token]?.let { addStyle(SpanStyle(color = it), span.start, minOf(span.end, text.length)) }
}

/** The size of a job's log, chosen in the settings; smaller than code until then. */
val LocalLogFontSize = compositionLocalOf { AppSettings.defaultLogFontSize(AppSettings.DEFAULT_CODE_FONT_SIZE) }

/** The size of code, chosen in the settings. */
val LocalCodeFontSize = compositionLocalOf { AppSettings.DEFAULT_CODE_FONT_SIZE }

/** The font of code, chosen in the settings. Everything that shows code or a name from code reads it here. */
val LocalCodeFont = compositionLocalOf<FontFamily> { FontFamily.Monospace }

/** Whether a diff shows the line number of the old file next to the one of the new file. */
val LocalBothLineNumbers = compositionLocalOf { false }

/** The system's monospaced font, or one of the two that travel inside the app. */
@Composable
fun codeFontFamily(font: CodeFont): FontFamily = when (font) {
    CodeFont.SYSTEM -> FontFamily.Monospace
    CodeFont.JETBRAINS_MONO -> FontFamily(Font(Res.font.jetbrains_mono_regular))
    CodeFont.IBM_PLEX_MONO -> FontFamily(Font(Res.font.ibm_plex_mono_regular))
}

/** In a review "!=" has to look like the two characters it is, so a font does not join them into one sign. */
const val NO_LIGATURES = "liga 0, calt 0"

/** The style of a log: the font of code, set smaller, because a log is skimmed and its lines are long. */
@Composable
fun logStyle(): TextStyle = codeStyle(LocalLogFontSize.current)

/** The style of files, diffs and blame. */
@Composable
fun codeStyle(size: Int = LocalCodeFontSize.current): TextStyle {
    return MaterialTheme.typography.bodySmall.copy(fontFamily = LocalCodeFont.current, fontFeatureSettings = NO_LIGATURES, fontSize = size.sp, lineHeight = (size * 1.35f).sp)
}

/**
 * A line of code that wraps under its own code, keeping its indentation, instead of scrolling sideways.
 * `inset` is space on the left that belongs to the text itself, where padding would stand outside of it.
 */
@Composable
fun CodeText(text: AnnotatedString, indentation: Int, modifier: Modifier = Modifier, style: TextStyle = codeStyle(), inset: Dp = 0.dp) {
    // In sp, worked out from the size of the font: the text engine of the desktop takes an indent in sp
    // only and fails on em, and for a font sized in sp the two are the same length.
    val size = style.fontSize
    val rest = if (size.isSp) (indentation * CHARACTER_WIDTH * size.value).sp else (indentation * CHARACTER_WIDTH).em
    val indent = if (inset == 0.dp || !rest.isSp) {
        TextIndent(restLine = rest)
    } else {
        val first = with(LocalDensity.current) { inset.toSp() }
        TextIndent(firstLine = first, restLine = (first.value + rest.value).sp)
    }
    Text(text, style = style.copy(textIndent = indent), modifier = modifier)
}

/**
 * Reads a list again when its screen is shown, when the app comes back to the front, and every minute
 * while it stays there. A screen under another one, or an app in the background, asks GitHub for nothing.
 */
@Composable
fun KeepCurrent(key: Any?, read: suspend () -> Unit) {
    val active = LocalScreenActive.current
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(key, active, owner) {
        if (!active) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                read()
                delay(Polling.LIST_INTERVAL)
            }
        }
    }
}

/** Who a comment field can mention. `onNeeded` is called when an "@" is typed, to read the people of the repository. */
class Mentions(val people: List<Owner>, val onNeeded: () -> Unit)

/** Set by the pull request screen for every comment field under it. */
val LocalMentions = compositionLocalOf<Mentions?> { null }

/**
 * A field for a comment. Typing "@" lists the people it can name right above the field, where the
 * keyboard does not cover them; a tap puts the login in. Any other login can still be typed by hand.
 */
@Composable
fun CommentField(value: String, onValueChange: (String) -> Unit, label: String, minLines: Int, modifier: Modifier = Modifier, fieldModifier: Modifier = Modifier) {
    val mentions = LocalMentions.current
    var field by remember { mutableStateOf(TextFieldValue(value)) }
    // The text is also changed from outside: it is cleared once a comment was sent.
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    val query = if (mentions != null && field.selection.collapsed) Mention.query(field.text, field.selection.start) else null
    val suggestions = if (query != null && mentions != null) Mention.suggestions(query.typed, mentions.people) else emptyList()
    LaunchedEffect(query != null) { if (query != null) mentions?.onNeeded() }

    Column(modifier) {
        if (query != null && suggestions.isNotEmpty()) {
            Surface(tonalElevation = 3.dp, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                Column {
                    for (person in suggestions) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                val inserted = Mention.insert(person.login, field.text, query)
                                field = TextFieldValue(inserted.text, TextRange(inserted.caret))
                                onValueChange(inserted.text)
                            }.heightIn(min = 44.dp).padding(horizontal = 12.dp),
                        ) {
                            Avatar(person, 24.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(person.login, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
        OutlinedTextField(
            value = field,
            onValueChange = {
                field = it
                if (it.text != value) onValueChange(it.text)
            },
            label = { Text(label) },
            minLines = minLines,
            modifier = fieldModifier.fillMaxWidth(),
        )
    }
}

/**
 * The body of every paged list: the first load, its failure, a refresh that failed, the empty list, the
 * rows and the next page. One function, so every list behaves the same.
 */
fun <Item> LazyListScope.pagedItems(
    state: PagedState<Item>,
    key: (Item) -> Any,
    failure: String,
    onReload: () -> Unit,
    onLoadMore: () -> Unit,
    empty: @Composable LazyItemScope.() -> Unit,
    row: @Composable LazyItemScope.(Item) -> Unit,
) {
    when (val first = state.first) {
        Loadable.Idle, Loadable.Loading -> item {
            Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        is Loadable.Failed -> item {
            MessageState(failure, ErrorText.describe(first.error), Modifier.fillParentMaxSize(), action = "Try again", onAction = onReload)
        }
        is Loadable.Loaded -> {
            state.reloadError?.let { error ->
                item { ErrorNotice("Not refreshed. ${ErrorText.describe(error)}", Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
            }
            if (state.items.isEmpty()) item { empty() }
            items(state.items, key = key) { row(it) }
            if (state.hasNext) item { NextPage(state.moreError, state.items.size, onLoadMore) }
        }
    }
}

@Composable
fun ErrorNotice(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

/** The state of a pull request as a word in its colour. */
@Composable
fun StatusLabel(status: PullRequestStatus, modifier: Modifier = Modifier) {
    val colors = LocalStateColors.current
    val (word, color) = when (status) {
        PullRequestStatus.OPEN -> "Open" to colors.open
        PullRequestStatus.DRAFT -> "Draft" to colors.draft
        PullRequestStatus.MERGED -> "Merged" to colors.merged
        PullRequestStatus.CLOSED -> "Closed" to colors.closed
    }
    Text(
        word,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 3.dp),
    )
}

/** The two glyphs the core icon set lacks, so the whole extended set is not shipped for them. */
object Glyphs {
    private fun glyph(name: String, path: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(pathData = addPathNodes(path), fill = SolidColor(Color.Black))
            .build()

    val Comment: ImageVector = glyph(
        "Comment",
        "M20,2H4c-1.1,0 -2,0.9 -2,2v18l4,-4h14c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2zM20,16H5.17L4,17.17V4h16v12z",
    )

    val Folder: ImageVector = glyph(
        "Folder",
        "M10,4H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2h-8l-2,-2z",
    )

    val File: ImageVector = glyph(
        "File",
        "M6,2c-1.1,0 -1.99,0.9 -1.99,2L4,20c0,1.1 0.89,2 1.99,2H18c1.1,0 2,-0.9 2,-2V8l-6,-6H6zM13,9V3.5L18.5,9H13z",
    )

    val Clock: ImageVector = glyph(
        "Clock",
        "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8zM12.5,7H11v6l5.25,3.15 0.75,-1.23 -4.5,-2.67z",
    )
}

/** A person's picture, with the first letter of the login until it loads or when there is none. */
@Composable
fun Avatar(owner: Owner?, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            owner?.login?.take(1)?.uppercase() ?: "?",
            style = if (size < 28.dp) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // The address comes from GitHub's answer, so only a web address is ever fetched. No token goes with it.
        owner?.avatarUrl?.takeIf { it.startsWith("https://") }?.let {
            AsyncImage(model = it, contentDescription = null, modifier = Modifier.matchParentSize())
        }
    }
}

/** A label in its own colour, as on GitHub. A colour that is not six hex digits gets the neutral look. */
@Composable
fun LabelChip(label: IssueLabel) {
    val color = label.color.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }
        ?: MaterialTheme.colorScheme.outline
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .background(color.copy(alpha = 0.16f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** Opens an address that came from GitHub. Only a web address is ever opened. */
fun UriHandler.openWeb(url: String?) {
    if (url != null && url.startsWith("https://")) openUri(url)
}

/** A search of a list of lines: what is typed and the match it stands on. */
class LineSearch(val lines: List<String>) {
    var typed by mutableStateOf("")
    var position by mutableStateOf<Int?>(null)

    /** The line to mark, or null while nothing is searched for. */
    val current: Int? get() = position.takeIf { typed.isNotBlank() }
}

/**
 * The field of a search of lines, with how many lines match and two buttons that go to the next and the
 * previous one. `onGo` brings a line on screen: where it stands in a list is known to the screen that draws it.
 */
@Composable
fun LineSearchField(search: LineSearch, label: String, modifier: Modifier = Modifier, onGo: suspend (line: Int) -> Unit) {
    val matches = remember(search.lines, search.typed) { TextSearch.matches(search.lines, search.typed) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    OnShortcut(Shortcut.FIND) { focus.requestFocus() }
    fun go(forward: Boolean) {
        search.position = TextSearch.step(matches, search.position, forward)
        search.position?.let { scope.launch { onGo(it) } }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        OutlinedTextField(
            value = search.typed,
            onValueChange = {
                search.typed = it
                search.position = null
            },
            label = { Text(label) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { go(true) }),
            modifier = Modifier.weight(1f).focusRequester(focus),
        )
        if (search.typed.isNotBlank()) {
            Text(
                if (matches.isEmpty()) "none" else if (matches.size == 1) "1 line" else "${matches.size} lines",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
            IconButton(onClick = { go(false) }, enabled = matches.isNotEmpty()) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous match") }
            IconButton(onClick = { go(true) }, enabled = matches.isNotEmpty()) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next match") }
        }
    }
}
