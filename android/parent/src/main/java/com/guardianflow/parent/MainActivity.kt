package com.guardianflow.parent

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        val prefs = getSharedPreferences("gf_parent", Context.MODE_PRIVATE)
        val cfg = SupabaseConfig(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_ANON_KEY)
        val client = SupabaseClient(cfg, PrefsSessionStore(this, "gf_parent_session"))
        val host = cfg.baseUrl.removePrefix("https://").substringBefore("/").ifEmpty { "not set" }
        setContent { GfTheme(badge = AppBadge("PARENT", GfColors.Primary)) {
            var splash by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(true) }
            if (splash) com.guardianflow.core.ui.GfSplash { splash = false } else ParentApp(prefs, ParentRepo(client), host)
        } }
    }
}
