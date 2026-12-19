package com.cleo.cleos.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which faces a picture is locked to, what is asked, and where the picture is in the answer. */
class PhotoGenTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun body(text: String) = json.parseToJsonElement(text) as JsonObject

    private fun faces(subject: PhotoSubject, ta: List<String> = listOf("ta1.jpg"), user: List<String> = listOf("me1.jpg")) =
        PhotoGen.faces(subject, ta, user)

    @Test fun aPictureOfTheTaCarriesOnlyTheTa() {
        val (faces, missing) = faces(PhotoSubject.Self)
        assertEquals(listOf("ta1.jpg"), faces!!.all)
        assertNull(missing)
    }

    @Test fun aPictureOfThePersonCarriesOnlyThePerson() {
        val (faces, missing) = faces(PhotoSubject.User)
        assertEquals(listOf("me1.jpg"), faces!!.all)
        assertNull(missing)
    }

    @Test fun aPictureTogetherCarriesTheTaFirstThenThePerson() {
        val (faces, missing) = faces(PhotoSubject.Together, listOf("a.jpg", "b.jpg"), listOf("c.jpg"))
        assertEquals(listOf("a.jpg", "b.jpg", "c.jpg"), faces!!.all)
        assertNull(missing)
    }

    @Test fun anyOtherPictureCarriesNoFaceAtAll() {
        val (faces, missing) = faces(PhotoSubject.Other)
        assertTrue(faces!!.empty)
        assertNull(missing)
    }

    @Test fun aMissingReferenceIsSaidAndNothingIsSent() {
        assertEquals("TA", faces(PhotoSubject.Self, ta = emptyList()).second)
        assertEquals("你", faces(PhotoSubject.User, user = emptyList()).second)
        assertEquals("你", faces(PhotoSubject.Together, user = emptyList()).second)
        assertEquals("TA 和你", faces(PhotoSubject.Together, emptyList(), emptyList()).second)
        assertTrue(faces(PhotoSubject.Other, emptyList(), emptyList()).first!!.empty)
    }

    @Test fun thePromptOfATogetherPictureNumbersBothFaces() {
        val (faces, _) = faces(PhotoSubject.Together, listOf("a.jpg", "b.jpg"), listOf("c.jpg"))
        val prompt = PhotoGen.prompt(PhotoSubject.Together, PhotoShot.Landscape, "在海边散步", faces!!)
        assertTrue(prompt.contains("参考图 1–2 是甲"))
        assertTrue(prompt.contains("参考图 3–3 是乙"))
        assertTrue(prompt.contains("在海边散步"))
        assertTrue(prompt.contains(PhotoShot.Landscape.words))
    }

    @Test fun thePromptOfAnyOtherPictureNamesNoFace() {
        val (faces, _) = faces(PhotoSubject.Other)
        val prompt = PhotoGen.prompt(PhotoSubject.Other, PhotoShot.Portrait, "一杯咖啡", faces!!)
        assertFalse(prompt.contains("参考图 1"))
        assertTrue(prompt.contains("一杯咖啡"))
    }

    @Test fun subjectAndShotAreReadForgivingly() {
        assertEquals(PhotoSubject.Self, PhotoSubject.parse(" Self "))
        assertEquals(PhotoSubject.Together, PhotoSubject.parse("together"))
        assertNull(PhotoSubject.parse("cat"))
        assertEquals(PhotoShot.Square, PhotoShot.parse("square"))
        assertEquals(PhotoShot.Portrait, PhotoShot.parse(null))
    }

    @Test fun theSceneIsTrimmedAndBounded() {
        assertEquals("海边", PhotoGen.scene("  海边 \n"))
        assertEquals(PhotoGen.SCENE_MAX, PhotoGen.scene("长".repeat(900)).length)
        assertTrue(PhotoGen.valid("海边散步"))
        assertFalse(PhotoGen.valid(" 好 "))
    }

    @Test fun anAddressIsTriedAsTypedThenUnderV1() {
        assertEquals(
            listOf("https://s.example/v1/images/edits"),
            PhotoGen.addresses("https://s.example/v1/", "images/edits"),
        )
        assertEquals(
            listOf("https://s.example/images/generations", "https://s.example/v1/images/generations"),
            PhotoGen.addresses("https://s.example", "images/generations"),
        )
        assertEquals(
            listOf("https://s.example/v1/chat/completions"),
            PhotoGen.addresses("https://s.example/v1/chat/completions", "chat/completions"),
        )
    }

    @Test fun aMissingRouteIsWorthAnotherAddressAndOtherFailuresAreNot() {
        assertTrue(PhotoGen.wrongAddress(404))
        assertTrue(PhotoGen.wrongAddress(405))
        assertFalse(PhotoGen.wrongAddress(400))
        assertFalse(PhotoGen.wrongAddress(401))
    }

    @Test fun theSizeFollowsTheShapeAndIsDroppedOnlyWhenTheFormIsRefused() {
        assertEquals("1024x1536", PhotoGen.size(PhotoShot.Portrait))
        assertEquals("1024x1024", PhotoGen.size(PhotoShot.Square))
        assertEquals("1536x1024", PhotoGen.size(PhotoShot.Landscape))
        assertTrue(PhotoGen.refusedForm(400))
        assertTrue(PhotoGen.refusedForm(415))
        assertTrue(PhotoGen.refusedForm(422))
        // No key, no quota, no such route: asking again with less in the form helps nothing.
        assertFalse(PhotoGen.refusedForm(401))
        assertFalse(PhotoGen.refusedForm(404))
        assertFalse(PhotoGen.refusedForm(429))
    }

    @Test fun theReasonSaysWhatTheStatusMeans() {
        assertTrue(PhotoGen.reason(401, "").startsWith("Key 不对"))
        assertTrue(PhotoGen.reason(429, "").contains("额度"))
        assertTrue(PhotoGen.reason(400, "invalid model\nsomething").contains("invalid model"))
        assertTrue(PhotoGen.reason(503, "").contains("HTTP 503"))
    }

    @Test fun thePictureIsFoundInAnImagesAnswer() {
        assertEquals("data:image/png;base64,QUJD", PhotoGen.picture(body("""{"data":[{"b64_json":"QUJD"}]}""")))
        assertEquals("https://cdn.example/a.png", PhotoGen.picture(body("""{"data":[{"url":"https://cdn.example/a.png"}]}""")))
    }

    @Test fun thePictureIsFoundInAChatAnswer() {
        val chat = body("""{"choices":[{"message":{"role":"assistant","images":[{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,QUJD"}}]}}]}""")
        assertEquals("data:image/jpeg;base64,QUJD", PhotoGen.picture(chat))
        val parts = body("""{"choices":[{"message":{"content":[{"type":"image_url","image_url":{"url":"https://cdn.example/b.png"}}]}}]}""")
        assertEquals("https://cdn.example/b.png", PhotoGen.picture(parts))
        val inline = body("""{"choices":[{"message":{"content":[{"type":"image","mimeType":"image/webp","data":"QUJD"}]}}]}""")
        assertEquals("data:image/webp;base64,QUJD", PhotoGen.picture(inline))
    }

    @Test fun noPictureIsNoPicture() {
        assertNull(PhotoGen.picture(body("""{"data":[]}""")))
        assertNull(PhotoGen.picture(body("""{"choices":[{"message":{"content":"好的"}}]}""")))
        // Not a picture this app will fetch: plain http, or some other kind of link.
        assertNull(PhotoGen.picture(body("""{"data":[{"url":"http://cdn.example/a.png"}]}""")))
    }

    @Test fun thePictureAndItsRealTypeAreRead() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0, 1, 2)
        assertEquals("image/png", PhotoGen.sniff(png))
        assertNull(PhotoGen.sniff(byteArrayOf(1, 2, 3, 4)))
        assertArrayEquals(png, PhotoGen.bytes("data:image/png;base64,iVBORwABAg=="))
        assertEquals("image/jpeg", PhotoGen.mime("data:image/jpg;base64,QUJD"))
        assertNull(PhotoGen.mime("data:image/gif;base64,QUJD"))

        val part = PhotoGen.inline(png, "image/png")
        val picture = PhotoGen.picture(part)
        assertEquals(png.toList(), PhotoGen.bytes(picture!!)!!.toList())
    }
}
