package online.partners.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/** A quiet, minimum-priority "game in progress" notification that stops Android from freezing the page mid-game. */
public class KeepAliveService extends Service {
    static void start(Context context, boolean voice) {
        try {
            context.startForegroundService(new Intent(context, KeepAliveService.class).putExtra("voice", voice));
        } catch (RuntimeException ignored) {
            // Not allowed right now (for example the app is not visible); the page still works while open.
        }
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, KeepAliveService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notifier.ensureChannels(this);
        boolean voice = intent != null && intent.getBooleanExtra("voice", false)
                && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (Build.VERSION.SDK_INT >= 34) {
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE | (voice ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0);
            startForeground(Notifier.KEEP_ID, Notifier.ongoing(this), type);
        } else {
            startForeground(Notifier.KEEP_ID, Notifier.ongoing(this));
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        stopSelf();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
