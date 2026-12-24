package com.guardianflow.child

import android.content.Context
import android.content.Intent
import com.guardianflow.core.net.ApiResult
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant

/**
 * Tells the family which apps are on this phone (names only, never what is inside them), so the parent can choose limits.
 * The first list is the "already installed" baseline. Later, apps that appear are new, and apps that go are marked removed.
 */
object InventorySync {
    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /**
     * The app's own developer-declared Play Store category, already sitting on the phone - free, no network
     * call, no guessing from the app's name. Most apps set this; ones that don't fall back to "other", same
     * as before. This is what lets the parent block "Games" or "Social" as a whole instead of one app at a time.
     */
    fun category(ctx: Context, pkg: String): String = try {
        val ai = ctx.packageManager.getApplicationInfo(pkg, 0)
        when (if (android.os.Build.VERSION.SDK_INT >= 26) ai.category else -1) {
            android.content.pm.ApplicationInfo.CATEGORY_GAME -> "games"
            android.content.pm.ApplicationInfo.CATEGORY_SOCIAL -> "social"
            android.content.pm.ApplicationInfo.CATEGORY_VIDEO -> "video"
            android.content.pm.ApplicationInfo.CATEGORY_AUDIO -> "music"
            android.content.pm.ApplicationInfo.CATEGORY_NEWS -> "news"
            android.content.pm.ApplicationInfo.CATEGORY_IMAGE -> "photo"
            android.content.pm.ApplicationInfo.CATEGORY_PRODUCTIVITY -> "productivity"
            android.content.pm.ApplicationInfo.CATEGORY_MAPS -> "maps"
            else -> "other"
        }
    } catch (e: Exception) { "other" }

    suspend fun run(ctx: Context) {
        val deps = ChildDeps.get(ctx)
        val prefs = deps.prefs
        val familyId = prefs.getString("family_id", "") ?: ""
        val childId = prefs.getString("child_id", "") ?: ""
        val deviceId = prefs.getString("device_id", "") ?: ""
        if (familyId.isBlank() || childId.isBlank() || deviceId.isBlank()) return
        val pm = ctx.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != ctx.packageName }
            .distinctBy { it.first }
            .filter { it.first.matches(Regex("^[A-Za-z0-9._:-]{1,200}$")) }
        val ids = apps.map { it.first }.sorted()
        val hash = md5(ids.joinToString(","))
        if (prefs.getString("inv_hash", null) == hash) return

        if (!prefs.getBoolean("inv_initial_done", false)) {
            val arr = JSONArray()
            apps.forEach { (pkg, name) -> arr.put(JSONObject().put("package_id", pkg).put("name", name.take(120).ifBlank { pkg }).put("category", category(ctx, pkg)).put("source", "unknown")) }
            val r = deps.client.rpc("submit_initial_inventory", JSONObject().put("p_apps", arr).put("p_hash", hash))
            if (r is ApiResult.Ok) {
                prefs.edit().putBoolean("inv_initial_done", true).putString("inv_hash", hash).putString("inv_ids", ids.joinToString(",")).apply()
                return
            }
            // The first-list window is only open for 10 minutes after linking. If it is closed (or the list was already sent),
            // carry on with the normal update below. Any other error (like no internet) is tried again next time.
            val code = (r as? ApiResult.Err)?.code ?: return
            if (code != "42501" && code != "22023") return
            prefs.edit().putBoolean("inv_initial_done", true).apply()
        }
        val now = Instant.now().toString()
        val rows = JSONArray()
        apps.forEach { (pkg, name) ->
            rows.put(
                JSONObject().put("family_id", familyId).put("child_id", childId).put("device_id", deviceId).put("package_id", pkg)
                    .put("name", name.take(120).ifBlank { pkg }).put("category", category(ctx, pkg)).put("source", "unknown")
                    .put("last_seen_at", now).put("uninstalled_at", JSONObject.NULL)
            )
        }
        val up = deps.client.upsert("installed_apps", rows, "device_id,package_id")
        if (up !is ApiResult.Ok) return
        val before = (prefs.getString("inv_ids", "") ?: "").split(",").filter { it.isNotBlank() }.toSet()
        val gone = before - ids.toSet()
        if (gone.isNotEmpty()) {
            deps.client.update("installed_apps", "device_id=eq.$deviceId&package_id=in.(${gone.joinToString(",")})", JSONObject().put("uninstalled_at", now))
        }
        prefs.edit().putString("inv_hash", hash).putString("inv_ids", ids.joinToString(",")).apply()
    }
}


/** Sends a small picture of each app's icon to the family (private storage), so the parent sees real icons. Names and icons only. */
object IconSync {
    private fun png(ctx: Context, pkg: String): ByteArray? = try {
        val d = ctx.packageManager.getApplicationIcon(pkg)
        val bmp = android.graphics.Bitmap.createBitmap(72, 72, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        d.setBounds(0, 0, 72, 72); d.draw(c)
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray()
    } catch (e: Exception) { null }

    suspend fun run(ctx: Context) {
        val deps = ChildDeps.get(ctx)
        val prefs = deps.prefs
        val fam = prefs.getString("family_id", "") ?: ""
        val child = prefs.getString("child_id", "") ?: ""
        if (fam.isBlank() || child.isBlank()) return
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.packageName }.distinct()
        val done = (prefs.getString("icons_done", "") ?: "").split(",").filter { it.isNotBlank() }.toMutableSet()
        var sent = 0
        for (pkg in apps) {
            if (pkg in done || !pkg.matches(Regex("^[A-Za-z0-9._:-]{1,200}$"))) continue
            val bytes = png(ctx, pkg) ?: continue
            val r = deps.client.uploadObject("app-icons", "$fam/$child/$pkg.png", bytes, "image/png")
            // One app's icon failing to upload (a bad icon file, a transient network blip) used to stop every
            // app after it in this list from ever being tried, this run or any future run, since the ones
            // before the failure were already marked "done" and the loop never reached the rest. Skip just the
            // one that failed and keep going - it is retried on its own next time since it was never marked done.
            if (r is ApiResult.Err) continue
            done.add(pkg); sent += 1
            if (sent >= 25) break
        }
        if (sent > 0) prefs.edit().putString("icons_done", done.joinToString(",")).apply()
    }
}
