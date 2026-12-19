package com.cleo.cleos.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.ImageStore
import com.cleo.cleos.data.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Makes a picture of the TA, of the person, of the two of them, or of something else, and
 * hands it to the chat as the tool's picture.
 *
 * It speaks the usual image routes first (/images/edits with the face references, or
 * /images/generations without), then, where the address has neither, the chat route with the
 * references as attachments, which some services answer with a picture. A picture of "other"
 * carries no reference at all: neither face is sent for it.
 *
 * What goes out: the words of the scene, and the references that belong to the picture. The
 * key is the TA's own chat key, unless another address is given for pictures.
 */
class PhotoMaker(
    http: OkHttpClient,
    private val secrets: SecretStore,
    private val images: ImageStore,
    private val prepare: (Request, String, Boolean) -> Request,
    private val allowHttp: suspend (String) -> Boolean = { false },
    /** The TA asking, with the key of the service they chat on. */
    private val ta: suspend (Long) -> ApiEndpoint?,
    private val diagnostic: (String) -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true }
    // A picture takes a while, and so does a service that has to be asked twice.
    private val client = http.newBuilder().callTimeout(180, TimeUnit.SECONDS).readTimeout(170, TimeUnit.SECONDS).build()
    // A picture handed back by address comes from the service's own file host, which is not
    // the address that was configured: fetched apart, and only over https, with no key on it.
    private val downloads = http.newBuilder().callTimeout(60, TimeUnit.SECONDS).readTimeout(50, TimeUnit.SECONDS).build()

    /** One service: where, with which key, and which model makes the picture. */
    private class Service(val base: String, val key: String, val model: String)

    suspend fun run(args: JsonObject?, s: AppSettings, companionId: Long): ToolOutcome {
        val a = args ?: throw ToolFailure("参数不是合法的 JSON 对象，按参数说明重新调用。", "参数写错了")
        val subject = PhotoSubject.parse(ToolArgs.text(a, "subject"))
            ?: throw ToolFailure("subject 要填 self（你自己）、user（对方）、together（你们俩）或 other（别的内容）。", "没说要画谁")
        val scene = PhotoGen.scene(ToolArgs.text(a, "scene"))
        if (!PhotoGen.valid(scene)) throw ToolFailure("scene 要写清楚画面：在哪、做什么、穿什么、什么光线。不用写长相，长相由参考图锁定。", "没写画面")
        val shot = PhotoShot.parse(ToolArgs.text(a, "shot"))
        val (faces, missing) = PhotoGen.faces(subject, s.taLooks[companionId.toString()].orEmpty(), s.userLooks)
        val locked = faces ?: throw ToolFailure(
            "还不能生成：$missing 的外貌参考图还没上传。请对方到「设置 → 能做的事 → 拍照片和生图 → 生图设置」里上传，之后再生。这次没有生成图片，不要说发了照片。",
            "还缺${missing}的外貌参考图",
        )
        val label = PhotoGen.label(subject, scene)
        try {
            val (bytes, mime) = make(s, companionId, shot, PhotoGen.prompt(subject, shot, scene, locked), locked.all)
            return ToolOutcome(
                "Cleos 已在聊天里展示这张生成的图片（$label）。这是按描述生成的图，不是真实拍摄的；你没看到画面，不要描述它的细节。",
                "生成了一张照片",
                imageResult = PhotoGen.inline(bytes, mime),
                imageSource = PhotoGen.SOURCE,
            )
        } catch (e: PhotoServiceFail) {
            throw ToolFailure("生图没有成功：${e.message}。没有发出图片，不要说已经发了。", "${e.message}")
        } catch (e: ToolFailure) {
            throw e
        } catch (e: IOException) {
            throw ToolFailure("连不上生图服务（${e.message ?: e.javaClass.simpleName}）。没有发出图片。", "网络没连上")
        }
    }

    /** Whether pictures can be made at all now: a model, and a service to ask. Sends no reference. */
    suspend fun probe(s: AppSettings, companionId: Long): String {
        val service = service(s, companionId)
        val (bytes, _) = make(s, companionId, PhotoShot.Square, "窗边木桌上的一杯拿铁，午后侧光。", emptyList())
        return "通了：${service.model} 返回了一张图（${(bytes.size / 1024f / 1024f * 10).roundToInt() / 10f} MB）。这次测试没有带上任何外貌参考图。"
    }

    private suspend fun service(s: AppSettings, companionId: Long): Service {
        val model = s.imageModel.trim()
        if (model.isEmpty()) throw ToolFailure("生图还没有配置模型。请对方到「设置 → 能做的事 → 拍照片和生图 → 生图设置」里填生图模型。", "还没填生图模型")
        val own = if (s.imageBaseUrl.isBlank()) ta(companionId) else null
        val base = s.imageBaseUrl.trim().ifEmpty { own?.baseUrl ?: throw ToolFailure("找不到这位 TA 的聊天接口，也不知道该去哪里生图。", "没有接口地址") }
        // The TA's key belongs to the TA's own service; another address has a key of its own.
        val key = if (own != null) own.apiKey else secrets.key(base).orEmpty()
        if (key.isBlank()) throw ToolFailure("生图接口还没有填 API Key。请对方到「设置 → 能做的事 → 拍照片和生图 → 生图设置」里保存这个地址的 Key。", "还没填 Key")
        return Service(base, key, model)
    }

    private suspend fun make(s: AppSettings, companionId: Long, shot: PhotoShot, prompt: String, references: List<String>): Pair<ByteArray, String> {
        val service = service(s, companionId)
        var picture: String? = null
        var route = false
        for (url in PhotoGen.addresses(service.base, if (references.isEmpty()) "images/generations" else "images/edits")) {
            try {
                picture = if (references.isEmpty()) generations(url, service, prompt, shot) else edits(url, service, prompt, references, shot)
                break
            } catch (e: PhotoServiceFail) {
                if (!PhotoGen.wrongAddress(e.code)) throw e
                route = true
            }
        }
        if (picture == null) picture = spoken(service, prompt, references, route)
        return fetched(picture)
    }

    /** Without a reference: the scene, the size, and nothing else. */
    private suspend fun generations(url: String, service: Service, prompt: String, shot: PhotoShot): String? {
        val ask: suspend (Boolean) -> String? = { sized ->
            val body = buildJsonObject {
                put("model", service.model)
                put("prompt", prompt)
                put("n", 1)
                if (sized) put("size", PhotoGen.size(shot))
            }.toString().toRequestBody("application/json".toMediaType())
            PhotoGen.picture(send(url, body, service.key))
        }
        val answer = try {
            ask(true)
        } catch (e: PhotoServiceFail) {
            // A service whose models take no size, or other sizes than these, refuses the field.
            if (!PhotoGen.refusedForm(e.code)) throw e
            ask(false)
        }
        return answer ?: throw PhotoServiceFail(200, "生图服务没有返回图片")
    }

    /** The references go as files, numbered in the order the prompt names them. */
    private suspend fun edits(url: String, service: Service, prompt: String, references: List<String>, shot: PhotoShot): String? {
        val files = references.map { file ->
            val mime = PhotoGen.mimeOf(file) ?: throw ToolFailure("外貌参考图读不出来，请重新上传。没有生成图片。", "参考图读不出来")
            val bytes = withContext(Dispatchers.IO) { images.file(file).takeIf { it.isFile }?.readBytes() }
                ?: throw ToolFailure("外貌参考图读不出来，请重新上传。没有生成图片。", "参考图读不出来")
            Triple(file, mime, bytes)
        }
        /** [field] is what the files go under; [sized] is whether a size is asked for. */
        fun form(field: String, sized: Boolean): RequestBody = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", service.model)
            .addFormDataPart("prompt", prompt)
            .apply { if (sized) addFormDataPart("size", PhotoGen.size(shot)) }
            .apply { files.forEachIndexed { i, (file, mime, bytes) -> addFormDataPart(field, "$i-${file.substringAfterLast('/')}", bytes.toRequestBody(mime.toMediaType())) } }
            .build()
        // Each form after the first differs by one thing: services that want each file under a
        // plain "image" say so by refusing "image[]"; ones whose models take no size refuse that.
        val forms = listOf("image[]" to true, "image" to true, "image[]" to false, "image" to false)
        var answer: String? = null
        for ((i, one) in forms.withIndex()) {
            try {
                answer = PhotoGen.picture(send(url, form(one.first, one.second), service.key))
                break
            } catch (e: PhotoServiceFail) {
                if (!PhotoGen.refusedForm(e.code) || i == forms.lastIndex) throw e
            }
        }
        return answer ?: throw PhotoServiceFail(200, "生图服务没有返回图片")
    }

    /** The chat route: the scene and the references as attachments, answered with a picture. */
    private suspend fun spoken(service: Service, prompt: String, references: List<String>, noRoute: Boolean): String {
        val ask: suspend (Boolean) -> String? = { modalities ->
            val content = buildJsonArray {
                add(buildJsonObject { put("type", "text"); put("text", prompt) })
                for (file in references) {
                    val url = images.dataUrl(file, 1024)
                        ?: throw ToolFailure("外貌参考图读不出来，请重新上传。没有生成图片。", "参考图读不出来")
                    add(buildJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", url) } })
                }
            }
            val body = buildJsonObject {
                put("model", service.model)
                if (modalities) put("modalities", JsonArray(listOf(JsonPrimitive("image"), JsonPrimitive("text"))))
                putJsonArray("messages") { add(buildJsonObject { put("role", "user"); put("content", content) }) }
            }.toString().toRequestBody("application/json".toMediaType())
            var found: String? = null
            for (url in PhotoGen.addresses(service.base, "chat/completions")) {
                try {
                    found = PhotoGen.picture(send(url, body, service.key))
                    break
                } catch (e: PhotoServiceFail) {
                    if (!PhotoGen.wrongAddress(e.code)) throw e
                }
            }
            found
        }
        val answer = try {
            ask(true)
        } catch (e: PhotoServiceFail) {
            // A service that knows the model but not the "modalities" field refuses it as unknown.
            if (e.code != 400) throw e
            ask(false)
        } ?: throw PhotoServiceFail(if (noRoute) 404 else 200, if (noRoute) "这个地址没有生图接口" else "生图服务没有返回图片")
        return answer
    }

    private suspend fun send(url: String, body: RequestBody, key: String): JsonObject {
        val request = prepare(Request.Builder().url(url).header("Authorization", "Bearer $key").post(body).build(), url, allowHttp(url))
        val (code, type, text) = client.fetch(request) { r -> Triple(r.code, r.header("Content-Type").orEmpty(), r.body?.string().orEmpty()) }
        if (code !in 200..299) {
            diagnostic("event=photo_generate_failed failed=true status=$code")
            throw PhotoServiceFail(code, PhotoGen.reason(code, text))
        }
        runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()?.let { return it }
        // A page where the answer should be: given an address without the route, a service's
        // own site answers 200 with its front page. That is the address having no such route,
        // and the next address is worth asking, not a reply that cannot be understood.
        diagnostic("event=photo_generate_page status=$code type=${type.substringBefore(';').take(40)}")
        throw PhotoServiceFail(404, "这个地址没有生图接口（回到的是一个网页）")
    }

    /** The picture's bytes and their real type, small enough for the chat to keep. */
    private suspend fun fetched(picture: String): Pair<ByteArray, String> {
        var bytes: ByteArray
        var said: String?
        if (picture.startsWith("data:")) {
            said = PhotoGen.mime(picture)
            bytes = PhotoGen.bytes(picture) ?: throw ToolFailure("生图服务返回的图片读不出来。没有发出图片。", "图片读不出来")
        } else {
            bytes = downloads.fetch(Request.Builder().url(picture).get().build()) { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                r.body?.bytes() ?: throw IOException("empty")
            }
            said = null
        }
        var mime = PhotoGen.sniff(bytes) ?: said
        if (mime == null || bytes.isEmpty()) throw ToolFailure("生图服务返回的不是能显示的图片。没有发出图片。", "图片格式不支持")
        if (bytes.size > McpImages.MAX_BYTES - 200_000) {
            val (smaller, type) = shrunk(bytes)
            bytes = smaller
            mime = type
        }
        return bytes to mime
    }

    /** A big PNG drawn again as JPEG at the chat's size: what a 2 MB limit is for. */
    private suspend fun shrunk(bytes: ByteArray): Pair<ByteArray, String> = withContext(Dispatchers.IO) {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw ToolFailure("生图服务返回的图片读不出来。没有发出图片。", "图片读不出来")
        try {
            val scale = min(1f, McpImages.MAX_EDGE.toFloat() / maxOf(bitmap.width, bitmap.height))
            val sized = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).roundToInt(), (bitmap.height * scale).roundToInt(), true) else bitmap
            val out = ByteArrayOutputStream()
            sized.compress(Bitmap.CompressFormat.JPEG, 88, out)
            out.toByteArray() to "image/jpeg"
        } finally {
            bitmap.recycle()
        }
    }
}
