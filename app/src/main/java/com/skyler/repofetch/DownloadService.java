package com.skyler.repofetch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.skyler.repofetch.ui.MainActivity;

/** 有任务在跑时保持进程存活；空闲后自行停止。 */
public class DownloadService extends Service {
    private static final String CHANNEL = "download";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Downloads d = ((App) getApplication()).downloads;
            if (!d.active()) {
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                return;
            }
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(1, build(d.activeCount()));
            handler.postDelayed(this, 1000);
        }
    };

    private Notification build(int count) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        return b.setSmallIcon(R.drawable.ic_download).setContentTitle("RepoFetch 正在下载")
                .setContentText(count + " 个任务进行中").setContentIntent(open)
                .setOngoing(true).setOnlyAlertOnce(true).build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (Build.VERSION.SDK_INT >= 26) {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "下载进度", NotificationManager.IMPORTANCE_LOW));
        }
        Notification n = build(((App) getApplication()).downloads.activeCount());
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(1, n);
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, 1000);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tick);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
