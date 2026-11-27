package com.multispace.engine.stub

import android.app.job.JobParameters
import android.app.job.JobService

/**
 * Placeholder JobService declared in sandbox-shell/AndroidManifest.xml for virtualized JobScheduler tasks.
 */
class StubJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean = false
    override fun onStopJob(params: JobParameters?): Boolean = false
}
