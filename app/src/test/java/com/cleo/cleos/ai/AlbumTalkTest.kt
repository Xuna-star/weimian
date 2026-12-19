package com.cleo.cleos.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** What the album tools say: the listing, what was picked to look at, and what was not there. */
class AlbumTalkTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = 1_700_000_000_000L

    private fun photo(id: Long, caption: String = "", at: Long = now - 86_400_000L) = AlbumPhoto(id, "$id.jpg", caption, at)

    @Test fun anEmptyAlbumSaysSo() {
        assertTrue(AlbumTalk.listing(emptyList(), zone, now).contains("还没有照片"))
    }

    @Test fun theListingNumbersEveryPhotoAndSaysItHasNoPictures() {
        val text = AlbumTalk.listing(listOf(photo(7, "海边"), photo(9)), zone, now)
        assertTrue(text.contains("7｜海边｜昨天"))
        assertTrue(text.contains("9｜没有写说明"))
        assertTrue(text.contains("不是画面"))
    }

    @Test fun theLookTakesAtMostThreeAndSkipsNumbersNotInTheAlbum() {
        val photos = (1L..6L).map { photo(it, "第 $it 张") }
        assertEquals(listOf(2L, 4L, 6L), AlbumTalk.chosen(photos, listOf(2, 4, 6, 1)).map { it.id })
        assertEquals(listOf(3L), AlbumTalk.chosen(photos, listOf(3, 99)).map { it.id })
        assertEquals(listOf(99L), AlbumTalk.missing(photos, listOf(3, 99)))
        assertTrue(AlbumTalk.chosen(photos, listOf(42)).isEmpty())
    }

    @Test fun whatWasLookedAtIsSaidInWords() {
        val text = AlbumTalk.looked(listOf(photo(7, "海边")), zone, now)
        assertTrue(text.contains("7（海边，昨天）"))
        assertFalse(text.contains("没有写说明"))
    }

    @Test fun aCaptionIsTrimmedAndBounded() {
        assertEquals("海边", AlbumTalk.caption("  海边 \n"))
        assertEquals(AlbumTalk.CAPTION_MAX, AlbumTalk.caption("长".repeat(400)).length)
        assertEquals("", AlbumTalk.caption(null))
    }
}
