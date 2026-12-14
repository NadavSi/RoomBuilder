package com.roombuilder.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.roombuilder.app.ui.AppViewModel
import com.roombuilder.app.ui.RoomBuilderApp
import com.roombuilder.app.ui.RoomBuilderTheme
import com.roombuilder.app.work.RoomBuilds

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        setContent { RoomBuilderTheme { RoomBuilderApp(vm) } }
    }

    // tapped "Your 3D room is ready" while the app was already open
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent?) {
        i?.getStringExtra(RoomBuilds.EXTRA_PROJECT)?.let { vm.openRoom(it) }
    }

    // a finished room build only sends a notification when the app isn't on screen
    override fun onStart() { super.onStart(); RoomBuilds.appVisible = true }
    override fun onStop() { super.onStop(); RoomBuilds.appVisible = false }

    // projects save themselves; this covers the app being sent to the background or closed
    override fun onPause() {
        super.onPause()
        vm.saveIfDirty()
    }
}
