package cn.edu.csu.loogic.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectionVocabularyTest {

    @Test
    fun `标准词汇原样归一`() {
        assertEquals(DirectionVocabulary.ME, DirectionVocabulary.canonical("ME"))
        assertEquals(DirectionVocabulary.OTHER, DirectionVocabulary.canonical("OTHER"))
        assertEquals(DirectionVocabulary.UNKNOWN, DirectionVocabulary.canonical("UNKNOWN"))
    }

    @Test
    fun `历史词汇映射到标准词汇`() {
        assertEquals(DirectionVocabulary.ME, DirectionVocabulary.canonical("I_PROMISED"))
        assertEquals(DirectionVocabulary.OTHER, DirectionVocabulary.canonical("THEY_PROMISED"))
    }

    @Test
    fun `大小写与首尾空格不影响归一`() {
        assertEquals(DirectionVocabulary.ME, DirectionVocabulary.canonical("  i_promised  "))
        assertEquals(DirectionVocabulary.OTHER, DirectionVocabulary.canonical("they_promised"))
        assertEquals(DirectionVocabulary.UNKNOWN, DirectionVocabulary.canonical("unknown"))
    }

    @Test
    fun `无法识别的写法返回空 不做模糊匹配`() {
        assertNull(DirectionVocabulary.canonical("I_PROMISE"))
        assertNull(DirectionVocabulary.canonical("对方答应我"))
        assertNull(DirectionVocabulary.canonical(""))
        assertNull(DirectionVocabulary.canonical(null))
    }

    @Test
    fun `标准词汇与历史词汇的判定互斥`() {
        assertTrue(DirectionVocabulary.isCanonical("ME"))
        assertFalse(DirectionVocabulary.isCanonical("I_PROMISED"))

        assertTrue(DirectionVocabulary.isLegacy("I_PROMISED"))
        assertFalse(DirectionVocabulary.isLegacy("ME"))
    }

    @Test
    fun `数据集当前版本为 2`() {
        assertEquals(2, DatasetSchema.CURRENT_VERSION)
        assertEquals(1, DatasetSchema.LEGACY_VERSION)
    }
}
