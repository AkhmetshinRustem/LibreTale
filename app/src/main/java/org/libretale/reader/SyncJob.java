package org.libretale.reader;

import android.app.job.*;
import android.content.*;

public final class SyncJob extends JobService {
    private static final int ID=17001;
    private Runnable done;
    static void configure(Context c,boolean enabled) {
        JobScheduler scheduler=c.getSystemService(JobScheduler.class);
        if (!enabled) { scheduler.cancel(ID); return; }
        if (scheduler.getPendingJob(ID)!=null) return;
        scheduler.schedule(new JobInfo.Builder(ID,new ComponentName(c,SyncJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresBatteryNotLow(true).setPersisted(true)
                .setPeriodic(3600000L,900000L).build());
    }
    @Override public boolean onStartJob(JobParameters p) {
        done=() -> jobFinished(p,false);
        return ((ReaderApplication)getApplication()).sync().background(done);
    }
    @Override public boolean onStopJob(JobParameters p) {
        ((ReaderApplication)getApplication()).sync().cancelBackground(done);
        return false;
    }
}
