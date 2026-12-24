package com.example.hermes

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Owns the process-scoped container so state survives activity recreation. */
class HermesApp : Application() {
    val container: AppContainer by lazy { AppContainer(applicationContext) }

    @Volatile
    private var startedActivities = 0

    /** Whether a screen of the app is in front of the user. */
    val isVisible: Boolean get() = startedActivities > 0

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { startedActivities++ }
            override fun onActivityStopped(activity: Activity) { startedActivities-- }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        // A phone dedicated to the agent reconnects by itself, including when Android restarts the process.
        if (BuildConfig.AGENT_PHONE) container.agentPhoneLink.start()
        // Seal secrets that an older version stored in plaintext. Readers cope in the meantime.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                container.preferences.migrateSecrets()
            } catch (e: Exception) {
                // Best effort: an unreadable DataStore must not crash every cold start.
                Log.w("HermesApp", "event=secret_migration_failed error=${e.javaClass.simpleName}")
            }
        }
    }
}
