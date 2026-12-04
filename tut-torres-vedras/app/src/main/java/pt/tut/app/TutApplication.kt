package pt.tut.app

import android.app.Application

class TutApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannel(this)
        SuggestionWorker.schedule(this)
    }
}
