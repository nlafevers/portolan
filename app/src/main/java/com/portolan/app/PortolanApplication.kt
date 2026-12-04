package com.portolan.app

import android.app.Application
import com.portolan.app.data.render.PageRenderer
import com.portolan.app.data.render.RenderQueue

class PortolanApplication : Application() {
    lateinit var container: AppContainer
        private set

    /** Renders each pending map's page pyramid, one at a time, for the life of the process. */
    val renderQueue: RenderQueue by lazy {
        RenderQueue(
            scope = container.applicationScope,
            repository = container.mapRepository,
            renderer = PageRenderer(contentResolver, container.mapRepository::mapDir),
        )
    }

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        renderQueue.start()
    }
}
