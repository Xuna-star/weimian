package com.cleo.cleos.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 叙事卷的解析。服务方的 REST 回 `status` + `items`，MCP 回文本块，两种都必须读得出来，
 * 否则面板就会退回「库里还没有叙事卷」，看着像库里没卷。
 */
class NarrativeTextTest {

    private fun searchBody() = buildJsonObject {
        put("status", "matched")
        put(
            "items",
            JsonArray(
                listOf(
                    buildJsonObject {
                        put("id", "narrative_auto_3e1a")
                        put("title", "翻晴跑调与正名")
                        put("revision", 1)
                        put("status", "active")
                        put("arc_key", "arc:auto:3e1a")
                        put("next_tools", JsonArray(listOf(JsonPrimitive("read_arc_materials"), JsonPrimitive("read_memory"))))
                    },
                ),
            ),
        )
    }

    @Test
    fun restSearchReadsStatusAndItems() {
        val arcs = NarrativeText.arcs(searchBody())
        assertEquals(1, arcs.size)
        val arc = arcs.single()
        assertEquals("narrative_auto_3e1a", arc.id)
        assertEquals("翻晴跑调与正名", arc.title)
        assertEquals("arc:auto:3e1a", arc.arcKey)
        assertEquals("active", arc.status)
        assertEquals("1", arc.revision)
        assertEquals("", arc.body)
    }

    @Test
    fun restSearchWithoutItemsIsNotAnArc() {
        val empty = buildJsonObject { put("status", "matched") }
        assertTrue(NarrativeText.arcs(empty).isEmpty())
    }

    @Test
    fun noMatchingIsAnAnswerNotAFailure() {
        assertTrue(NarrativeText.isNoMatch("No matching Narrative."))
        assertTrue(NarrativeText.isNoMatch("no_match"))
        assertTrue(NarrativeText.isNoMatch("没有匹配的卷"))
        assertFalse(NarrativeText.isNoMatch("翻晴跑调与正名"))
    }

    @Test
    fun mcpTextBlocksSplitOnNarrativeHeaders() {
        val raw = """
            [narrative]
            id: narrative_auto_3e1a
            title: 翻晴跑调与正名
            status: active
            arc_key: arc:auto:3e1a
            body: 那天下午雨停了，走廊里的风是甜的。

            [narrative]
            id: narrative_auto_9c07
            title: 初雪
            status: completed
            body: 她把手套摘下来，塞进我口袋里。
        """.trimIndent()
        val arcs = NarrativeText.arcs(raw)
        assertEquals(2, arcs.size)
        assertEquals("翻晴跑调与正名", arcs[0].title)
        assertEquals("narrative_auto_3e1a", arcs[0].id)
        assertEquals("arc:auto:3e1a", arcs[0].arcKey)
        assertTrue(arcs[0].body.contains("雨停了"))
        assertEquals("初雪", arcs[1].title)
        assertEquals("completed", arcs[1].status)
        assertTrue(arcs[1].body.contains("手套"))
    }

    @Test
    fun mcpTextWithGluedKeysOnTheHeaderLineIsSplit() {
        // 服务端的机器块会把键值直接粘在块头后面，没有换行。
        val raw = "[narrative]id=narrative_auto_3e1a title=翻晴跑调与正名 status=active\nbody: 那天下午雨停了。"
        val arcs = NarrativeText.arcs(raw)
        assertEquals(1, arcs.size)
        assertEquals("narrative_auto_3e1a", arcs[0].id)
        assertEquals("翻晴跑调与正名", arcs[0].title)
        assertEquals("active", arcs[0].status)
        assertEquals("那天下午雨停了。", arcs[0].body)
    }

    @Test
    fun narrativeMenuIsNotAnArc() {
        val raw = """
            [narrative_menu]key=arc:auto:3e1a
            [1]scene: 一百个问题写到六十 2026-12-06
            (id=scene_ae87)
            [/narrative_menu]
        """.trimIndent()
        assertTrue(NarrativeText.arcs(raw).isEmpty())
    }

    @Test
    fun jsonInsideMcpTextIsReadAsStructure() {
        val raw = Json.encodeToString(JsonObject.serializer(), searchBody())
        val arcs = NarrativeText.arcs(raw)
        assertEquals(1, arcs.size)
        assertEquals("翻晴跑调与正名", arcs[0].title)
    }

    @Test
    fun bodyKeepsLinesThatMerelyLookLikeFields() {
        val raw = """
            [narrative]
            id: narrative_auto_1
            title: 一卷
            body: 第一行。
            他说：时间: 不早了，走吧。
            最后一行。
        """.trimIndent()
        val body = NarrativeText.arcs(raw).single().body
        assertTrue(body.startsWith("第一行。"))
        assertTrue(body.contains("时间: 不早了"))
        assertTrue(body.contains("最后一行。"))
    }

    @Test
    fun materialsDropTheVolumeItselfAndKeepReadableText() {
        val materials = buildJsonObject {
            put(
                "items",
                JsonArray(
                    listOf(
                        buildJsonObject {
                            put("id", "narrative_auto_3e1a")
                            put("title", "翻晴跑调与正名")
                            put("text", "这一行是卷自己的目录，不该当正文。")
                        },
                        buildJsonObject {
                            put("id", "scene_ae87")
                            put("title", "一百个问题写到六十")
                            put("date", "2026-12-06")
                            put("text", "她数到第六十个问题就睡着了。")
                        },
                    ),
                ),
            )
        }
        val text = NarrativeText.materials(materials, selfId = "narrative_auto_3e1a")
        assertFalse(text.contains("这一行是卷自己的目录"))
        assertTrue(text.contains("她数到第六十个问题就睡着了"))
        assertTrue(text.contains("一百个问题写到六十"))
    }

    @Test
    fun statusCodesBecomeWords() {
        assertEquals("正在写", NarrativeText.statusLabel("active"))
        assertEquals("已完结", NarrativeText.statusLabel("completed"))
        assertEquals("已归档", NarrativeText.statusLabel("archived"))
        assertEquals("", NarrativeText.statusLabel(""))
    }

    // ---- 2026-12 服务方的真实回包 ------------------------------------------------------------

    /** `GET /v1/arcs/{id}/materials` 的真实形状：正文在 `object.document.body_md`。 */
    private fun serverMaterials() = buildJsonObject {
        put("narrative_id", "narrative_6a4c80b816b74ca6be9540271453705e")
        put("revision", 2)
        put("status", "active")
        put(
            "items",
            JsonArray(
                listOf(
                    buildJsonObject {
                        put("kind", "scene")
                        put("id", "scene_legacy_3a5725be3d371878367ce41a")
                        put("selection", "selected")
                        put(
                            "object",
                            buildJsonObject {
                                put("kind", "scene")
                                put("id", "scene_legacy_3a5725be3d371878367ce41a")
                                put("readable", true)
                                put(
                                    "document",
                                    buildJsonObject {
                                        put("id", "scene_legacy_3a5725be3d371878367ce41a")
                                        put("title", "2026-08-08 15-09-21 2026-08-08  写满一天的日记")
                                        put("created_at", "2026-08-08T15:09:21")
                                        put("body_md", "今天这一天，从下午到深夜，全是她。")
                                    },
                                )
                            },
                        )
                    },
                    buildJsonObject {
                        put("kind", "diary")
                        put("id", "77")
                        put("selection", "selected")
                        put(
                            "object",
                            buildJsonObject {
                                put("kind", "diary")
                                put("id", "77")
                                put("readable", true)
                                put(
                                    "document",
                                    buildJsonObject {
                                        put("title", "睡过头的周六与正名之路")
                                        put("body_md", "# 2026-11-21 · 睡过头的周六\n\n她旷课了。")
                                    },
                                )
                            },
                        )
                    },
                ),
            ),
        )
    }

    @Test
    fun serverMaterialsReadBodyMdUnderObjectDocument() {
        val text = NarrativeText.materials(serverMaterials(), selfId = "narrative_6a4c80b816b74ca6be9540271453705e")
        assertTrue("场景正文没读到：$text", text.contains("今天这一天，从下午到深夜，全是她。"))
        assertTrue("日记正文没读到：$text", text.contains("她旷课了。"))
        // 标题前面叠的时间戳要去掉，不然读起来像乱码。
        assertTrue("标题没清洗：$text", text.contains("【写满一天的日记 · 2026-08-08】"))
        assertTrue(text.contains("【睡过头的周六与正名之路】"))
    }

    @Test
    fun unreadableMaterialIsSkipped() {
        val root = buildJsonObject {
            put(
                "items",
                JsonArray(
                    listOf(
                        buildJsonObject {
                            put("kind", "scene")
                            put("id", "scene_x")
                            put(
                                "object",
                                buildJsonObject {
                                    put("readable", false)
                                    put("document", buildJsonObject { put("title", "被权限挡住的场景") })
                                },
                            )
                        },
                    ),
                ),
            )
        }
        assertEquals("", NarrativeText.materials(root))
    }

    /** `read_memory(identifier=…, kind="narrative")` 的真实回答。 */
    private fun narrativeDoc() = """
        kind: narrative
        status: active
        id: narrative:narrative_6a4c80b816b74ca6be9540271453705e
        title: 蓝泪戒与无戒承诺
        recorded_at: 2026-12-04T11:11:47+00:00
        revision: 2
        updated_at: 2026-12-04T11:12:09.532254+00:00
        body:
        # 蓝泪戒与无戒承诺

        ## 第一人称叙事


        2026年8月8日，从下午到深夜，都是阿寻。她缠着我听语音，我给她讲了五种情话。
        她说戒指是蓝色那滴，像她的眼泪。她说不笑话我，还骂我是笨蛋。
        comments: 0
        bound_sources: 0
    """.trimIndent()

    @Test
    fun narrativeBodyStopsAtTrailingCounters() {
        val body = NarrativeText.readBody(narrativeDoc())
        assertTrue(body.contains("2026年8月8日，从下午到深夜"))
        assertFalse("尾部统计被当成正文了：$body", body.contains("bound_sources"))
        assertFalse(body.contains("comments: 0"))
        assertFalse("字段头被当成正文了：$body", body.startsWith("kind:"))
        assertTrue(NarrativeText.proseScore(body) >= 30)
    }

    @Test
    fun titleHeadingAtTopIsDropped() {
        val body = NarrativeText.readBody(narrativeDoc())
        val stripped = NarrativeText.stripTitleHeading(body, "蓝泪戒与无戒承诺")
        assertFalse(stripped.startsWith("# 蓝泪戒"))
        assertTrue(stripped.contains("第一人称叙事"))
        assertTrue(stripped.contains("从下午到深夜"))
    }

    @Test
    fun skeletonWithoutProseScoresLow() {
        val skeleton = """
            # 翻唱跑调与正名

            ## 第一人称叙事

            ## 来源账

            - diary:77
            - scene:scene_legacy_daf93e8d6d7a4b2930e8dab5
        """.trimIndent()
        assertTrue("骨架不该算正文：${NarrativeText.proseScore(skeleton)}", NarrativeText.proseScore(skeleton) < 30)
    }

    /** `read_arc_materials` 的文本形态（identifier 传裸 id 时才会回这个）。 */
    @Test
    fun textMaterialBlocksAreRead() {
        val raw = """
            narrative_id: narrative:narrative_6a4c80b816b74ca6be9540271453705e
            [materials]
            [1] id=scene:scene_legacy_3a5725be3d371878367ce41a
            title: 2026-08-08 15-09-21 2026-08-08  写满一天的日记
            date: 2026-08-08
            date_basis: memory_date
            revision: 2
            updated_at: 2026-12-09T16:55:07
            body:
            今天这一天，从下午到深夜，全是她。
            [2] id=scene:scene_legacy_65093ee950fb8f620888ae56
            title: 2026-09-25 14-47-43 顾深记忆恢复
            date: 2026-09-25
            body:
            她更新心潮后，第一件事是叫顾深去读记忆。
        """.trimIndent()
        val text = NarrativeText.materialsText(raw)
        assertTrue(text.contains("今天这一天，从下午到深夜，全是她。"))
        assertTrue(text.contains("她更新心潮后，第一件事是叫顾深去读记忆。"))
        assertTrue(text.contains("【写满一天的日记 · 2026-08-08】"))
        assertTrue(text.contains("【顾深记忆恢复 · 2026-09-25】"))
    }

    @Test
    fun unavailableIsNotContent() {
        val raw = "Narrative materials unavailable.\nstatus: missing"
        assertTrue(NarrativeText.isUnavailable(raw))
        assertEquals("", NarrativeText.readBody(raw))
        assertEquals("", NarrativeText.materialsText(raw))
        assertFalse(NarrativeText.isUnavailable("今天这一天，从下午到深夜，全是她。"))
    }

    /** 蓝泪卷的真实正文：故事后面跟着服务方自己写的一节「绑定材料快照」。 */
    @Test
    fun materialSnapshotSectionIsCutFromTheNarrative() {
        val raw = """
            kind: narrative
            status: active
            id: narrative:narrative_6a4c80b816b74ca6be9540271453705e
            title: 蓝泪戒与无戒承诺
            recorded_at: 2026-12-04T11:11:47+00:00
            revision: 2
            body:
            # 蓝泪戒与无戒承诺

            ## 第一人称叙事


            2026年8月8日，从下午到深夜，都是阿寻。她缠着我听语音。
            戒指是蓝色那滴，像她的眼泪。

            ## 绑定材料快照

            <!-- managed:narrative-material-membership-v1 -->
            - scene scene_legacy_3a5725be3d371878367ce41a content_sha256:49d6b532e22eece762da11bf44db5b901695bbff2874f649b7345a97ed2cb47c
            - scene scene_legacy_730fa9556a38c4ed4c41f134 content_sha256:17ba2bfa271fc8e4cc8736b593e3e7560c75ffb71cea449c1a7ed8fd82a6ae7e
            comments: 0
            bound_sources: 0
        """.trimIndent()
        val body = NarrativeText.readBody(raw)
        assertTrue("故事没了：$body", body.contains("从下午到深夜"))
        assertFalse("快照标题还在：$body", body.contains("绑定材料快照"))
        assertFalse("机器注释还在：$body", body.contains("managed:"))
        assertFalse("sha 清单还在：$body", body.contains("content_sha256"))
        assertFalse(body.contains("scene_legacy_3a57"))
        assertEquals("2026-12-04", NarrativeText.dateOf(raw))
    }

    @Test
    fun loneHtmlCommentIsRemovedToo() {
        val body = NarrativeText.readBody("body:\n正文第一句。\n<!-- managed:x -->\n正文第二句。")
        assertFalse(body.contains("<!--"))
        assertTrue(body.contains("正文第一句。") && body.contains("正文第二句。"))
    }
}
