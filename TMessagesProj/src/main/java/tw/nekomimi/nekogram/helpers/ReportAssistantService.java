package tw.nekomimi.nekogram.helpers;

import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Foreground service keeping SaudiGram's report assistant alive in the
 * background with a progress notification and a stop action.
 */
public class ReportAssistantService extends Service {

    public static final String ACTION_STOP = "com.saudigram.app.REPORT_ASSISTANT_STOP";

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            ReportAssistant.stopActive();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(ReportAssistant.NOTIFICATION_ID,
                    ReportAssistant.currentNotification(this),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(ReportAssistant.NOTIFICATION_ID,
                    ReportAssistant.currentNotification(this));
            }
        } catch (Exception ignored) {
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        try {
            stopForeground(true);
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }
}
