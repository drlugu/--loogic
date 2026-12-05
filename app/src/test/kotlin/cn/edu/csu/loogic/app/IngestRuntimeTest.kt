package cn.edu.csu.loogic.app

import android.content.Intent
import cn.edu.csu.loogic.app.data.CommitmentRepository
import cn.edu.csu.loogic.app.data.CommitmentStore
import cn.edu.csu.loogic.ingest.IngestRuntime
import org.junit.After
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 采集子系统装配入口：单例语义与 reset（测试用）行为。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IngestRuntimeTest {

    @Before
    fun setUp() {
        IngestRuntime.reset()
        CommitmentRepository.resetForTest()
    }

    @After
    fun tearDown() {
        IngestRuntime.reset()
        CommitmentRepository.resetForTest()
    }

    @Test
    fun `同一进程返回同一容器`() {
        val application = RuntimeEnvironment.getApplication()

        assertSame(IngestRuntime.get(application), IngestRuntime.get(application))
    }

    @Test
    fun `reset 之后创建新的容器实例`() {
        val application = RuntimeEnvironment.getApplication()
        val first = IngestRuntime.get(application)

        IngestRuntime.reset()
        val second = IngestRuntime.get(application)

        assertNotSame(first, second)
    }
}
