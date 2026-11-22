package cn.edu.csu.loogic.app

import android.app.Application
import cn.edu.csu.loogic.ingest.IngestRuntime

/**
 * 应用入口。
 *
 * 这里只做一件有实际意义的事：启动时按保留天数清一次过期原文。
 * 采集本身由系统服务驱动，不依赖 Application 常驻。
 */
class LoogicApp : Application() {

    override fun onCreate() {
        super.onCreate()
        IngestRuntime.get(this).repository.purgeExpired()
    }
}
