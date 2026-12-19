package com.cleo.cleos.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** 功能模型只换名字，不换连接：留空就是这位 TA 的对话模型。 */
class FeatureModelTest {
    @Test
    fun anEmptyChoiceFollowsTheConversation() {
        assertEquals("claude-opus-5-5", FeatureModel.pick("", "claude-opus-5-5"))
        assertEquals("claude-opus-5-5", FeatureModel.pick("   ", "claude-opus-5-5"))
    }

    @Test
    fun aChosenModelIsUsedAsWritten() {
        assertEquals("deepseek-v4-flash", FeatureModel.pick("deepseek-v4-flash", "claude-opus-5-5"))
        assertEquals("glm-4.6-flash", FeatureModel.pick("  glm-4.6-flash \n", "claude-opus-5-5"))
    }

    @Test
    fun theSavedNameIsBounded() {
        assertEquals(120, FEATURE_MODEL_MAX)
    }
}
