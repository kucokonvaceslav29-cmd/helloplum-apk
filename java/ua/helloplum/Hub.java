package ua.helloplum;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.List;
import java.util.function.Consumer;
import org.json.JSONArray;

/**
 * Єдиний на процес власник зв'язку: ним користуються і вікно, і служба сповіщень.
 * В економному режимі поза вікном зв'язок є лише на час передачі сповіщень; інакше він постійний і сам відновлюється.
 * Усі методи — лише з головного потоку.
 */
final class Hub {
    private static Hub instance;
    static Hub get(Context c) {
        if (instance == null) instance = new Hub(c.getApplicationContext());
        return instance;
    }

    private record Item(byte[][] packets, long time, Note note) {}
    static final class Note {
        final String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")), app;
        String result;
        Note(String app, String result) { this.app = app; this.result = result; }
    }
    private static final long STALE = 10 * 60_000, GAP = 3500, LINGER = 10_000, AWAY = 60_000;

    final Prefs prefs;
    private final Context context;
    private final BleLink link;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Item> queue = new ArrayDeque<>();
    private final Runnable pump = this::pump, reconnect = this::reconnect, settle = this::settle;
    private Consumer<String> ui;
    private Object listener;
    private final ArrayDeque<Note> journal = new ArrayDeque<>();
    private long nextPush, idleAt, soundAt = -10_000;
    /** visible — вікно на екрані; background — сеанс почато без вікна; restore — вікно мало зв'язок, його варто відновити. */
    private boolean visible, background, restore;
    private final PowerManager.WakeLock wake;
    private Ringtone ringtone;
    private int misses;

    private Hub(Context c) {
        context = c;
        prefs = new Prefs(c);
        link = new BleLink(c, this::on);
        wake = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "helloplum:push");
        wake.setReferenceCounted(false);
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
        visible = false;
        if (!active()) link.close(); else away(1000);
    }
    void visible(boolean on) {
        visible = on;
        if (on) main.removeCallbacks(settle); else away(AWAY);
    }
    private void away(long ms) { idleAt = SystemClock.elapsedRealtime() + ms; settle(); }

    /** Чи потрібен зараз зв'язок, який Hub має встановити сам. */
    private boolean wanted() { return active() && (!prefs.economy() || !queue.isEmpty() || visible && restore); }

    /** В економному режимі розриває зв'язок, коли вікна немає на екрані й передавати нічого. */
    private void settle() {
        main.removeCallbacks(settle);
        expire();
        if (!prefs.economy() || visible) return;
        if (!queue.isEmpty()) { main.postDelayed(settle, 30_000); return; }
        long wait = Math.max(idleAt, link.lastBulk() + 5000) - SystemClock.elapsedRealtime();
        if (wait > 0) { main.postDelayed(settle, wait); return; }
        main.removeCallbacks(reconnect);
        misses = 0;
        restore = false;
        if (link.busy()) {
            link.close();
            if (!background) say("FAIL idle");
        }
        if (wake.isHeld()) wake.release();
    }
    private void drop(Item i, String why) { if (i.note().result.equals("waiting")) mark(i.note(), why); }
    private void clear(String why) { while (!queue.isEmpty()) drop(queue.poll(), why); }
    private void expire() {
        long now = SystemClock.elapsedRealtime();
        while (!queue.isEmpty() && now - queue.peek().time() > STALE) drop(queue.poll(), "expired");
    }

    /** Користувач натиснув «Підключити». */
    void open() {
        prefs.paused(false);
        main.removeCallbacks(reconnect);
        background = false;
        restore = true;
        if (link.ready()) say(link.readyLine()); else link.open();
    }
    /** Користувач натиснув «Від'єднати»: за постійного зв'язку це ще й пауза для сповіщень. */
    void close() {
        prefs.paused(true);
        restore = false;
        main.removeCallbacks(reconnect);
        clear("closed");
        link.close();
    }

    /** Система може створити нову службу раніше, ніж знищить стару, тому запізніле «відключено» від старої ігноруємо. */
    void listen(Object service) { if (listener != service) { listener = service; changed(); } }
    void unlisten(Object service) { if (listener == service) { listener = null; changed(); } }
    private void changed() { refresh(); say("LISTEN " + listening()); }

    /** Журнал для вкладки «Сповіщення»: час, застосунок і результат, без тексту повідомлень. Живе лише в пам'яті. */
    Note note(String app, String result) {
        Note n = new Note(app, result);
        journal.addFirst(n);
        while (journal.size() > 30) journal.removeLast();
        say("JOURNAL " + journal());
        return n;
    }
    private void mark(Note n, String result) { n.result = result; say("JOURNAL " + journal()); }
    String journal() {
        JSONArray out = new JSONArray();
        for (Note n : journal) out.put(n.time + "|" + n.app + "|" + n.result);
        return out.toString();
    }

    void refresh() {
        if (active()) {
            if (link.ready()) enablePush(); else later(500);
            settle();
        } else {
            main.removeCallbacks(reconnect);
            clear("disabled");
            if (ui == null) link.close();
        }
    }

    private void later(long ms) { main.removeCallbacks(reconnect); if (wanted()) main.postDelayed(reconnect, ms); }
    private void reconnect() {
        expire();
        if (!wanted() || link.busy() || prefs.address() == null) return;
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return;
        background = !visible;
        int type = prefs.addressType();
        // До Android 15 система не каже тип адреси, тому друга швидка спроба пробує інший.
        if (type < 0 && misses == 1) type = BluetoothDevice.ADDRESS_TYPE_RANDOM;
        link.openQuiet(prefs.address(), type, !prefs.economy() || misses >= 2);
    }

    private void say(String line) { if (ui != null) ui.accept(line); }
    private void on(String line) {
        if (line.startsWith("READY ")) {
            misses = 0;
            prefs.device(link.address(), link.addressType());
            if (active()) enablePush();
        } else if (line.startsWith("FAIL ")) {
            // Без сигналу паузи ростуть до 5 хвилин, щоб не витрачати батарею.
            misses++;
            later(prefs.economy() && misses <= 2 ? 1000 : Math.min(300_000, 5000L << Math.min(misses - 1, 6)));
            if (line.equals("FAIL quiet")) return;
        }
        if (!background) say(line);
    }

    /** Те саме, що робить застосунок виробника: повідомити тип телефона й дозволити всі види сповіщень. */
    private void enablePush() {
        link.push(Push.packet(0x04, 2, 14, 'P', 'l', 'u', 'm'));
        link.push(Push.packet(0x60, 0xff, 0x9f));
        nextPush = Math.max(nextPush, SystemClock.elapsedRealtime() + 1000);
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
        push(own ? app.type() : Messengers.SMS, line, note(app.name(), "waiting"));
    }
    boolean test() {
        if (!link.ready() && (!active() || prefs.address() == null)) return false;
        push(Messengers.SMS, "TG Hello Plum: сповіщення працюють", note("Пробне", "waiting"));
        return true;
    }

    /** Грає через гучність сповіщень, тож беззвучний режим телефона діє як завжди. */
    private void sound() {
        long now = SystemClock.elapsedRealtime();
        if (!prefs.sound() || now - soundAt < 2000) return;
        soundAt = now;
        ringtone = null;
        if (!prefs.soundUri().isEmpty()) ringtone = RingtoneManager.getRingtone(context, Uri.parse(prefs.soundUri()));
        if (ringtone == null) ringtone = RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION));
        if (ringtone == null) return;
        ringtone.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        ringtone.play();
    }

    private void push(int type, String line, Note note) {
        sound();
        if (!visible) wake.acquire(60_000);
        if (prefs.latin()) line = Push.latin(line);
        for (String page : Push.pages(line, prefs.pages())) {
            List<byte[]> p = Push.packets(type, page);
            queue.add(new Item(p.toArray(new byte[0][]), SystemClock.elapsedRealtime(), note));
        }
        while (queue.size() > 20) drop(queue.poll(), "expired");
        if (link.ready()) kick(); else { misses = 0; later(0); }
        settle();
    }
    private void kick() {
        main.removeCallbacks(pump);
        main.postDelayed(pump, Math.max(0, nextPush - SystemClock.elapsedRealtime()));
    }
    private void pump() {
        long now = SystemClock.elapsedRealtime();
        expire();
        if (queue.isEmpty() || !link.ready()) return;
        // Під час встановлення циферблата не втручаємося.
        if (now - link.lastBulk() < 3000) { nextPush = now + 3000; kick(); return; }
        Item item = queue.poll();
        for (byte[] p : item.packets()) link.push(p);
        drop(item, "sent");
        idleAt = now + LINGER;
        nextPush = now + GAP;
        kick();
        settle();
    }
}
