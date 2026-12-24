package com.xaytag.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.xaytag.app.data.Hidden
import com.xaytag.app.data.Vault

/** Sperrt Tresor und versteckten Ordner, sobald kein Bildschirm der App mehr zu sehen ist. */
class App : Application(), Application.ActivityLifecycleCallbacks {
    private var visible = 0

    override fun onCreate() {
        super.onCreate()
        Hidden.init(this)
        registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStarted(activity: Activity) {
        visible++
    }

    override fun onActivityStopped(activity: Activity) {
        visible--
        // Beim Drehen des Handys wird der Bildschirm nur neu aufgebaut.
        if (visible <= 0 && !activity.isChangingConfigurations) {
            Vault.lock()
            Hidden.lock()
        }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, out: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
