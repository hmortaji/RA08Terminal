package com.diba.gateway.terminal

import android.app.Application
import com.diba.gateway.terminal.core.TerminalCore

class TerminalApp : Application() {
    lateinit var core: TerminalCore; private set

    override fun onCreate() {
        super.onCreate()
        core = TerminalCore(this)
        core.boot()
    }
}
