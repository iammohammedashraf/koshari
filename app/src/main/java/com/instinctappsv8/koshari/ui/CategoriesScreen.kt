package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.AddCategory
import com.instinctappsv8.koshari.domain.CategoryColours
import com.instinctappsv8.koshari.domain.CategoryIcons
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.MoveCategory
import com.instinctappsv8.koshari.domain.RenameCategory
import com.instinctappsv8.koshari.domain.ReorderCategories
import com.instinctappsv8.koshari.domain.MAX_CATEGORY_LEVELS
import com.instinctappsv8.koshari.domain.SetCategoryAppearance
import com.instinctappsv8.koshari.domain.categoryDepth
import com.instinctappsv8.koshari.domain.childrenOf
import com.instinctappsv8.koshari.domain.effectiveColour
import com.instinctappsv8.koshari.domain.inTreeOrder
import com.instinctappsv8.koshari.domain.treeDepthFirst
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.ReportPeriod
import com.instinctappsv8.koshari.ledger.categoryTotalsWithRollup
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    /** Injected so a test can sit at a chosen month instead of the wall clock. */
    today: () -> LocalDate = { localDate(Instant.now()) },
) {
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    // F-040 (Owner, 17:06): the figure beside the tree is for one period, and it opens on the
    // current month. The control is the same one insights uses - arrows either side of the month
    // name - rather than a second period pattern in the same app.
    var month by remember { mutableStateOf(YearMonth.from(today())) }
    var totals by remember { mutableStateOf<Map<String, Money>>(emptyMap()) }
    // The month those totals belong to. A figure is only drawn when it belongs to the month on
    // screen, so a failed read for January can never leave December's amounts under a January
    // heading (CodeRabbit 4915993836).
    var totalsMonth by remember { mutableStateOf<YearMonth?>(null) }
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
        val reading = month
        val read = withContext(Dispatchers.IO) {
            val ledger = repo.load()
            ledger.categories.values.toList() to
                ledger.categoryTotalsWithRollup(ReportPeriod.ofMonth(reading))
        }
        categories = read.first
        totals = read.second
        totalsMonth = reading
    }

    // The figure belongs to the month on screen, so a change of month is a fresh read rather than
    // the same numbers under a new heading.
    LaunchedEffect(month) {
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

    fun act(write: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { write() }
                readCategories()
                failed = false
                editing = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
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

        val configuration = LocalConfiguration.current
        val locale = configuration.locales[0]
        val arabicDigits = usesArabicIndicDigits(LocalSettings.current.digits, locale.language)
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val previousLabel = stringResource(R.string.insights_previous_month)
        val nextLabel = stringResource(R.string.insights_next_month)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = { month = month.minusMonths(1) },
                modifier = Modifier.semantics { contentDescription = previousLabel },
            ) { Text(if (rtl) "\u203A" else "\u2039", style = MaterialTheme.typography.titleLarge) }
            Text(
                monthLabel(month, locale, arabicDigits),
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(
                onClick = { month = month.plusMonths(1) },
                modifier = Modifier.semantics { contentDescription = nextLabel },
            ) { Text(if (rtl) "\u2039" else "\u203A", style = MaterialTheme.typography.titleLarge) }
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
            CategoryRow(
                category = category,
                depth = depth,
                colour = categories.effectiveColour(category),
                icon = category.icon,
                // A container's figure is everything under it, a leaf's is its own postings; both
                // come from the same roll-up, and a month with nothing in it reads as zero rather
                // than as a blank that looks like a failed read.
                // Null until the month on screen has been read, so no figure is ever shown under
                // a heading it does not belong to.
                figure = if (totalsMonth == month) {
                    totals[category.id] ?: Money.zero(Currency.EGP)
                } else {
                    null
                },
                subCount = categories.count { it.parentId == category.id },
                canMoveUp = shown.childrenOf(category.parentId).firstOrNull()?.id != category.id,
                canMoveDown = shown.childrenOf(category.parentId).lastOrNull()?.id != category.id,
                onOpen = { openEditor(category) },
                onMove = { up ->
                    val siblings = shown.childrenOf(category.parentId).map { it.id }.toMutableList()
                    val at = siblings.indexOf(category.id)
                    val to = if (up) at - 1 else at + 1
                    if (at >= 0 && to in siblings.indices) {
                        siblings[at] = siblings[to].also { siblings[to] = siblings[at] }
                        act { ReorderCategories(repo)(category.parentId, siblings) }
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
                .filter { it.kind == kind }
                .filter { categoryDepth(categories, it.id) < MAX_CATEGORY_LEVELS - 1 }
                .filter { candidate ->
                    id == null || (candidate.id != id && !isDescendantOf(categories, candidate.id, id))
                }
                // Every eligible category, not only the roots: a sub under a parent is a valid
                // destination and the depth filter above is what keeps it inside the five levels
                // (CodeRabbit 4915993861).
                .inTreeOrder()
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
                            .clickable { draftColour = swatch; draftHex = swatch; draftHexBad = false },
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
                        modifier = Modifier.semantics { contentDescription = iconName },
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
                        act {
                            if (editingId == null) {
                                val created = AddCategory(repo)(name, kind, parent)
                                if (colour != null || icon != null) {
                                    SetCategoryAppearance(repo)(created.id, colour, icon)
                                }
                            } else {
                                RenameCategory(repo)(editingId, name)
                                // F-040 (Owner, 16:46): moving a category is part of the tree, so
                                // a changed parent is applied here rather than only on create.
                                if (parent != categories.firstOrNull { it.id == editingId }?.parentId) {
                                    MoveCategory(repo)(editingId, parent)
                                }
                                SetCategoryAppearance(repo)(editingId, colour, icon)
                            }
                        }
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
    figure: Money?,
    subCount: Int,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onOpen: () -> Unit,
    onMove: (up: Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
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
            figure?.let {
                Text(
                    text = moneyText(it),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (subCount > 0) {
                Text(
                    text = pluralStringResource(R.plurals.category_sub_count, subCount, subCount),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        TextButton(onClick = { onMove(true) }, enabled = canMoveUp) {
            Text(stringResource(R.string.category_move_up))
        }
        TextButton(onClick = { onMove(false) }, enabled = canMoveDown) {
            Text(stringResource(R.string.category_move_down))
        }
    }
}
