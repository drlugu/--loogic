package cn.edu.csu.loogic.ingest

import android.content.Context
import androidx.annotation.VisibleForTesting
import cn.edu.csu.loogic.ingest.data.IngestRepository
import cn.edu.csu.loogic.ingest.data.IngestSettings
import cn.edu.csu.loogic.ingest.data.SqliteRawMessageStore

/** 采集子系统的装配结果。 */
class IngestContainer(
    internal val appContext: Context,
    val settings: IngestSettings,
    val repository: IngestRepository,
)

/**
 * 采集子系统的装配入口。
 *
 * 这里刻意不用 Hilt/Koin：整套依赖只有三个对象，一个懒加载单例比注解处理器
 * 更容易读、更容易在答辩时讲清楚，也不会给构建增加代码生成的失败面。
 * NotificationListenerService 是系统实例化的，拿不到构造参数，所以需要这样一个入口。
 */
object IngestRuntime {

    @Volatile
    private var container: IngestContainer? = null

    fun get(context: Context): IngestContainer {
        val appContext = context.applicationContext
        // 生产环境 applicationContext 稳定；测试/进程重建时若上下文变了，必须换新容器，
        // 否则会对着已失效的 Context 访问旧数据库目录。
        container?.let { current -> if (current.appContext === appContext) return current }
        return synchronized(this) {
            val current = container
            if (current != null && current.appContext === appContext) {
                current
            } else {
                current?.repository?.shutdown()
                create(appContext).also { container = it }
            }
        }
    }

    @VisibleForTesting
    fun reset() {
        synchronized(this) {
            container?.repository?.shutdown()
            container = null
        }
    }

    private fun create(context: Context): IngestContainer {
        val settings = IngestSettings(context)
        val repository = IngestRepository(
            store = SqliteRawMessageStore(context),
            settings = settings,
            ownPackage = context.packageName,
        )
        return IngestContainer(appContext = context, settings = settings, repository = repository)
    }
}
