package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.AddCategory
import com.instinctappsv8.koshari.domain.CategoryColours
import com.instinctappsv8.koshari.domain.CategoryIcons
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.MoveCategory
import com.instinctappsv8.koshari.domain.EditCategory
import com.instinctappsv8.koshari.domain.RenameCategory
import com.instinctappsv8.koshari.domain.ReorderCategories
import com.instinctappsv8.koshari.domain.MAX_CATEGORY_LEVELS
import com.instinctappsv8.koshari.domain.SetCategoryAppearance
import com.instinctappsv8.koshari.domain.categoryDepth
import com.instinctappsv8.koshari.domain.childrenOf
import com.instinctappsv8.koshari.domain.effectiveColour
import com.instinctappsv8.koshari.domain.treeDepthFirst
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F-040: the category tree.
 *
 * One screen owns everything a category is: its name, where it sits in the tree, its colour and its
 * order among its siblings. Every entry, budget and filter files against a category, so this is the
 * screen that makes the seeded list the user's own.
 *
 * The tree is drawn depth-first, a sub-category indented under its parent, each level in the order
 * the user arranged. Colour is the one thing that flows down it: a sub-category with no colour of
 * its own is drawn in its nearest ancestor's colour, so a folder reads as one colour across its
 * subs, and a sub that has been given its own colour breaks away from it (Owner, 16:41).
 *
 * A colour is never refused for being hard to read. Any `#RRGGBB` value is stored, the label drawn
 * on top of it picks black or white by contrast, and a colour too close to the surface to be seen
 * gets a hairline outline. That keeps the palette a suggestion and the hex field a real choice.
 *
 * Reorder is two buttons rather than a drag: the order is a stored integer, a drag needs a gesture
 * surface this screen has no other use for, and buttons are reachable with a screen reader and
 * assertable in a test. Nothing about the model changes if a drag is added later.
 */
@Composable
fun CategoriesScreen(
    repo: LedgerRepository,
    onClose: () -> Unit,
    keyboardInsets: WindowInsets = WindowInsets.ime,
) {
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    // F-040 (Owner, 18:46): the category screen carries no money. The figures it used to draw are
    // the summary screen's, where a period already exists; this screen is the tree and what a
    // category is. The drag below is the only thing that moves a row.
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    val rowHeights = remember { mutableStateMapOf<String, Float>() }
    val rowTops = remember { mutableStateMapOf<String, Float>() }
    var dragStartTop by remember { mutableStateOf(0f) }
    var kind by remember { mutableStateOf(CategoryKind.EXPENSE) }
    var editing by remember { mutableStateOf<EditorTarget?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // The name, parent and colour the editor holds while it is open.
    var draftName by remember { mutableStateOf("") }
    var draftParent by remember { mutableStateOf<String?>(null) }
    var draftColour by remember { mutableStateOf<String?>(null) }
    var draftHex by remember { mutableStateOf("") }
    var draftHexBad by remember { mutableStateOf(false) }
    var draftIcon by remember { mutableStateOf<String?>(null) }

    suspend fun readCategories() {
        categories = withContext(Dispatchers.IO) { repo.readStored().categories.values.toList() }
    }

    LaunchedEffect(Unit) {
        try {
            readCategories()
            loaded = true
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }

    fun act(write: suspend () -> Unit, afterWrite: (() -> Unit)? = null) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { write() }
                afterWrite?.invoke()
                readCategories()
                failed = false
                editing = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The write may have committed before the reload failed. A created category whose
                // reload failed has to leave the editor in edit mode, or a second tap creates it
                // again (issue 304, finding 4915993830).
                afterWrite?.invoke()
                failed = true
            } finally {
                busy = false
            }
        }
    }

    fun openEditor(category: Category?) {
        editing = EditorTarget(category?.id)
        draftName = category?.name.orEmpty()
        draftParent = category?.parentId
        draftColour = category?.colour
        draftHex = category?.colour.orEmpty()
        draftHexBad = false
        draftIcon = category?.icon
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(keyboardInsets)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.categories_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            TextButton(onClick = onClose) { Text(stringResource(R.string.budgets_close)) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = kind == CategoryKind.EXPENSE,
                onClick = { kind = CategoryKind.EXPENSE; editing = null },
                label = { Text(stringResource(R.string.entry_kind_expense)) },
            )
            FilterChip(
                selected = kind == CategoryKind.INCOME,
                onClick = { kind = CategoryKind.INCOME; editing = null },
                label = { Text(stringResource(R.string.entry_kind_income)) },
            )
        }

        if (failed) {
            Text(
                text = stringResource(R.string.category_action_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }

        if (loaded && categories.none { it.kind == kind }) {
            Text(
                text = stringResource(R.string.categories_empty),
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        val shown = categories.filter { it.kind == kind }
        val depths = treeDepths(categories)
        shown.treeDepthFirst().forEach { category ->
            val depth = depths[category.id] ?: 0
            val siblings = shown.childrenOf(category.parentId).map { it.id }
            CategoryRow(
                category = category,
                depth = depth,
                colour = categories.effectiveColour(category),
                icon = category.icon,
                subCount = categories.count { it.parentId == category.id },
                dragging = draggingId == category.id,
                dragOffset = if (draggingId == category.id) dragOffset else 0f,
                onMeasured = { height, top ->
                    rowHeights[category.id] = height
                    rowTops[category.id] = top
                },
                onOpen = { openEditor(category) },
                onDragStart = {
                    draggingId = category.id
                    dragOffset = 0f
                    dragStartTop = rowTops[category.id] ?: 0f
                },
                onDrag = { delta -> dragOffset += delta },
                onDragCancel = {
                    // A cancelled drag is not a drop: clear the lift and write nothing.
                    draggingId = null
                    dragOffset = 0f
                },
                onDragEnd = {
                    // The drop is resolved against where the sibling rows actually are, not by
                    // dividing the distance by a row height: with a subtree between two roots the
                    // rows crossed are not the sibling moves made, and the arithmetic lands one
                    // place wrong exactly when the tree is interesting (CodeRabbit 4916914421).
                    val at = siblings.indexOf(category.id)
                    val to = if (at >= 0) {
                        dropTargetIndex(
                            siblingTops = siblings.map { rowTops[it] ?: 0f },
                            draggedTop = dragStartTop,
                            draggedHeight = rowHeights[category.id] ?: 0f,
                            dragOffset = dragOffset,
                        )
                    } else {
                        at
                    }
                    draggingId = null
                    dragOffset = 0f
                    if (at >= 0 && to != at) {
                        // The whole sibling group is rewritten in its new order, so the domain's
                        // refusal of a partial group and the five-level ceiling still decide
                        // whether this lands: a drag cannot half-apply a move.
                        val reordered = siblings.toMutableList()
                        reordered.removeAt(at)
                        reordered.add(to, category.id)
                        act(write = { ReorderCategories(repo)(category.parentId, reordered) })
                    }
                },
                siblingsKey = siblings,
                onMove = { up ->
                    // A drag is invisible to a screen reader, so the handle carries move up and
                    // move down as custom actions: the same result, not a second control.
                    val at = siblings.indexOf(category.id)
                    val to = if (up) at - 1 else at + 1
                    if (at >= 0 && to in siblings.indices) {
                        val reordered = siblings.toMutableList()
                        reordered[at] = reordered[to].also { reordered[to] = reordered[at] }
                        act(write = { ReorderCategories(repo)(category.parentId, reordered) })
                    }
                },
            )
        }

        HorizontalDivider()

        if (editing == null) {
            Button(
                onClick = { openEditor(null) },
                enabled = loaded && !busy,
            ) { Text(stringResource(R.string.category_new)) }
        } else {
            val isNew = editing?.id == null
            Text(
                text = stringResource(
                    if (isNew) R.string.category_new else R.string.category_edit_title,
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            OutlinedTextField(
                value = draftName,
                onValueChange = { draftName = it },
                label = { Text(stringResource(R.string.category_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // A sub-category must share its parent's kind (F-040/P-15), so only same-kind parents
            // are offered, and a category can never be its own parent or a descendant's.
            // F-040 (Owner, 16:46): three levels, folder / parent / sub, and the third is
            // optional. So a new or moved category may be given a folder or a parent as its
            // parent, never a sub, and never itself or its own descendant.
            val id = editing?.id
            val parentChoices = categories
                // The traversal comes first, so a sub sits under its parent here as it does in the
                // tree. Sorting the flat list by sortOrder put a child ahead of its parent, because
                // sortOrder is local to siblings (issue 304, finding 4915993817).
                .treeDepthFirst()
                .filter { it.kind == kind }
                .filter { categoryDepth(categories, it.id) < MAX_CATEGORY_LEVELS - 1 }
                .filter { candidate ->
                    id == null || (candidate.id != id && !isDescendantOf(categories, candidate.id, id))
                }
                // Every eligible category, not only the roots: a sub under a parent is a valid
                // destination and the depth filter above is what keeps it inside the five levels
                // (CodeRabbit 4915993861).
            Text(
                text = stringResource(R.string.category_parent),
                style = MaterialTheme.typography.labelLarge,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = draftParent == null,
                    onClick = { draftParent = null },
                    label = { Text(stringResource(R.string.category_parent_none)) },
                )
                parentChoices.forEach { candidate ->
                    FilterChip(
                        selected = draftParent == candidate.id,
                        onClick = { draftParent = candidate.id },
                        label = { Text(candidate.name) },
                    )
                }
            }

            Text(
                text = stringResource(R.string.category_colour),
                style = MaterialTheme.typography.labelLarge,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CategoryColours.PALETTE.forEach { swatch ->
                    val selected = draftColour?.equals(swatch, ignoreCase = true) == true
                    // A swatch is a colour and a colour has no text of its own, so the name comes
                    // from a string resource and the state from the control: a screen reader hears
                    // "Blue, selected" rather than a hex value (issue 304, finding 4915993879).
                    val labelRes = colourLabelRes(swatch)
                    val label = if (labelRes != 0) stringResource(labelRes) else swatch
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(colourOf(swatch), CircleShape)
                            .border(
                                width = if (selected) 3.dp else 1.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                shape = CircleShape,
                            )
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = {
                                    draftColour = swatch
                                    draftHex = swatch
                                    draftHexBad = false
                                },
                            )
                            .semantics { contentDescription = label },
                    )
                }
            }
            OutlinedTextField(
                value = draftHex,
                onValueChange = { typed ->
                    draftHex = typed
                    // Empty means "no colour of my own", which is how a sub-category goes back to
                    // its parent's colour. Anything else must be a #RRGGBB value.
                    draftHexBad = typed.isNotBlank() && !CategoryColours.isValid(typed)
                    draftColour = if (typed.isBlank()) {
                        null
                    } else if (CategoryColours.isValid(typed)) {
                        CategoryColours.canonical(typed)
                    } else {
                        draftColour
                    }
                },
                label = { Text(stringResource(R.string.category_hex)) },
                isError = draftHexBad,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (draftHexBad) {
                Text(
                    text = stringResource(R.string.category_hex_invalid),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Text(
                text = stringResource(R.string.category_icon),
                style = MaterialTheme.typography.labelLarge,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // No icon is a real choice: the kind's default is drawn instead.
                FilterChip(
                    selected = draftIcon == null,
                    onClick = { draftIcon = null },
                    label = { Text(stringResource(R.string.category_icon_none)) },
                )
                CategoryIcons.NAMES.forEach { iconName ->
                    // A chip, not a bare picture: the control is what carries the click and the
                    // description, so it is reachable and assertable like every other chip here.
                    // The name is a word, not the drawable's token: "basket" is the name of a file
                    // and would be read out in English on an Arabic screen (issue 304, finding
                    // 4915993879).
                    val iconLabelRes = iconLabelRes(iconName)
                    val iconLabel = if (iconLabelRes != 0) {
                        stringResource(iconLabelRes)
                    } else {
                        stringResource(R.string.category_icon)
                    }
                    FilterChip(
                        selected = draftIcon == iconName,
                        onClick = { draftIcon = iconName },
                        label = {
                            Image(
                                painter = painterResource(categoryIconRes(iconName)),
                                contentDescription = null,
                                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        modifier = Modifier.semantics { contentDescription = iconLabel },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val name = draftName
                        val parent = draftParent
                        val colour = draftColour
                        val icon = draftIcon
                        val editingId = editing?.id
                        // The kind is captured with the other fields rather than read inside the
                        // write: reading it there would read it on the IO dispatcher after the
                        // click, so a chip switched mid-write could file the category under the
                        // other kind (issue 304, finding 4915993898).
                        val kindNow = kind
                        var created: Category? = null
                        act(
                            write = {
                                if (editingId == null) {
                                    val made = AddCategory(repo)(name, kindNow, parent)
                                    if (colour != null || icon != null) {
                                        SetCategoryAppearance(repo)(made.id, colour, icon)
                                    }
                                    created = made
                                } else {
                                    // One edit, one write: a refused move used to leave the rename
                                    // committed (issue 304, finding 4915993911).
                                    EditCategory(repo)(editingId, name, parent, colour, icon)
                                }
                            },
                            afterWrite = { created?.let { editing = EditorTarget(it.id) } },
                        )
                    },
                    enabled = draftName.isNotBlank() && !draftHexBad && !busy,
                ) { Text(stringResource(R.string.entry_category_save)) }
                TextButton(onClick = { editing = null }) {
                    Text(stringResource(R.string.category_cancel))
                }
            }
        }
    }
}

/**
 * The drawable for a shipped icon name. The set is fixed and small, and a test walks
 * [CategoryIcons.NAMES] asserting every one of them resolves, so a name can never ship without art.
 */
internal fun categoryIconRes(name: String): Int = when (name) {
    "basket" -> R.drawable.category_icon_basket
    "receipt" -> R.drawable.category_icon_receipt
    "bus" -> R.drawable.category_icon_bus
    "home" -> R.drawable.category_icon_home
    "phone" -> R.drawable.category_icon_phone
    "health" -> R.drawable.category_icon_health
    "book" -> R.drawable.category_icon_book
    "wallet" -> R.drawable.category_icon_wallet
    "gift" -> R.drawable.category_icon_gift
    "star" -> R.drawable.category_icon_star
    "briefcase" -> R.drawable.category_icon_briefcase
    else -> error("no drawable for icon $name")
}

/**
 * Where a dragged row lands among its siblings, from where the rows are rather than how far the
 * finger moved.
 *
 * [siblingTops] are the sibling rows' tops in display order, so a subtree sitting between two roots
 * occupies space in that list as the gap between their tops. The dragged row's centre decides: the
 * destination is the last sibling whose top is above that centre. Dividing the distance by a row
 * height instead counts rows crossed, which is only the same thing when every row is the same
 * height and nothing sits between the rows being swapped.
 */
internal fun dropTargetIndex(
    siblingTops: List<Float>,
    draggedTop: Float,
    draggedHeight: Float,
    dragOffset: Float,
): Int {
    if (siblingTops.isEmpty()) return 0
    val centre = draggedTop + draggedHeight / 2f + dragOffset
    val landed = siblingTops.indexOfLast { it <= centre }
    return landed.coerceIn(0, siblingTops.lastIndex)
}

/** Which category the editor is open on: null id means a new one. */
private data class EditorTarget(val id: String?)

/** The colour a row is drawn in, from the stored hex. A stored value is always valid. */
private fun colourOf(hex: String): Color = Color(android.graphics.Color.parseColor(hex))

/** Depth of every category in the tree, so a row can be indented under its parent. */
private fun treeDepths(categories: List<Category>): Map<String, Int> {
    val byId = categories.associateBy { it.id }
    return categories.associate { category ->
        var depth = 0
        var parent = category.parentId?.let { byId[it] }
        val seen = mutableSetOf(category.id)
        while (parent != null && seen.add(parent.id) && depth < 16) {
            depth += 1
            parent = parent.parentId?.let { byId[it] }
        }
        category.id to depth
    }
}

/** True when [candidateId] sits under [ancestorId], so the tree cannot be given a cycle. */
private fun isDescendantOf(categories: List<Category>, candidateId: String, ancestorId: String): Boolean {
    val byId = categories.associateBy { it.id }
    var current = byId[candidateId]
    val seen = mutableSetOf<String>()
    while (current != null && seen.add(current.id)) {
        if (current.parentId == ancestorId) return true
        current = current.parentId?.let { byId[it] }
    }
    return false
}

@Composable
private fun CategoryRow(
    category: Category,
    depth: Int,
    colour: String,
    icon: String?,
    subCount: Int,
    dragging: Boolean,
    dragOffset: Float,
    onMeasured: (Float, Float) -> Unit,
    onOpen: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onMove: (up: Boolean) -> Unit,
    siblingsKey: List<String>,
) {
    val moveUpLabel = stringResource(R.string.category_move_up)
    val moveDownLabel = stringResource(R.string.category_move_down)
    val handleLabel = stringResource(R.string.category_drag_handle)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { onMeasured(it.size.height.toFloat(), it.positionInParent().y) }
            // The row lifts while it is dragged, so the thing under the finger is visibly the
            // thing moving rather than a list that jumps when the drag ends.
            .graphicsLayer {
                translationY = dragOffset
                shadowElevation = if (dragging) 12.dp.toPx() else 0f
            }
            .clickable(onClick = onOpen)
            .padding(start = (depth * 16).dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val needsOutline = CategoryColours.needsOutlineOnLightSurface(colour)
        Box(
            modifier = Modifier
                .padding(top = 4.dp)
                .size(18.dp)
                .background(colourOf(colour), CircleShape)
                .then(
                    if (needsOutline) {
                        Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    } else {
                        Modifier
                    },
                ),
        )
        // F-040: the icon is the category's own and is never inherited, so a sub-category without
        // one shows the kind's default rather than its parent's glyph.
        icon?.let { name ->
            Image(
                painter = painterResource(categoryIconRes(name)),
                contentDescription = null,
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier.padding(top = 5.dp).size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = category.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (category.parentId == null) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (subCount > 0) {
                Text(
                    text = pluralStringResource(R.plurals.category_sub_count, subCount, subCount),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        // The handle: drag to move within the sibling group, and two custom actions so the same
        // result is reachable without a drag.
        Box(
            modifier = Modifier
                .size(40.dp)
                .semantics {
                    contentDescription = handleLabel
                    customActions = listOf(
                        CustomAccessibilityAction(moveUpLabel) { onMove(true); true },
                        CustomAccessibilityAction(moveDownLabel) { onMove(false); true },
                    )
                }
                // Keyed on the sibling group as well as the row: an initialized gesture handler
                // otherwise keeps the list it was created with, and a reorder elsewhere would
                // leave it writing against a stale order (CodeRabbit 4916914444).
                .pointerInput(category.id, siblingsKey) {
                    detectDragGestures(
                        onDragStart = { onDragStart() },
                        onDragEnd = { onDragEnd() },
                        onDragCancel = { onDragCancel() },
                        onDrag = { change, amount ->
                            change.consume()
                            onDrag(amount.y)
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Text("\u2261", style = MaterialTheme.typography.titleMedium)
        }
    }
}
