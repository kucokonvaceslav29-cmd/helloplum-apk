package ua.helloplum;

import android.app.Notification;
import android.app.NotificationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Читає сповіщення лише вибраних месенджерів і передає їх на годинник. Нічого не зберігає й не надсилає в мережу. */
public final class NotifyService extends NotificationListenerService {
    // Останнє передане для кожного чату: месенджери оновлюють те саме сповіщення кілька разів.
    private final Map<String, String> seen = new LinkedHashMap<>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) { return size() > 200; }
    };

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Long> forwarded = new HashMap<>();

    @Override public void onListenerConnected() { Hub.get(this).listen(this); }
    @Override public void onListenerDisconnected() { Hub.get(this).unlisten(this); }
    @Override public void onDestroy() { main.removeCallbacksAndMessages(null); Hub.get(this).unlisten(this); super.onDestroy(); }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        Hub hub = Hub.get(this);
        hub.listen(this);
        Notification n = sbn.getNotification();
        Messengers.App app = Messengers.ALL.get(sbn.getPackageName());
        if (app == null) {
            if (Notification.CATEGORY_MESSAGE.equals(n.category)) hub.note(sbn.getPackageName(), "unknown");
            return;
        }
        if (sbn.isOngoing()) return;
        try {
            if ((n.flags & Notification.FLAG_GROUP_SUMMARY) == 0) handle(hub, app, sbn);
            // Зведення потрібне, лише якщо застосунок не показав самих повідомлень.
            else main.postDelayed(() -> { if (alone(sbn)) handle(hub, app, sbn); }, 1500);
        } catch (RuntimeException e) {
            hub.note(app.name(), "error " + e.getClass().getSimpleName());
        }
    }

    private boolean alone(StatusBarNotification summary) {
        Long last = forwarded.get(summary.getPackageName());
        if (last != null && SystemClock.elapsedRealtime() - last < 5000) return false;
        StatusBarNotification[] all;
        try { all = getActiveNotifications(); } catch (RuntimeException e) { return false; } // службу вже від'єднано
        if (all == null) return false;
        for (StatusBarNotification s : all)
            if (s.getPackageName().equals(summary.getPackageName()) && (s.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) == 0
                && s.getGroupKey().equals(summary.getGroupKey())) return false;
        return true;
    }

    private void handle(Hub hub, Messengers.App app, StatusBarNotification sbn) {
        Prefs prefs = hub.prefs;
        Notification n = sbn.getNotification();
        Bundle x = n.extras;
        String who = str(x.getCharSequence(Notification.EXTRA_TITLE)), text = str(x.getCharSequence(Notification.EXTRA_TEXT));
        long when = n.when;
        Parcelable[] raw = x.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable.class);
        if (raw != null && raw.length > 0) {
            List<Notification.MessagingStyle.Message> all = Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw);
            if (!all.isEmpty()) {
                Notification.MessagingStyle.Message last = all.get(all.size() - 1);
                if (last.getSenderPerson() == null) {
                    // Без відправника — власна відповідь, якщо решта підписані; інакше застосунок просто не підписує повідомлення.
                    for (Notification.MessagingStyle.Message m : all) if (m.getSenderPerson() != null) return;
                } else {
                    String name = str(last.getSenderPerson().getName());
                    if (!name.isEmpty()) who = name;
                }
                if (!str(last.getText()).isEmpty()) text = str(last.getText());
                when = last.getTimestamp();
            }
        }
        if (who.isEmpty() && text.isEmpty()) { hub.note(app.name(), "empty"); return; }
        String mark = when + "|" + who + "|" + text;
        if (mark.equals(seen.put(sbn.getKey(), mark))) return;

        String skip = skip(prefs, sbn.getPackageName());
        if (skip != null) { hub.note(app.name(), skip); return; }
        forwarded.put(sbn.getPackageName(), SystemClock.elapsedRealtime());
        hub.message(app, who, text);
    }

    /** Причина не передавати або null. */
    private String skip(Prefs prefs, String pkg) {
        if (!prefs.enabled()) return "disabled";
        if (prefs.paused()) return "paused";
        if (prefs.off().contains(pkg)) return "off";
        if (prefs.screenOff() && getSystemService(PowerManager.class).isInteractive()) return "screen";
        if (prefs.dnd() && getSystemService(NotificationManager.class).getCurrentInterruptionFilter() > NotificationManager.INTERRUPTION_FILTER_ALL) return "dnd";
        LocalTime t = LocalTime.now();
        if (prefs.quiet() && Prefs.inQuiet(t.getHour() * 60 + t.getMinute(), prefs.quietFrom(), prefs.quietTo())) return "quiet";
        return null;
    }

    private static String str(CharSequence s) { return s == null ? "" : s.toString(); }
}
