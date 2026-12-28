package pocketdroid;

import android.os.health.*;

/** More small services. */
final class Extra {
    /** Nobody counts what an app uses. */
    public abstract static class Stats extends com.android.internal.app.IBatteryStats.Stub {
        public HealthStatsParceler takeUidSnapshot(int uid) { return new HealthStatsParceler(new HealthStatsWriter(UidHealthStats.CONSTANTS)); }
        public HealthStatsParceler[] takeUidSnapshots(int[] uids) { HealthStatsParceler[] r = new HealthStatsParceler[uids.length]; for (int i = 0; i < r.length; i++) r[i] = takeUidSnapshot(uids[i]); return r; }
    }
}
