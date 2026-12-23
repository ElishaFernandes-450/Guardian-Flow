package com.guardianflow.parent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.guardianflow.core.net.PrefsSessionStore
import com.guardianflow.core.net.SupabaseClient
import com.guardianflow.core.net.SupabaseConfig
import com.guardianflow.core.theme.AppBadge
import com.guardianflow.core.theme.GfColors
import com.guardianflow.core.theme.GfTheme

class MainActivity : FragmentActivity() {
    /** Only a real touch or key press counts as activity for the lock. Background refreshes never come through here. */
    override fun onUserInteraction() { super.onUserInteraction(); AppLock.touch() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 21)
        }
        DeviceWatchWorker.schedule(this)
        UpdateWorker.schedule(this)
        val prefs = getSharedPreferences("gf_parent", Context.MODE_PRIVATE)
        val cfg = SupabaseConfig(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_ANON_KEY)
        val client = SupabaseClient(cfg, PrefsSessionStore(this, "gf_parent_session"))
        val host = cfg.baseUrl.removePrefix("https://").substringBefore("/").ifEmpty { "not set" }
        setContent { GfTheme(badge = AppBadge("PARENT", android.graphics.Color.parseColor("#1764E8").let { androidx.compose.ui.graphics.Color(it) }), dark = true) {
            var splash by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(true) }
            if (splash) com.guardianflow.core.ui.GfSplash { splash = false } else ParentApp(prefs, ParentRepo(client), host)
        } }
    }
}
