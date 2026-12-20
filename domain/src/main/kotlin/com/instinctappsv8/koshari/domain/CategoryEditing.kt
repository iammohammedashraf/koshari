package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind

/**
 * F-040: the shipped colour palette. A category's colour is one of these hex strings, stored on the
 * row; null means "the kind's default tint", so a ledger that never opens the category screen keeps
 * exactly the colours it had before this feature.
 *
 * The list is fixed rather than free-form on purpose: every colour here carries a readable label on
 * the light and the dark surface. A free colour entry would let a user pick a swatch that makes a
 * category name unreadable, which is worse than a short list.
 */
object CategoryColours {
    /** The swatches the picker offers. A user may also type any other `#RRGGBB` value. */
    val PALETTE: List<String> = listOf(
        "#B3261E", // red
        "#C05621", // orange
        "#8A6D00", // ochre
        "#2E6B30", // green
        "#0F6E6E", // teal
        "#1B5E9E", // blue
        "#4B3F9E", // indigo
        "#7A2E8E", // purple
        "#8E2E5A", // plum
        "#4A4A4A", // graphite
    )

    private val HEX = Regex("^#[0-9A-Fa-f]{6}$")

    /** True when [colour] is a `#RRGGBB` value. Free entry is allowed, so this is the whole test. */
    fun isValid(colour: String): Boolean = HEX.matches(colour.trim())

    /** The stored form: trimmed and upper case, so the same colour never lands twice in two casings. */
    fun canonical(colour: String): String = colour.trim().uppercase()

    /**
     * WCAG relative luminance (0 black, 1 white) of a `#RRGGBB` value. Used to choose a readable
     * label on top of the colour instead of refusing a colour the user picked.
     */
    fun luminance(colour: String): Double {
        require(isValid(colour)) { "not a #RRGGBB colour: $colour" }
        fun channel(offset: Int): Double {
            val value = colour.trim().substring(offset, offset + 2).toInt(16) / 255.0
            return if (value <= 0.03928) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(1) + 0.7152 * channel(3) + 0.0722 * channel(5)
    }

    /** Contrast ratio between two `#RRGGBB` values, 1.0 (none) to 21.0 (black on white). */
    fun contrast(first: String, second: String): Double {
        val a = luminance(first)
        val b = luminance(second)
        val lighter = maxOf(a, b)
        val darker = minOf(a, b)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /**
     * The label colour to draw on top of [colour]: near-black or white, whichever reads better.
     * This is why an unusual hex is never refused: the label adapts to it instead.
     */
    fun onColour(colour: String): String {
        val dark = "#1A1A1A"
        val light = "#FFFFFF"
        return if (contrast(colour, dark) >= contrast(colour, light)) dark else light
    }

    /**
     * True when [colour] sits too close to a light surface to be read as a mark on it. The screen
     * then draws a hairline outline instead of refusing or rewriting the colour.
     */
    fun needsOutlineOnLightSurface(colour: String): Boolean = contrast(colour, "#FFFBFE") < 1.6

    /** The same test for the dark surface. */
    fun needsOutlineOnDarkSurface(colour: String): Boolean = contrast(colour, "#1C1B1F") < 1.6
}

/**
 * F-040: the shipped icon set, by name. The name is what the row stores; the app maps it to a
 * drawable. A name the app does not ship is rejected rather than stored, so a row can never point
 * at an icon that does not exist and render blank.
 */
object CategoryIcons {
    /**
     * Eleven names, not sixteen: the first cut was drawn, rendered at the size the tree draws a row
     * and looked at, and five of them read as mush or as each other at that size. A small set that
     * reads beats a large one that has to be guessed at.
     */
    val NAMES: List<String> = listOf(
        "basket", "receipt", "bus", "home", "phone", "health",
        "book", "wallet", "gift", "star", "briefcase",
    )

    fun isShipped(icon: String): Boolean = icon in NAMES
}

/**
 * F-040: rename a category. The name is trimmed and must not be blank; nothing else about the
 * category changes, so every posted event that points at it keeps pointing at it and every report
 * keeps its figure.
 */
class RenameCategory(private val repo: LedgerRepository) {
    operator fun invoke(categoryId: String, name: String): Category {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "category name must not be blank" }
        val current = repo.readStored().categories[categoryId]
            ?: throw IllegalArgumentException("unknown category $categoryId")
        val renamed = current.copy(name = trimmed)
        repo.saveCategories(listOf(renamed))
        return renamed
    }
}

/**
 * F-040: set a category's colour and icon. Either may be cleared by passing null, which returns the
 * category to the kind's default. Both are presentation only: no leg, balance or report changes.
 */
class SetCategoryAppearance(private val repo: LedgerRepository) {
    operator fun invoke(categoryId: String, colour: String?, icon: String?): Category {
        val current = repo.readStored().categories[categoryId]
            ?: throw IllegalArgumentException("unknown category $categoryId")
        // F-040 (Owner, 16:41): the palette is a convenience, not a limit, so any #RRGGBB value is
        // stored. Only a value that is not a colour at all is refused.
        val canonicalColour = colour?.let { raw ->
            require(CategoryColours.isValid(raw)) { "colour $raw is not a #RRGGBB value" }
            CategoryColours.canonical(raw)
        }
        if (icon != null && !CategoryIcons.isShipped(icon)) {
            throw IllegalArgumentException("icon $icon is not one this app ships")
        }
        val updated = current.copy(colour = canonicalColour, icon = icon)
        repo.saveCategories(listOf(updated))
        return updated
    }
}

/**
 * F-040: reorder one sibling group. [orderedIds] must name exactly the categories that share
 * [parentId] today, in their new order; anything else is refused rather than half-applied, because
 * a partial reorder silently moves a category the user did not touch.
 *
 * The whole group is rewritten 0..n-1 in one save, so the stored order is dense and there is no
 * gap for a later insert to land in the middle of.
 */
class ReorderCategories(private val repo: LedgerRepository) {
    operator fun invoke(parentId: String?, orderedIds: List<String>): List<Category> {
        require(orderedIds.isNotEmpty()) { "a reorder must name at least one category" }
        require(orderedIds.distinct().size == orderedIds.size) {
            "a reorder must not name the same category twice"
        }
        val categories = repo.readStored().categories
        // F-040: a sibling group is one parent and one kind. The top level mixes expense and income
        // roots, and the screen reorders the kind it is showing, so the group has to be read the
        // same way or a reorder of the expense roots is refused for leaving the income ones out.
        val kind = categories[orderedIds.first()]?.kind
            ?: throw IllegalArgumentException("unknown category ${orderedIds.first()}")
        val siblings = categories.values.filter { it.parentId == parentId && it.kind == kind }
        require(siblings.map { it.id }.toSet() == orderedIds.toSet()) {
            "a reorder must name exactly the categories under parent $parentId"
        }
        require(siblings.all { it.kind == siblings.first().kind }) {
            "a sibling group must share one kind"
        }
        val reordered = orderedIds.mapIndexed { index, id ->
            categories.getValue(id).copy(sortOrder = index)
        }
        repo.saveCategories(reordered)
        return reordered
    }
}

/**
 * F-040: the order a sibling group is read in. Stored order first, name second, so two rows that
 * share a sort order (every row that existed before this feature, and every migration-defaulted
 * row) still come back in a stable, human-meaningful order instead of database order.
 */
fun List<Category>.inTreeOrder(): List<Category> =
    sortedWith(compareBy({ it.sortOrder }, { it.name }))

/** Every category under [parentId] (null for the top level), in tree order. */
fun Collection<Category>.childrenOf(parentId: String?): List<Category> =
    filter { it.parentId == parentId }.inTreeOrder()

/** Guards [treeDepthFirst] against a parent cycle written by an importer or a hand-edited file. */
const val MAX_TREE_DEPTH = 16

/**
 * F-040 (Owner, 16:48): the tree has five levels and no more - a folder, a parent under it, then
 * sub-categories as deep as the user wants them up to that ceiling. Everything below the parent is
 * optional and exists only if the user creates it; a sixth level is refused, which is what also
 * stops a folder being placed under a folder.
 */
const val MAX_CATEGORY_LEVELS = 5

/** How deep [id] sits: 0 for a folder at the top level, 1 for a parent, 2 and down for subs. */
fun categoryDepth(categories: Collection<Category>, id: String): Int {
    val byId = categories.associateBy { it.id }
    var depth = 0
    var current = byId[id]
    val seen = mutableSetOf<String>()
    while (current?.parentId != null && seen.add(current.id) && depth < MAX_TREE_DEPTH) {
        depth += 1
        current = byId[current.parentId]
    }
    return depth
}

/** The whole tree flattened depth-first, parents before their children, each level in tree order. */
fun Collection<Category>.treeDepthFirst(): List<Category> {
    val byParent = groupBy { it.parentId }
    val out = mutableListOf<Category>()
    fun walk(parentId: String?, depth: Int) {
        // A cycle would recurse forever; the schema has no constraint against one, so bound it.
        if (depth > MAX_TREE_DEPTH) return
        byParent[parentId].orEmpty().inTreeOrder().forEach { category ->
            out += category
            walk(category.id, depth + 1)
        }
    }
    walk(null, 0)
    return out
}

/** The kind's default colour, used when a category carries none. Presentation only. */
fun CategoryKind.defaultColour(): String = when (this) {
    CategoryKind.EXPENSE -> "#4A4A4A"
    CategoryKind.INCOME -> "#2E6B30"
    CategoryKind.OPENING_BALANCE -> "#1B5E9E"
    CategoryKind.ADJUSTMENT -> "#8A6D00"
}

/**
 * F-040 (Owner, 16:41): a category folder reflects its colour across the parent and its
 * sub-categories. A sub-category that carries no colour of its own therefore reads as part of its
 * parent: the colour shown is the nearest ancestor's, and only a category that has been given a
 * colour of its own breaks away from it. With no colour anywhere up the chain the kind's default is
 * used, so a ledger that never sets a colour looks exactly as it did before this feature.
 */
fun Collection<Category>.effectiveColour(category: Category): String {
    val byId = associateBy { it.id }
    var current: Category? = category
    val seen = mutableSetOf<String>()
    while (current != null && seen.add(current.id)) {
        current.colour?.let { return it }
        current = current.parentId?.let { byId[it] }
    }
    return category.kind.defaultColour()
}

/** How many levels sit below [id]: 0 when it has no children, 1 when it has a child, and so on. */
internal fun subtreeHeight(categories: Collection<Category>, id: String): Int {
    val children = categories.filter { it.parentId == id }
    if (children.isEmpty()) return 0
    return 1 + children.maxOf { subtreeHeight(categories, it.id) }
}

/** Where a category lands among the siblings it joins: the end, so a move never renumbers them. */
internal fun nextOrderUnder(categories: Map<String, Category>, parentId: String?, movingId: String): Int =
    categories.values.filter { it.parentId == parentId && it.id != movingId }
        .maxOfOrNull { it.sortOrder }?.plus(1) ?: 0

/**
 * The rules a move has to satisfy, in one place so a move and an edit cannot disagree about what is
 * allowed. Throws rather than returning a reason, because every caller refuses the whole operation.
 */
internal fun requireMoveAllowed(categories: Map<String, Category>, categoryId: String, newParentId: String?) {
    val moving = categories[categoryId] ?: throw IllegalArgumentException("unknown category $categoryId")
    if (newParentId == null) {
        require(subtreeHeight(categories.values, categoryId) < MAX_CATEGORY_LEVELS) {
            "that move would put a category below the fifth level"
        }
        return
    }
    val parent = categories[newParentId] ?: throw IllegalArgumentException("unknown parent category $newParentId")
    require(parent.kind == moving.kind) { "a category cannot move under a category of another kind" }
    require(categoryDepth(categories.values, newParentId) < MAX_CATEGORY_LEVELS - 1) {
        "that move would put a category at a sixth level"
    }
    // Walking up from the new parent must never reach the category being moved, or the tree would
    // close into a cycle and disappear from every read.
    var current: Category? = parent
    val seen = mutableSetOf<String>()
    while (current != null && seen.add(current.id)) {
        require(current.id != categoryId) { "a category cannot be moved under itself" }
        current = current.parentId?.let { categories[it] }
    }
    // The subtree travels with the category, so what has to fit is its own height as well.
    val newDepth = categoryDepth(categories.values, newParentId) + 1
    require(newDepth + subtreeHeight(categories.values, categoryId) < MAX_CATEGORY_LEVELS) {
        "that move would put a category below the fifth level"
    }
}

/**
 * F-040: one edit of a category - its name, its place in the tree, its colour and its icon - as a
 * single write.
 *
 * The screen used to apply the same edit as up to three writes: a rename, then a move, then an
 * appearance change. A move the tree refused then left the rename committed, so a refused edit was
 * half-applied (issue 304, finding 4915993911). Everything here is validated before anything is
 * saved, and the save is one row, so an edit either happens or does not.
 */
class EditCategory(private val repo: LedgerRepository) {
    operator fun invoke(
        categoryId: String,
        name: String,
        parentId: String?,
        colour: String?,
        icon: String?,
    ): Category {
        val categories = repo.readStored().categories
        val current = categories[categoryId] ?: throw IllegalArgumentException("unknown category $categoryId")
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "category name must not be blank" }
        val canonicalColour = colour?.let { raw ->
            require(CategoryColours.isValid(raw)) { "colour $raw is not a #RRGGBB value" }
            CategoryColours.canonical(raw)
        }
        if (icon != null && !CategoryIcons.isShipped(icon)) {
            throw IllegalArgumentException("icon $icon is not one this app ships")
        }
        val placed = if (parentId != current.parentId) {
            requireMoveAllowed(categories, categoryId, parentId)
            current.copy(parentId = parentId, sortOrder = nextOrderUnder(categories, parentId, categoryId))
        } else {
            current
        }
        val updated = placed.copy(name = trimmed, colour = canonicalColour, icon = icon)
        repo.saveCategories(listOf(updated))
        return updated
    }
}

/**
 * F-040: move a category to another parent, or to the top level with a null [newParentId].
 *
 * A move is refused rather than clamped when it would break the three-level tree: the parent must
 * share the category's kind, the category must not be given itself or one of its own descendants as
 * a parent, the new parent must have room for a child, and the category's whole subtree must still
 * fit under the new parent. It lands at the end of its new sibling group, so a move never renumbers
 * the siblings it joins.
 */
class MoveCategory(private val repo: LedgerRepository) {
    operator fun invoke(categoryId: String, newParentId: String?): Category {
        val categories = repo.readStored().categories
        val moving = categories[categoryId]
            ?: throw IllegalArgumentException("unknown category $categoryId")
        if (newParentId == moving.parentId) return moving
        requireMoveAllowed(categories, categoryId, newParentId)
        val moved = moving.copy(
            parentId = newParentId,
            sortOrder = nextOrderUnder(categories, newParentId, categoryId),
        )
        repo.saveCategories(listOf(moved))
        return moved
    }

}
