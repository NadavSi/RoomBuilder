package com.roombuilder.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.roombuilder.app.ui.AppViewModel
import com.roombuilder.app.ui.RoomBuilderApp
import com.roombuilder.app.ui.RoomBuilderTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { RoomBuilderTheme { RoomBuilderApp(vm) } }
    }

    // projects save themselves; this covers the app being sent to the background or closed
    override fun onPause() {
        super.onPause()
        vm.saveIfDirty()
    }
}
