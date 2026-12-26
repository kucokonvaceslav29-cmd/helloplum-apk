package ua.helloplum;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Налаштування сповіщень. Живуть тут, а не в WebView, бо потрібні й коли застосунок закрито. */
final class Prefs {
    private final SharedPreferences store;
    Prefs(Context c) { store = c.getSharedPreferences("plum", Context.MODE_PRIVATE); }

    boolean enabled() { return store.getBoolean("enabled", false); }
    boolean senderOnly() { return store.getBoolean("senderOnly", false); }
    boolean latin() { return store.getBoolean("latin", false); }
    /** Власні типи WhatsApp тощо; без цього все йде як SMS, що годинник показує надійно. */
    boolean icons() { return store.getBoolean("icons", false); }
    boolean screenOff() { return store.getBoolean("screenOff", false); }
    boolean dnd() { return store.getBoolean("dnd", false); }
    boolean quiet() { return store.getBoolean("quiet", false); }
    int quietFrom() { return store.getInt("quietFrom", 22 * 60); }
    int quietTo() { return store.getInt("quietTo", 7 * 60); }
    int pages() { return store.getInt("pages", 2); }
    Set<String> off() { return store.getStringSet("off", Set.of()); }

    /** Підключатися лише на час передачі сповіщення. */
    boolean economy() { return store.getBoolean("economy", true); }
    boolean sound() { return store.getBoolean("sound", true); }
    /** Порожньо — звук сповіщень телефона. */
    String soundUri() { return store.getString("soundUri", ""); }
    void soundUri(String uri) { store.edit().putString("soundUri", uri).apply(); }

    /** «Від'єднати» зупиняє сповіщення лише за постійного зв'язку: в економному режимі розрив — звичайний стан. */
    boolean paused() { return !economy() && store.getBoolean("paused", false); }
    void paused(boolean on) { store.edit().putBoolean("paused", on).apply(); }
    String address() { return store.getString("address", null); }
    int addressType() { return store.getInt("addressType", -1); }
    void device(String address, int type) { store.edit().putString("address", address).putInt("addressType", type).apply(); }

    static boolean inQuiet(int now, int from, int to) {
        return from <= to ? now >= from && now < to : now >= from || now < to;
    }

    String json() {
        try {
            return new JSONObject().put("enabled", enabled()).put("senderOnly", senderOnly()).put("latin", latin()).put("icons", icons())
                .put("screenOff", screenOff()).put("dnd", dnd()).put("quiet", quiet())
                .put("economy", economy()).put("sound", sound()).put("quietFrom", quietFrom()).put("quietTo", quietTo()).put("pages", pages()).put("off", new JSONArray(off())).toString();
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    void save(String json) throws JSONException {
        JSONObject o = new JSONObject(json);
        SharedPreferences.Editor e = store.edit();
        for (String k : new String[] {"enabled", "senderOnly", "latin", "icons", "screenOff", "dnd", "quiet", "economy", "sound"}) e.putBoolean(k, o.getBoolean(k));
        e.putInt("quietFrom", Math.floorMod(o.getInt("quietFrom"), 1440));
        e.putInt("quietTo", Math.floorMod(o.getInt("quietTo"), 1440));
        e.putInt("pages", Math.max(1, Math.min(4, o.getInt("pages"))));
        JSONArray a = o.getJSONArray("off");
        Set<String> off = new HashSet<>();
        for (int i = 0; i < a.length(); i++) if (Messengers.ALL.containsKey(a.getString(i))) off.add(a.getString(i));
        e.putStringSet("off", off).apply();
    }
}
