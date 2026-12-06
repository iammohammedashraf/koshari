package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.plans.Person
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-060 people as the screen drives them: add, rename and file a person against the real store, the
 * grouping the list shows, and a refusal that writes nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class PeopleFlowTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val dbName = "people-flow-test.db"
    private var db: KoshariDatabase? = null

    @Before fun clean() { ctx.deleteDatabase(dbName) }
    @After fun tearDown() { db?.close(); ctx.deleteDatabase(dbName) }

    private fun store(): LedgerStore {
        val d = Room.databaseBuilder(ctx, KoshariDatabase::class.java, dbName).allowMainThreadQueries().build()
        db = d
        return LedgerStore(d)
    }

    @Test
    fun `a person is added, renamed and filed, and the list groups them`() {
        val s = store()
        val sara = PeopleFlow.add(s, "  Sara  ", "Family")
        assertTrue(sara is PersonOutcome.Saved)
        assertEquals("Sara", (sara as PersonOutcome.Saved).person.name)
        PeopleFlow.add(s, "Omar", null)
        PeopleFlow.add(s, "Nour", "family")

        val groups = PeopleFlow.groups(PeopleFlow.everyone(s))
        // "Family" and "family" are one folder, shown with the spelling that sorts first; the
        // people who were never filed are a heading of their own, after the folders.
        assertEquals(listOf("Family", null), groups.map { it.folder })
        assertEquals(listOf("Nour", "Sara"), groups.first().people.map { it.name })
        assertEquals(listOf("Omar"), groups.last().people.map { it.name })

        val renamed = PeopleFlow.rename(s, sara.person.id, "Sara Ahmed")
        assertEquals("Sara Ahmed", (renamed as PersonOutcome.Saved).person.name)
        val filed = PeopleFlow.file(s, sara.person.id, "Friends")
        assertEquals("Friends", (filed as PersonOutcome.Saved).person.folder)
        // Filing with a blank label files them nowhere rather than under a nameless folder.
        val unfiled = PeopleFlow.file(s, sara.person.id, "   ")
        assertNull((unfiled as PersonOutcome.Saved).person.folder)
        assertEquals(3, PeopleFlow.everyone(s).size)
    }

    @Test
    fun `a refusal writes nothing`() {
        val s = store()
        assertEquals(PersonOutcome.Refused(PeopleError.NAME_BLANK), PeopleFlow.add(s, "   ", null))
        assertEquals(
            PersonOutcome.Refused(PeopleError.NAME_TOO_LONG),
            PeopleFlow.add(s, "x".repeat(Person.NAME_MAX_LENGTH + 1), null),
        )
        assertEquals(
            PersonOutcome.Refused(PeopleError.FOLDER_TOO_LONG),
            PeopleFlow.add(s, "Sara", "f".repeat(Person.FOLDER_MAX_LENGTH + 1)),
        )
        assertTrue(PeopleFlow.everyone(s).isEmpty())
        // Renaming someone who is not there is refused, and creates nobody.
        assertEquals(PersonOutcome.Refused(PeopleError.REFUSED), PeopleFlow.rename(s, "per-ghost", "Nobody"))
        assertTrue(PeopleFlow.everyone(s).isEmpty())
    }
}
