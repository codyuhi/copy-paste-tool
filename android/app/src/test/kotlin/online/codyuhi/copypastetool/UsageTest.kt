package online.codyuhi.copypastetool

import online.codyuhi.copypastetool.data.db.ButtonEntity
import online.codyuhi.copypastetool.data.db.SectionEntity
import online.codyuhi.copypastetool.data.model.Usage
import online.codyuhi.copypastetool.data.model.UsageItem
import online.codyuhi.copypastetool.data.model.UsageState
import online.codyuhi.copypastetool.data.model.UsageTotals
import online.codyuhi.copypastetool.data.repository.SectionWithButtons
import online.codyuhi.copypastetool.domain.mostUsedSnippets
import online.codyuhi.copypastetool.domain.recentSnippets
import online.codyuhi.copypastetool.domain.searchSections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class UsageTest {
    private val phone = UsageState("phone", userId = "u", epoch = 0).recorded("a", 10).recorded("a", 20)

    @Test
    fun addsOtherDevicesAndKeepsCopiesMadeDuringTheUpload() {
        val now = phone.recorded("a", 30).recorded("b", 40)
        val synced = now.synced(phone, UsageTotals(0, listOf(UsageItem("a", 5, 25), UsageItem("c", 1, 5))))
        assertEquals(mapOf("a" to Usage(6, 30), "b" to Usage(1, 40), "c" to Usage(1, 5)), synced.totals)
        // The same exchange again counts nothing twice.
        val again = synced.synced(synced, UsageTotals(0, listOf(UsageItem("a", 6, 30), UsageItem("b", 1, 40), UsageItem("c", 1, 5))))
        assertEquals(synced.totals, again.totals)
    }

    @Test
    fun dropsTotalsFromBeforeAClearOnAnotherDevice() {
        val synced = phone.recorded("a", 30).synced(phone, UsageTotals(1, listOf(UsageItem("b", 2, 50))))
        assertEquals(mapOf("a" to Usage(1, 30), "b" to Usage(2, 50)), synced.totals)
        assertEquals(1L, synced.epoch)
        // An answer to an upload from before a local clear is ignored.
        val cleared = phone.copy(epoch = 2, own = emptyMap())
        assertSame(cleared, cleared.synced(phone, UsageTotals(0, listOf(UsageItem("a", 2, 20)))))
    }

    @Test
    fun anotherAccountStartsEmpty() {
        assertSame(phone, phone.forUser("u") { "new" })
        assertEquals(UsageState("new", userId = "v"), phone.forUser("v") { "new" })
        val signedOut = UsageState("phone").recorded("a", 1)
        assertEquals(signedOut.own, signedOut.forUser("u") { "new" }.own)
    }

    private fun button(name: String, text: String = "text") = ButtonEntity(sectionId = 0, buttonName = name, pasteValue = text, uid = name)
    private fun section(name: String, vararg buttons: ButtonEntity) = SectionWithButtons(SectionEntity(name = name), buttons.toList())

    /** The web has the same case in App.usage.test.jsx. */
    @Test
    fun ordersEqualMatchesByUsage() {
        val sections = listOf(
            section("One", button("log a"), button("x", "log"), button("log b")),
            section("Two", button("log c")),
            section("Three", button("other"))
        )
        val usage = mapOf("log b" to Usage(2, 5), "x" to Usage(9, 1), "log c" to Usage(2, 7))
        assertEquals(
            listOf(listOf("log c"), listOf("log b", "log a", "x")),
            searchSections(sections, "log", usage).map { s -> s.buttons.map { it.uid } }
        )
        val all = sections.flatMap { it.buttons }
        assertEquals(listOf("x", "log c", "log b"), mostUsedSnippets(all, usage).map { it.uid })
        assertEquals(listOf("log c", "log b", "x"), recentSnippets(all, usage).map { it.uid })
    }
}
