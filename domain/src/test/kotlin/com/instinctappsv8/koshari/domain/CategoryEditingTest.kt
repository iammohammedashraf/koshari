package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * F-040: the category tree's own rules, away from any screen.
 *
 * Each of these pins a rule that would otherwise be decided by whichever composable happened to run:
 * that a rename keeps everything else about the category, that any readable hex is a colour and a
 * malformed one is not, that a reorder either moves exactly one sibling group or refuses, that
 * order reads stored-order-then-name, and that colour flows down the tree while icon does not.
 */
class CategoryEditingTest {

    private fun repo(vararg categories: Category): FakeLedgerRepository =
        FakeLedgerRepository().also { fake ->
            categories.forEach { fake.categories[it.id] = it }
        }

    private fun List<Category>.byId(id: String): Category = first { it.id == id }

    private fun category(
        id: String,
        name: String = id,
        kind: CategoryKind = CategoryKind.EXPENSE,
        parentId: String? = null,
        colour: String? = null,
        icon: String? = null,
        sortOrder: Int = 0,
    ) = Category(
        id = id, name = name, kind = kind, parentId = parentId,
        colour = colour, icon = icon, sortOrder = sortOrder,
    )

    /**
     * Issue 304, finding 4915993911: the screen applied an edit as up to three writes, so a move
     * the tree refused left the rename committed. One edit is one write, and nothing lands unless
     * everything about it is allowed.
     */
    @Test
    fun `an edit whose move is refused leaves the category exactly as it was`() {
        val repo = repo(
            category("food", name = "Food", parentId = "life"),
            category("life", name = "Life"),
            category("salary", name = "Salary", kind = CategoryKind.INCOME),
        )
        assertFailsWith<IllegalArgumentException> {
            // A rename, a move under a category of another kind, and a new colour, all at once.
            EditCategory(repo)("food", "Groceries", "salary", "#1B5E9E", "basket")
        }
        val after = repo.readStored().categories.getValue("food")
        assertEquals("Food", after.name, "the refused edit must not leave the rename behind")
        assertEquals("life", after.parentId)
        assertEquals(null, after.colour)
        assertEquals(null, after.icon)
    }

    @Test
    fun `an edit that is allowed applies the name, the place, the colour and the icon in one write`() {
        val repo = repo(
            category("food", name = "Food", parentId = "life"),
            category("life", name = "Life"),
            category("home", name = "Home"),
        )
        val updated = EditCategory(repo)("food", "  Groceries  ", "home", "#1b5e9e", "basket")
        assertEquals("Groceries", updated.name)
        assertEquals("home", updated.parentId)
        assertEquals("#1B5E9E", updated.colour, "the stored colour is canonical")
        assertEquals("basket", updated.icon)
        assertEquals(updated, repo.readStored().categories.getValue("food"), "and the stored row is the one returned")
    }

    @Test
    fun `a rename trims the name and changes nothing else about the category`() {
        val repo = repo(category("food", name = "Food", colour = "#1B5E9E", icon = "basket", sortOrder = 3))
        val renamed = RenameCategory(repo)("food", "  Groceries  ")

        assertEquals("Groceries", renamed.name)
        assertEquals("#1B5E9E", renamed.colour)
        assertEquals("basket", renamed.icon)
        assertEquals(3, renamed.sortOrder)
        assertEquals(CategoryKind.EXPENSE, renamed.kind)
        assertEquals("Groceries", repo.categories.getValue("food").name)
    }

    @Test
    fun `a rename refuses a blank name and leaves the stored one alone`() {
        val repo = repo(category("food", name = "Food"))
        assertFailsWith<IllegalArgumentException> { RenameCategory(repo)("food", "   ") }
        assertEquals("Food", repo.categories.getValue("food").name)
    }

    @Test
    fun `a rename of a category that is not there is refused rather than creating one`() {
        val repo = repo(category("food"))
        assertFailsWith<IllegalArgumentException> { RenameCategory(repo)("missing", "Anything") }
        assertEquals(setOf("food"), repo.categories.keys)
    }

    @Test
    fun `any hex value is stored, canonicalised, not only the shipped palette`() {
        val repo = repo(category("food"))
        // #12ab34 is not on the palette: free entry is the Owner's rule, so it is a colour.
        val updated = SetCategoryAppearance(repo)("food", "#12ab34", null)
        assertEquals("#12AB34", updated.colour)
        assertEquals("#12AB34", repo.categories.getValue("food").colour)
    }

    @Test
    fun `a value that is not a colour is refused and the stored colour is untouched`() {
        val repo = repo(category("food", colour = "#1B5E9E"))
        listOf("1B5E9E", "#12345", "#GGGGGG", "blue", "#1234567").forEach { bad ->
            assertFailsWith<IllegalArgumentException>("$bad should be refused") {
                SetCategoryAppearance(repo)("food", bad, null)
            }
        }
        assertEquals("#1B5E9E", repo.categories.getValue("food").colour)
    }

    @Test
    fun `clearing the colour returns the category to the kind default`() {
        val repo = repo(category("food", colour = "#1B5E9E"))
        val cleared = SetCategoryAppearance(repo)("food", null, null)
        assertNull(cleared.colour)
        assertNull(repo.categories.getValue("food").colour)
    }

    @Test
    fun `an icon outside the shipped set is refused and a shipped one is stored`() {
        val repo = repo(category("food"))
        assertFailsWith<IllegalArgumentException> { SetCategoryAppearance(repo)("food", null, "unicorn") }
        assertNull(repo.categories.getValue("food").icon)

        val shipped = SetCategoryAppearance(repo)("food", null, "basket")
        assertEquals("basket", shipped.icon)
    }

    @Test
    fun `a reorder rewrites the group densely in the order given`() {
        val repo = repo(
            category("a", sortOrder = 0),
            category("b", sortOrder = 1),
            category("c", sortOrder = 2),
        )
        val reordered = ReorderCategories(repo)(null, listOf("c", "a", "b"))

        assertEquals(listOf("c", "a", "b"), reordered.map { it.id })
        assertEquals(listOf(0, 1, 2), reordered.map { it.sortOrder })
        assertEquals(0, repo.categories.getValue("c").sortOrder)
        assertEquals(2, repo.categories.getValue("b").sortOrder)
    }

    @Test
    fun `a reorder that leaves a sibling out is refused rather than applied to the rest`() {
        val repo = repo(
            category("a", sortOrder = 0),
            category("b", sortOrder = 1),
            category("c", sortOrder = 2),
        )
        assertFailsWith<IllegalArgumentException> { ReorderCategories(repo)(null, listOf("b", "a")) }
        assertEquals(listOf(0, 1, 2), listOf("a", "b", "c").map { repo.categories.getValue(it).sortOrder })
    }

    @Test
    fun `a reorder that names a category twice is refused`() {
        val repo = repo(category("a"), category("b"))
        assertFailsWith<IllegalArgumentException> { ReorderCategories(repo)(null, listOf("a", "a")) }
    }

    @Test
    fun `a reorder cannot reach into another parent's group`() {
        val repo = repo(
            category("parent"),
            category("child", parentId = "parent"),
            category("other"),
        )
        assertFailsWith<IllegalArgumentException> {
            ReorderCategories(repo)(null, listOf("parent", "child"))
        }
    }

    @Test
    fun `an empty reorder is refused`() {
        val repo = repo(category("a"))
        assertFailsWith<IllegalArgumentException> { ReorderCategories(repo)(null, emptyList()) }
    }

    @Test
    fun `tree order reads stored order first and name second`() {
        val ordered = listOf(
            category("z", name = "Zebra", sortOrder = 0),
            category("a", name = "Apple", sortOrder = 1),
            category("b", name = "Bread", sortOrder = 1),
        ).inTreeOrder()

        assertEquals(listOf("z", "a", "b"), ordered.map { it.id })
    }

    @Test
    fun `the tree reads parents before their children and each level in tree order`() {
        val all = listOf(
            category("food", name = "Food", sortOrder = 1),
            category("home", name = "Home", sortOrder = 0),
            category("market", name = "Market", parentId = "food", sortOrder = 0),
            category("cafe", name = "Cafe", parentId = "food", sortOrder = 1),
        )
        assertEquals(listOf("home", "food", "market", "cafe"), all.treeDepthFirst().map { it.id })
    }

    @Test
    fun `tree order keeps a child under its parent when sibling orders overlap`() {
        // sortOrder is local to siblings. Travel sits before Food at the top level, and Food's
        // leaves carry the low orders, so sorting the flat list put Food's leaves ahead of Food
        // and ahead of Travel's own child (issue 304, findings 4915993817 and 4915993925).
        val all = listOf(
            category("food", name = "Food", sortOrder = 1),
            category("travel", name = "Travel", sortOrder = 0),
            category("dining", name = "Dining", parentId = "food", sortOrder = 0),
            category("market", name = "Market", parentId = "food", sortOrder = 1),
            category("flights", name = "Flights", parentId = "travel", sortOrder = 0),
        )
        assertEquals(
            listOf("travel", "flights", "food", "dining", "market"),
            all.treeDepthFirst().map { it.id },
        )
        // And the old flat sort is what the findings said it was, so this test would have failed.
        assertEquals(
            listOf("dining", "flights", "travel", "food", "market"),
            all.inTreeOrder().map { it.id },
        )
    }

    @Test
    fun `a parent cycle is bounded instead of recursing forever`() {
        val cyclic = listOf(
            category("a", parentId = "b"),
            category("b", parentId = "a"),
        )
        // Neither is reachable from the top level, so the walk simply finds nothing to draw.
        assertEquals(emptyList(), cyclic.treeDepthFirst().map { it.id })
    }

    @Test
    fun `colour flows from the parent to a sub-category that has none of its own`() {
        val all = listOf(
            category("food", colour = "#1B5E9E"),
            category("market", parentId = "food"),
            category("cafe", parentId = "food", colour = "#B3261E"),
        )
        assertEquals("#1B5E9E", all.effectiveColour(all.byId("food")))
        assertEquals("#1B5E9E", all.effectiveColour(all.byId("market")))
        // A sub-category with its own colour breaks away from the folder's.
        assertEquals("#B3261E", all.effectiveColour(all.byId("cafe")))
    }

    @Test
    fun `a grandchild with no colour takes the nearest ancestor that has one`() {
        val all = listOf(
            category("food", colour = "#1B5E9E"),
            category("market", parentId = "food"),
            category("bakery", parentId = "market"),
        )
        assertEquals("#1B5E9E", all.effectiveColour(all.byId("bakery")))
    }

    @Test
    fun `with no colour anywhere the kind default is used`() {
        val all = listOf(category("food"), category("salary", kind = CategoryKind.INCOME))
        assertEquals(CategoryKind.EXPENSE.defaultColour(), all.effectiveColour(all.byId("food")))
        assertEquals(CategoryKind.INCOME.defaultColour(), all.effectiveColour(all.byId("salary")))
    }

    @Test
    fun `a label on a colour is black or white, whichever reads better`() {
        assertEquals("#1A1A1A", CategoryColours.onColour("#FFFFFF"))
        assertEquals("#FFFFFF", CategoryColours.onColour("#000000"))
        assertEquals("#FFFFFF", CategoryColours.onColour("#1B5E9E"))
        assertEquals("#1A1A1A", CategoryColours.onColour("#FFE066"))
    }

    @Test
    fun `contrast is the WCAG ratio, so black on white is 21`() {
        assertEquals(21.0, CategoryColours.contrast("#000000", "#FFFFFF"), 0.01)
        assertEquals(1.0, CategoryColours.contrast("#123456", "#123456"), 0.01)
    }

    @Test
    fun `a colour too close to the surface is marked for an outline instead of being rewritten`() {
        // Near-white on the light surface: unreadable as a mark, so the screen outlines it.
        assertTrue(CategoryColours.needsOutlineOnLightSurface("#F5F3F0"))
        assertFalse(CategoryColours.needsOutlineOnLightSurface("#1B5E9E"))
        // Near-black on the dark surface gets the same treatment.
        assertTrue(CategoryColours.needsOutlineOnDarkSurface("#161616"))
        assertFalse(CategoryColours.needsOutlineOnDarkSurface("#FFE066"))
    }

    @Test
    fun `a new category lands at the end of its sibling group`() {
        val repo = repo(
            category("a", sortOrder = 0),
            category("b", sortOrder = 7),
            category("child", parentId = "a", sortOrder = 4),
        )
        val created = AddCategory(repo)("Snacks", CategoryKind.EXPENSE)
        assertEquals(8, created.sortOrder)

        val child = AddCategory(repo)("Bakery", CategoryKind.EXPENSE, parentId = "a")
        assertEquals(5, child.sortOrder)
    }

    @Test
    fun `the seeded set is numbered in the order it is listed`() {
        val repo = FakeLedgerRepository()
        val seeded = SeedDefaultCategories(repo).invoke { it.name }
        assertEquals(seeded.indices.toList(), seeded.map { it.sortOrder })
    }

    @Test
    fun `a sixth level is refused, so nothing can be added below the fifth`() {
        val repo = repo(
            category("folder"),
            category("parent", parentId = "folder"),
            category("sub", parentId = "parent"),
            category("subsub", parentId = "sub"),
            category("subsubsub", parentId = "subsub"),
        )
        assertFailsWith<IllegalArgumentException> {
            AddCategory(repo)("too deep", CategoryKind.EXPENSE, parentId = "subsubsub")
        }
        assertEquals(5, repo.categories.size)
    }

    @Test
    fun `five levels are allowed, and each one is a level deeper than its parent`() {
        // The first four levels are fixtures; the fifth is created through AddCategory, because
        // that is the guard the claim is about. A test on fixtures alone would still pass if the
        // creation guard started refusing a fifth level (issue 304, finding 4915994016).
        val repo = repo(
            category("folder"),
            category("parent", parentId = "folder"),
            category("sub", parentId = "parent"),
            category("subsub", parentId = "sub"),
        )
        val fifth = AddCategory(repo)("Level five", CategoryKind.EXPENSE, parentId = "subsub")

        assertEquals(4, categoryDepth(repo.categories.values, fifth.id))
        assertEquals(fifth, repo.categories.getValue(fifth.id), "and it is the stored row")
        assertEquals(listOf(0, 1, 2, 3, 4), listOf("folder", "parent", "sub", "subsub", fifth.id)
            .map { categoryDepth(repo.categories.values, it) })
        // And the boundary is a boundary: one more is refused.
        assertFailsWith<IllegalArgumentException> {
            AddCategory(repo)("Level six", CategoryKind.EXPENSE, parentId = fifth.id)
        }
    }

    @Test
    fun `a parent under a folder and a sub under a parent are both allowed`() {
        val repo = repo(category("folder"))
        val parent = AddCategory(repo)("Parent", CategoryKind.EXPENSE, parentId = "folder")
        val sub = AddCategory(repo)("Sub", CategoryKind.EXPENSE, parentId = parent.id)
        assertEquals(1, categoryDepth(repo.categories.values, parent.id))
        assertEquals(2, categoryDepth(repo.categories.values, sub.id))
    }

    @Test
    fun `a move under another parent lands at the end of its new sibling group`() {
        val repo = repo(
            category("folder"),
            category("parent", parentId = "folder"),
            category("other", sortOrder = 0),
            category("last", sortOrder = 5),
        )
        val moved = MoveCategory(repo)("other", "parent")
        assertEquals("parent", moved.parentId)
        assertEquals(0, moved.sortOrder)
    }

    @Test
    fun `a move that would make a sixth level is refused and nothing changes`() {
        val repo = repo(
            category("folder"),
            category("parent", parentId = "folder"),
            category("sub", parentId = "parent"),
            category("subsub", parentId = "sub"),
            category("subsubsub", parentId = "subsub"),
            category("loose"),
        )
        assertFailsWith<IllegalArgumentException> { MoveCategory(repo)("loose", "subsubsub") }
        assertNull(repo.categories.getValue("loose").parentId)
    }

    @Test
    fun `a move is refused when the subtree would not fit, even though the category itself would`() {
        // "holder" would sit at depth 3, which is allowed on its own. Its child and grandchild
        // travel with it and the grandchild would land at depth 5, so only the subtree-height
        // check can refuse this. The test above is refused earlier, by the destination depth, and
        // would still pass with the subtree check removed (issue 304, finding 4915994036).
        val repo = repo(
            category("folder"),
            category("parent", parentId = "folder"),
            category("sub", parentId = "parent"),
            category("holder"),
            category("kid", parentId = "holder"),
            category("grandkid", parentId = "kid"),
        )
        assertFailsWith<IllegalArgumentException> { MoveCategory(repo)("holder", "sub") }
        assertNull(repo.categories.getValue("holder").parentId)
    }

    @Test
    fun `a move under itself or its own descendant is refused`() {
        val repo = repo(
            category("folder"),
            category("parent", parentId = "folder"),
            category("sub", parentId = "parent"),
        )
        assertFailsWith<IllegalArgumentException> { MoveCategory(repo)("parent", "parent") }
        assertFailsWith<IllegalArgumentException> { MoveCategory(repo)("folder", "sub") }
        assertEquals("folder", repo.categories.getValue("parent").parentId)
    }

    @Test
    fun `a move between kinds is refused`() {
        val repo = repo(
            category("folder"),
            category("salary", kind = CategoryKind.INCOME),
        )
        assertFailsWith<IllegalArgumentException> { MoveCategory(repo)("salary", "folder") }
    }

    @Test
    fun `a category whose subtree would not fit is refused rather than clamped`() {
        val repo = repo(
            category("folder"),
            category("parent", parentId = "folder"),
            category("sub", parentId = "parent"),
            category("subsub", parentId = "sub"),
            category("subsubsub", parentId = "subsub"),
            category("holder"),
            category("holderChild", parentId = "holder"),
            category("holderGrandchild", parentId = "holderChild"),
        )
        // Under subsubsub, holder would sit at level 5 and its grandchild at level 7.
        assertFailsWith<IllegalArgumentException> { MoveCategory(repo)("holder", "subsubsub") }
        assertNull(repo.categories.getValue("holder").parentId)
    }

    @Test
    fun `a reorder of the expense roots works with income roots in the same top level`() {
        // The top level mixes kinds, and the screen reorders the kind it is showing.
        val repo = repo(
            category("food", kind = CategoryKind.EXPENSE, sortOrder = 0),
            category("travel", kind = CategoryKind.EXPENSE, sortOrder = 1),
            category("salary", kind = CategoryKind.INCOME, sortOrder = 0),
        )
        val reordered = ReorderCategories(repo)(null, listOf("travel", "food"))
        assertEquals(listOf("travel", "food"), reordered.map { it.id })
        assertEquals(0, repo.categories.getValue("travel").sortOrder)
        assertEquals(1, repo.categories.getValue("food").sortOrder)
        // The income root is not part of that group and keeps its own order.
        assertEquals(0, repo.categories.getValue("salary").sortOrder)
    }
}
