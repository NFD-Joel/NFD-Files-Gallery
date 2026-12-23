package com.xaytag.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.xaytag.app.data.Vault

/** Sperrt den Tresor, sobald kein Bildschirm der App mehr zu sehen ist. */
class App : Application(), Application.ActivityLifecycleCallbacks {
    private var visible = 0

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStarted(activity: Activity) {
        visible++
    }

    override fun onActivityStopped(activity: Activity) {
        visible--
        // Beim Drehen des Handys wird der Bildschirm nur neu aufgebaut.
        if (visible <= 0 && !activity.isChangingConfigurations) Vault.lock()
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, out: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
