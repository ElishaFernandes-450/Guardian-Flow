package com.guardianflow.parent

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.guardianflow.core.net.ApiResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * Makes one file with the family's information so the parent can keep a copy.
 * It leaves out secrets (pairing codes, keys). Device pairing details are not included.
 */
object FamilyExport {
    private suspend fun table(repo: ParentRepo, name: String, query: String): Any =
        when (val r = repo.client.select(name, query)) { is ApiResult.Ok -> r.value; is ApiResult.Err -> JSONObject().put("error", r.message) }

    suspend fun build(repo: ParentRepo, me: Me?): String {
        val since = LocalDate.now(FamilyZone.current).minusDays(90)
        val root = JSONObject()
        root.put("exported_on", LocalDate.now(FamilyZone.current).toString())
        root.put("about", "A copy of your Guardian Flow family information. Keep it private.")
        root.put("account", JSONObject().put("email", me?.email ?: JSONObject.NULL).put("family", me?.familyName ?: JSONObject.NULL).put("role", me?.role ?: JSONObject.NULL))
        root.put("children", table(repo, "children", "select=id,name,birth_date,daily_limit_minutes,location_sharing_enabled,created_at&order=created_at.asc"))
        root.put("devices", table(repo, "devices", "select=id,child_id,name,platform,model,os_version,app_version,status,battery_level,last_seen_at,linked_at,revoked_at&order=created_at.asc"))
        root.put("rules_and_schedules", table(repo, "child_controls", "select=*"))
        root.put("app_rules", table(repo, "app_rules", "select=child_id,package_id,app_name,rule,daily_limit_minutes,created_at"))
        root.put("installed_apps", table(repo, "installed_apps", "select=child_id,package_id,name,first_seen_at,last_seen_at,uninstalled_at&limit=2000"))
        root.put("daily_app_usage_last_90_days", table(repo, "app_usage_daily", "select=child_id,usage_date,app_name,seconds&usage_date=gte.$since&order=usage_date.desc&limit=5000"))
        root.put("locations_last_7_days", table(repo, "locations", "select=child_id,lat,lng,accuracy_m,recorded_at&order=recorded_at.desc&limit=2000"))
        root.put("notifications", table(repo, "notifications", "select=type,title,body,created_at&order=created_at.desc&limit=200"))
        return root.toString(2)
    }

    /** Saves the file in the app's private cache and opens Android's share sheet. */
    fun share(ctx: Context, json: String) {
        val dir = File(ctx.cacheDir, "exports").also { it.mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "guardian-flow-data-" + LocalDate.now(FamilyZone.current) + ".json")
        file.writeText(json)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, "Save or send your family data").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
