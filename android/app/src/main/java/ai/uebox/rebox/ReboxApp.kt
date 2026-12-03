package ai.uebox.rebox

import ai.uebox.rebox.core.NetworkWatch
import ai.uebox.rebox.core.Remote
import ai.uebox.rebox.core.Updater
import ai.uebox.rebox.data.HostStore
import ai.uebox.rebox.service.Notifier
import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow

class ReboxApp : Application() {
    lateinit var store: HostStore
        private set
    lateinit var remote: Remote
        private set
    lateinit var notifier: Notifier
        private set
    lateinit var updater: Updater
        private set

    /** 有没有界面在前台。前台时不弹系统通知 */
    val foreground = MutableStateFlow(false)

    override fun onCreate() {
        super.onCreate()
        instance = this
        store = HostStore(this)
        remote = Remote(store, foreground, NetworkWatch(this).current)
        notifier = Notifier(this, remote, store, foreground).also { it.start() }
        updater = Updater(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                foreground.value = true
                updater.checkIfStale()
            }

            override fun onStop(owner: LifecycleOwner) {
                foreground.value = false
            }
        })
    }

    companion object {
        lateinit var instance: ReboxApp
            private set
    }
}
