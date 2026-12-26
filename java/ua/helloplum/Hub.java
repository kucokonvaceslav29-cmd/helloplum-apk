package ua.helloplum;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.List;
import java.util.function.Consumer;
import org.json.JSONArray;

/**
 * Єдиний на процес власник зв'язку: ним користуються і вікно, і служба сповіщень.
 * Коли сповіщення ввімкнено, зв'язок лишається після закриття вікна й сам відновлюється.
 * Усі методи — лише з головного потоку.
 */
final class Hub {
    private static Hub instance;
    static Hub get(Context c) {
        if (instance == null) instance = new Hub(c.getApplicationContext());
        return instance;
    }

    private record Item(byte[][] packets, long time) {}
    private static final long STALE = 10 * 60_000, GAP = 3500;

    final Prefs prefs;
    private final Context context;
    private final BleLink link;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Item> queue = new ArrayDeque<>();
    private final Runnable pump = this::pump, reconnect = this::reconnect;
    private Consumer<String> ui;
    private Object listener;
    private final ArrayDeque<String> journal = new ArrayDeque<>();
    private long nextPush;
    private int misses;

    private Hub(Context c) {
        context = c;
        prefs = new Prefs(c);
        link = new BleLink(c, this::on);
        c.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                if (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) == BluetoothAdapter.STATE_ON) { misses = 0; later(1500); }
            }
        }, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), Context.RECEIVER_NOT_EXPORTED);
    }

    boolean listening() { return listener != null; }
    boolean active() { return listening() && prefs.enabled() && !prefs.paused(); }
    boolean ready() { return link.ready(); }
    boolean write(String line) { return link.write(line); }

    void attach(Consumer<String> screen) { ui = screen; }
    void detach(Consumer<String> screen) {
        if (ui != screen) return;
        ui = null;
        if (!active()) link.close();
    }

    /** Користувач натиснув «Підключити». */
    void open() {
        prefs.paused(false);
        main.removeCallbacks(reconnect);
        if (link.ready()) say(link.readyLine()); else link.open();
    }
    /** Користувач натиснув «Від'єднати»: до наступного підключення не відновлюємо зв'язок і в тлі. */
    void close() {
        prefs.paused(true);
        main.removeCallbacks(reconnect);
        queue.clear();
        link.close();
    }

    /** Система може створити нову службу раніше, ніж знищить стару, тому запізніле «відключено» від старої ігноруємо. */
    void listen(Object service) { if (listener != service) { listener = service; changed(); } }
    void unlisten(Object service) { if (listener == service) { listener = null; changed(); } }
    private void changed() { refresh(); say("LISTEN " + listening()); }

    /** Журнал для вкладки «Сповіщення»: час, застосунок і результат, без тексту повідомлень. Живе лише в пам'яті. */
    void note(String app, String result) {
        journal.addFirst(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + "|" + app + "|" + result);
        while (journal.size() > 30) journal.removeLast();
        say("JOURNAL " + journal());
    }
    String journal() { return new JSONArray(journal).toString(); }

    void refresh() {
        if (active()) {
            if (link.ready()) enablePush(); else later(500);
        } else {
            main.removeCallbacks(reconnect);
            queue.clear();
            if (ui == null) link.close();
        }
    }

    private void later(long ms) { main.removeCallbacks(reconnect); if (active()) main.postDelayed(reconnect, ms); }
    private void reconnect() {
        if (!active() || link.busy() || prefs.address() == null) return;
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return;
        link.openQuiet(prefs.address(), prefs.addressType());
    }

    private void say(String line) { if (ui != null) ui.accept(line); }
    private void on(String line) {
        if (line.startsWith("READY ")) {
            misses = 0;
            prefs.device(link.address(), link.addressType());
            if (active()) enablePush();
        } else if (line.startsWith("FAIL ")) {
            // Без сигналу паузи ростуть до 5 хвилин, щоб не витрачати батарею.
            later(Math.min(300_000, 5000L << Math.min(misses++, 6)));
            if (line.equals("FAIL quiet")) return;
        }
        say(line);
    }

    /** Те саме, що робить застосунок виробника: повідомити тип телефона й дозволити всі види сповіщень. */
    private void enablePush() {
        link.push(Push.packet(0x04, 2, 14, 'P', 'l', 'u', 'm'));
        link.push(Push.packet(0x60, 0xff, 0x9f));
        nextPush = Math.max(nextPush, SystemClock.elapsedRealtime() + 2000);
        kick();
    }

    void message(Messengers.App app, String who, String text) {
        who = Push.clean(who);
        String body = Push.clean(text);
        if (body.isEmpty() && !text.isBlank()) body = "(емодзі)";
        boolean own = app.type() != Messengers.SMS && prefs.icons();
        String line = who;
        if (!prefs.senderOnly() && !body.isEmpty()) line = who.isEmpty() ? body : who + ": " + body;
        if (!own && !app.tag().equals("SMS")) line = app.tag() + " " + line;
        push(own ? app.type() : Messengers.SMS, line);
        note(app.name(), link.ready() ? "sent" : "waiting");
    }
    boolean test() {
        if (!link.ready()) return false;
        push(Messengers.SMS, "TG Hello Plum: сповіщення працюють");
        return true;
    }

    private void push(int type, String line) {
        if (prefs.latin()) line = Push.latin(line);
        for (String page : Push.pages(line, prefs.pages())) {
            List<byte[]> p = Push.packets(type, page);
            queue.add(new Item(p.toArray(new byte[0][]), SystemClock.elapsedRealtime()));
        }
        while (queue.size() > 20) queue.poll();
        if (link.ready()) kick(); else later(0);
    }
    private void kick() {
        main.removeCallbacks(pump);
        main.postDelayed(pump, Math.max(0, nextPush - SystemClock.elapsedRealtime()));
    }
    private void pump() {
        long now = SystemClock.elapsedRealtime();
        while (!queue.isEmpty() && now - queue.peek().time() > STALE) queue.poll();
        if (queue.isEmpty() || !link.ready()) return;
        // Під час встановлення циферблата не втручаємося.
        if (now - link.lastBulk() < 3000) { nextPush = now + 3000; kick(); return; }
        for (byte[] p : queue.poll().packets()) link.push(p);
        nextPush = now + GAP;
        kick();
    }
}
