package pk.savte.field

import android.app.Application
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil.ImageLoader
import coil.ImageLoaderFactory
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import pk.savte.field.di.AppContainer
import pk.savte.field.platform.LiveFeedService
import pk.savte.field.platform.Notifier

class FieldApp : Application(), ImageLoaderFactory {
    val container by lazy { AppContainer(this) }
    val notifier by lazy { Notifier(this) }

    @Volatile private var visible = false

    override fun onCreate() {
        super.onCreate()
        val c = container
        c.scope.launch {
            c.sightings.newArrivals().collect { if (!visible && c.settings.settings.value.notify) notifier.sighting(it) }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                visible = true
                c.pin.appReturned(c.settings.settings.value.lockAfterMinutes * 60_000L)
                c.sync.retryNow()
            }

            override fun onStop(owner: LifecycleOwner) {
                visible = false
                c.pin.appLeft()
            }
        })
        c.scope.launch {
            combine(c.session.session, c.settings.settings) { session, settings -> session != null && settings.background }
                .distinctUntilChanged().collect { if (it) LiveFeedService.start(this@FieldApp) }
        }
    }

    override fun newImageLoader(): ImageLoader = container.images
}

val Context.container get() = (applicationContext as FieldApp).container
