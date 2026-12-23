package com.guardianflow.child

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.guardianflow.core.update.AppUpdate
import java.util.concurrent.TimeUnit

/** Checks about every 12 hours for a newer build of this app and installs it if one exists. See
 *  AppUpdate for how; this just supplies which manifest fields belong to the Kids app. */
class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        try { AppUpdate.checkAndInstall(applicationContext, BuildConfig.VERSION_CODE, "kidsApkUrl", "kidsSha256") }
        catch (e: Exception) { /* tries again at the next scheduled check */ }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "gf_kids_update"
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
