package kr.ac.kw.inspectflow;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class ReminderReceiver extends BroadcastReceiver {
    private static final String ACTION_REMIND = "kr.ac.kw.inspectflow.NEXT_INSPECTION";
    private static final String CHANNEL = "inspection_reminders";
    private static final int ALARM_ID = 20;

    static void schedule(Context context, InspectionStore.Reminder reminder) {
        context.getSystemService(AlarmManager.class).setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, reminder.time(), alarm(context, reminder.time()));
    }

    static void cancel(Context context) {
        PendingIntent existing = PendingIntent.getBroadcast(context, ALARM_ID,
                new Intent(context, ReminderReceiver.class).setAction(ACTION_REMIND),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        context.getSystemService(NotificationManager.class).cancel(ALARM_ID);
        if (existing != null) {
            context.getSystemService(AlarmManager.class).cancel(existing);
            existing.cancel();
        }
    }

    private static PendingIntent alarm(Context context, long time) {
        return PendingIntent.getBroadcast(context, ALARM_ID,
                new Intent(context, ReminderReceiver.class).setAction(ACTION_REMIND).putExtra("time", time),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override public void onReceive(Context context, Intent intent) {
        InspectionStore store = InspectionStore.get(context);
        InspectionStore.Reminder reminder = store.reminder();
        if (reminder == null || !reminder.enabled()) return;
        // 재부팅하면 앞으로 남은 점검 알림을 다시 예약한다.
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            if (reminder.time() > System.currentTimeMillis()) schedule(context, reminder);
            else store.markReminderDelivered(reminder);
            return;
        }
        if (!ACTION_REMIND.equals(intent.getAction()) || reminder.time() != intent.getLongExtra("time", -1)) return;
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
                CHANNEL, "다음 점검", NotificationManager.IMPORTANCE_DEFAULT));
        if (notifications.areNotificationsEnabled()) {
            Intent open = new Intent(context, MainActivity.class)
                    .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("reminder_template", reminder.templateId());
            PendingIntent destination = PendingIntent.getActivity(context, ALARM_ID,
                    open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification notification = new Notification.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_reminder)
                    .setContentTitle("다음 점검 시간입니다")
                    .setContentText(store.template(reminder.templateId()).name())
                    .setContentIntent(destination)
                    .setAutoCancel(true)
                    .build();
            notifications.notify(ALARM_ID, notification);
        }
        store.markReminderDelivered(reminder);
    }
}
