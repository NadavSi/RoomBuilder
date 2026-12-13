package com.roombuilder.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.viewmodel.compose.viewModel
import com.roombuilder.app.ar.ArMeasureScreen
import com.roombuilder.app.ui.AppViewModel
import com.roombuilder.app.ui.EditorScreen
import com.roombuilder.app.ui.HomeScreen
import com.roombuilder.app.ui.RoomBuilderTheme
import com.roombuilder.app.ui.Screen
import com.roombuilder.app.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RoomBuilderTheme {
                val vm: AppViewModel = viewModel()
                when (vm.screen) {
                    Screen.Home -> HomeScreen(vm)
                    Screen.Editor -> EditorScreen(vm)
                    Screen.Settings -> SettingsScreen(vm)
                    Screen.Ar -> {
                        androidx.activity.compose.BackHandler { vm.screen = Screen.Editor }
                        ArMeasureScreen(
                            onDone = { ms -> vm.addMeasurements(ms); vm.screen = Screen.Editor },
                            onCancel = { vm.screen = Screen.Editor },
                        )
                    }
                }
            }
        }
    }
}
