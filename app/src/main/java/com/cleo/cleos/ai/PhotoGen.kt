package com.cleo.cleos.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What the TA wants a picture of. */
enum class PhotoSubject(val label: String) {
    /** The TA themself. */
    Self("TA 的照片"),
    /** The person. */
    User("你的照片"),
    /** Both of them in one picture. */
    Together("你们的合照"),
    /** Anything else: no face in it is locked, and no reference is sent. */
    Other("一张画面");

    companion object {
        fun parse(raw: String?): PhotoSubject? = entries.firstOrNull { it.name.equals(raw?.trim(), true) }
    }
}

/** The shape of the picture. Said in words: services disagree on which sizes they take. */
enum class PhotoShot(val words: String) {
    Portrait("竖构图 2:3"), Square("方形 1:1"), Landscape("横构图 3:2");

    companion object {
        fun parse(raw: String?): PhotoShot = entries.firstOrNull { it.name.equals(raw?.trim(), true) } ?: Portrait
    }
}

/** The service would not make the picture. [code] is its HTTP status. */
class PhotoServiceFail(val code: Int, message: String) : Exception(message)

/**
 * The decisions of generating a picture, with nothing that talks to a network: which faces a
 * picture is locked to, what is asked of the service, and where the picture is in its answer.
 */
object PhotoGen {
    const val SCENE_MAX = 600
    const val SOURCE = "TA 生成的照片"

    /**
     * Who is in the picture and whose references lock their faces. [ta] and [user] are the
     * file names uploaded as looks. Null with [why] when a face that should be locked has no
     * reference yet: a picture of someone with the wrong face is worse than none.
     */
    class Faces(val ta: List<String>, val user: List<String>) {
        val all: List<String> get() = ta + user
        val empty: Boolean get() = all.isEmpty()
    }

    fun faces(subject: PhotoSubject, ta: List<String>, user: List<String>): Pair<Faces?, String?> = when (subject) {
        PhotoSubject.Self -> if (ta.isEmpty()) null to "TA" else Faces(ta, emptyList()) to null
        PhotoSubject.User -> if (user.isEmpty()) null to "你" else Faces(emptyList(), user) to null
        PhotoSubject.Together -> when {
            ta.isEmpty() && user.isEmpty() -> null to "TA 和你"
            ta.isEmpty() -> null to "TA"
            user.isEmpty() -> null to "你"
            else -> Faces(ta, user) to null
        }
        // Nobody's face is locked: nothing of either look leaves the phone for this picture.
        PhotoSubject.Other -> Faces(emptyList(), emptyList()) to null
    }

    /** One scene, cleaned: no claim of whose face it is, nothing absurdly long. */
    fun scene(raw: String?): String = raw.orEmpty().trim().take(SCENE_MAX)

    fun valid(raw: String): Boolean = raw.trim().length >= 2

    /** The words given to the service. References are numbered in the order they are sent. */
    fun prompt(subject: PhotoSubject, shot: PhotoShot, scene: String, faces: Faces): String = buildString {
        append("生成一张照片，").append(shot.words).append('。')
        append("画面风格跟随参考图：参考图是插画就画成同样的插画，是实拍就画成实拍。")
        when (subject) {
            PhotoSubject.Self, PhotoSubject.User -> {
                val n = faces.all.size
                append("参考图 1–$n 是同一个人，照片的主角必须是这个人：严格保持参考图里的脸型、五官、发型发色和画风，")
                append("不要美化、不要换成另一个人。参考图只用来确定长相，背景、姿势、服装和表情以下面的描述为准。")
            }
            PhotoSubject.Together -> {
                val a = faces.ta.size
                val b = faces.user.size
                append("参考图 1–$a 是甲，参考图 ${a + 1}–${a + b} 是乙。照片里是这两个人同框：")
                append("各自严格保持参考图里的脸型、五官、发型发色和画风，不要把两人的脸弄混，也不要换成别人。")
                append("参考图只用来确定长相，背景、姿势、服装和表情以下面的描述为准。")
            }
            PhotoSubject.Other -> append("画面里不要照搬任何参考人物的长相。")
        }
        append("画面内容：").append(scene).append('。')
        append("画面里不要出现文字、水印或边框。")
    }

    /**
     * The pixel size asked of the service for a shape: the sizes gpt-image takes. Services
     * whose models take no size, or other sizes, refuse the request and are asked again without.
     */
    fun size(shot: PhotoShot): String = when (shot) {
        PhotoShot.Portrait -> "1024x1536"
        PhotoShot.Square -> "1024x1024"
        PhotoShot.Landscape -> "1536x1024"
    }

    /** True when a form was refused as written, and one thing less in it may be taken. */
    fun refusedForm(code: Int): Boolean = code == 400 || code == 415 || code == 422

    /** Where a request may live under an address: as typed, then under /v1 for one typed without it. */
    fun addresses(base: String, path: String): List<String> {
        val b = base.trim().trimEnd('/').removeSuffix("/chat/completions")
        return (listOf("$b/$path") + if (b.endsWith("/v1") || b.endsWith("/v1/")) emptyList() else listOf("$b/v1/$path")).distinct()
    }

    /** True when the address simply has no such route, and another may. */
    fun wrongAddress(code: Int): Boolean = code == 404 || code == 405

    /** One line for the person, from the status and what the service said. */
    fun reason(code: Int, body: String): String {
        val said = body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val brief = Regex("\\s+").replace(said, " ").take(160)
        val head = when (code) {
            401 -> "Key 不对或没填"
            403 -> "这个 Key 没有权限，或内容被拒绝"
            404, 405 -> "这个地址没有生图接口"
            413 -> "参考图太大"
            429 -> "额度用完了，或请求太频繁"
            in 500..599 -> "生图服务出错"
            else -> "生图服务没接受这次请求"
        }
        return if (brief.isEmpty()) "$head（HTTP $code）" else "$head（HTTP $code）：$brief"
    }

    /**
     * The picture in an answer, in whatever shape the service put it: a data URL, bare Base64
     * in b64_json, or an https address. Null when there is none.
     */
    fun picture(body: JsonObject): String? {
        for (item in (body["data"] as? JsonArray).orEmpty()) {
            val o = item as? JsonObject ?: continue
            (o["b64_json"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }?.let { return "data:image/png;base64,$it" }
            url(o["url"])?.let { return it }
        }
        val message = ((body["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
        for (item in ((message?.get("images") ?: body["images"]) as? JsonArray).orEmpty()) {
            val o = item as? JsonObject ?: continue
            val inline = (o["b64_json"] ?: o["image_base64"] ?: o["base64"]) as? JsonPrimitive
            inline?.content?.takeIf { it.isNotBlank() }?.let { return "data:image/png;base64,$it" }
            url(o["image_url"] ?: o["url"])?.let { return it }
        }
        (body["content"] as? JsonArray)?.let { carried(it) }?.let { return it }
        when (val content = message?.get("content")) {
            is JsonArray -> carried(content)?.let { return it }
            is JsonPrimitive -> content.content.trim().takeIf { it.startsWith("data:image/") || (it.startsWith("https://") && it.length < 4000) }
                ?.let { return it }
            else -> Unit
        }
        return null
    }

    /** The picture among a message's parts: a link, or carried in the part itself. */
    private fun carried(parts: JsonArray): String? {
        for (part in parts) {
            val o = part as? JsonObject ?: continue
            url(o["image_url"] ?: o["url"])?.let { return it }
            if ((o["type"] as? JsonPrimitive)?.content == "image") {
                val type = (o["mimeType"] as? JsonPrimitive)?.content
                val data = (o["data"] as? JsonPrimitive)?.content
                if (type != null && !data.isNullOrEmpty()) mime("data:$type;base64,")?.let { return "data:$it;base64,$data" }
            }
        }
        return null
    }

    private fun url(e: JsonElement?): String? {
        val raw = when (e) {
            is JsonPrimitive -> e.content
            is JsonObject -> (e["url"] as? JsonPrimitive)?.content
            else -> null
        } ?: return null
        val t = raw.trim()
        return when {
            t.startsWith("data:image/") -> t
            t.startsWith("https://") -> t
            else -> null
        }
    }

    /** The MIME type of a data URL's picture, if it is one this app can show. */
    fun mime(dataUrl: String): String? = Regex("^data:(image/(?:png|jpeg|jpg|webp));base64,").find(dataUrl)?.groupValues?.get(1)
        ?.replace("image/jpg", "image/jpeg")

    fun bytes(dataUrl: String): ByteArray? = runCatching {
        val comma = dataUrl.indexOf(',')
        if (comma < 0) null else java.util.Base64.getDecoder().decode(dataUrl.substring(comma + 1))
    }.getOrNull()

    /** Base64 of a saved picture as the inline image part a tool result carries. */
    fun inline(bytes: ByteArray, mime: String): JsonObject = buildJsonObject {
        putJsonArray("content") {
            add(buildJsonObject {
                put("type", "image")
                put("mimeType", mime)
                put("data", java.util.Base64.getEncoder().encodeToString(bytes))
            })
        }
    }

    /** [file]'s type from its name: every picture in ImageStore is written as one of these. */
    /** The type a picture's first bytes say it is; services label their answers loosely. */
    fun sniff(bytes: ByteArray): String? = when {
        bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte() -> "image/png"
        bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> "image/jpeg"
        bytes.size >= 12 && bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() && bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte() -> "image/webp"
        else -> null
    }

    fun mimeOf(file: String): String? = when (file.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        else -> null
    }

    /** One line for the chat and the model: what the picture is, without the whole scene. */
    fun label(subject: PhotoSubject, scene: String): String = subject.label + "：" + scene.take(30)
}
