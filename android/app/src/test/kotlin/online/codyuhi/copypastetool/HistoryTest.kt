package online.codyuhi.copypastetool

import kotlinx.serialization.json.Json
import online.codyuhi.copypastetool.data.model.HistoryItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class HistoryTest {
    @Test
    fun readsServerItems() {
        val items = Json.decodeFromString<HistoryItems>(
            """{"items":[
            {"id":"1","kind":"section","sectionName":"Work","snippets":[],"createdAt":"2027-01-01T10:00:00.123Z","expiresAt":"2027-01-08T10:00:00.123Z"},
            {"id":"2","kind":"version","sectionName":"Work","snippets":[{"id":"a","buttonName":"Hi","pasteValue":"old"}],"createdAt":"2027-01-01T10:00:00Z","expiresAt":"2027-01-08T10:00:00Z"}]}"""
        ).items
        assertEquals(listOf("Work", "Hi"), items.map { it.title })
        assertTrue(items[0].isSection && items[1].isVersion)
        assertEquals(Duration.ofDays(7), Duration.between(Instant.parse(items[0].createdAt), Instant.parse(items[0].expiresAt)))
    }
}
