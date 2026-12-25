package ua.helloplum;

import android.app.Notification;
import android.app.NotificationManager;
import android.os.Bundle;
import android.os.Parcelable;
import android.os.PowerManager;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Читає сповіщення лише вибраних месенджерів і передає їх на годинник. Нічого не зберігає й не надсилає в мережу. */
public final class NotifyService extends NotificationListenerService {
    // Останнє передане для кожного чату: месенджери оновлюють те саме сповіщення кілька разів.
    private final Map<String, String> seen = new LinkedHashMap<>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) { return size() > 200; }
    };

    @Override public void onListenerConnected() { Hub.get(this).listening(true); }
    @Override public void onListenerDisconnected() { Hub.get(this).listening(false); }
    @Override public void onDestroy() { Hub.get(this).listening(false); super.onDestroy(); }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn, RankingMap ranks) {
        Hub hub = Hub.get(this);
        Prefs prefs = hub.prefs;
        Messengers.App app = Messengers.ALL.get(sbn.getPackageName());
        if (app == null || !prefs.enabled() || prefs.paused() || prefs.off().contains(sbn.getPackageName())) return;
        Notification n = sbn.getNotification();
        if (sbn.isOngoing() || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        Bundle x = n.extras;
        String who = str(x.getCharSequence(Notification.EXTRA_TITLE)), text = str(x.getCharSequence(Notification.EXTRA_TEXT));
        long when = n.when;
        Parcelable[] raw = x.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable.class);
        if (raw != null && raw.length > 0) {
            List<Notification.MessagingStyle.Message> all = Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw);
            if (!all.isEmpty()) {
                Notification.MessagingStyle.Message last = all.get(all.size() - 1);
                if (last.getSenderPerson() == null) return; // власна відповідь
                String name = str(last.getSenderPerson().getName());
                if (!name.isEmpty()) who = name;
                text = str(last.getText());
                when = last.getTimestamp();
            }
        }
        if (who.isEmpty() && text.isEmpty()) return;
        String mark = when + "|" + who + "|" + text;
        if (mark.equals(seen.put(sbn.getKey(), mark))) return;

        if (prefs.skipSilent()) {
            Ranking r = new Ranking();
            if (ranks.getRanking(sbn.getKey(), r) && (r.getImportance() < NotificationManager.IMPORTANCE_DEFAULT || !r.matchesInterruptionFilter())) return;
        }
        if (prefs.screenOff() && getSystemService(PowerManager.class).isInteractive()) return;
        LocalTime t = LocalTime.now();
        if (prefs.quiet() && Prefs.inQuiet(t.getHour() * 60 + t.getMinute(), prefs.quietFrom(), prefs.quietTo())) return;
        hub.message(app, who, text);
    }

    private static String str(CharSequence s) { return s == null ? "" : s.toString(); }
}
