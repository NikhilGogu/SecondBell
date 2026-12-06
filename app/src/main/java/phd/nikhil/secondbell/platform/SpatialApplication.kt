package phd.nikhil.secondbell.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import phd.nikhil.secondbell.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
