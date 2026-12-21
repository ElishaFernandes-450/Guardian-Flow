package com.guardianflow.child

import android.Manifest
import android.content.ComponentName
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.guardianflow.core.theme.AppBadge
import com.guardianflow.core.theme.GfColors
import com.guardianflow.core.theme.GfTheme

class MainActivity : ComponentActivity() {
    private var resumeTick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        val deps = ChildDeps.get(this)
        val admin = ComponentName(this, GfAdminReceiver::class.java)
        setContent {
            GfTheme(badge = AppBadge("KIDS", GfColors.Teal)) {
                var splash by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(true) }
                if (splash) com.guardianflow.core.ui.GfSplash { splash = false } else ChildApp(
                    deps = deps, adminReceiver = admin, resumeTick = resumeTick,
                    requestNotifications = {
                        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11)
                    },
                    requestLocation = {
                        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 12)
                    },
                    requestCallsAndSms = {
                        requestPermissions(arrayOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_SMS), 13)
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick += 1
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        resumeTick += 1
    }
}
