package ua.helloplum;

import android.content.Context;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Безкоштовні циферблати з каталогу виробника. */
final class Catalog {
    private static final String API = "https://api1.qcwxkjvip.com/qcwx/", HOST = "api2.qcwxkjvip.com", HARDWARE = "ND375_V2.2";
    private static final int MAX = 2 * 1024 * 1024;
    private record Item(String bin, String pic) {}
    private final Context context;
    private Map<String, Item> items;

    Catalog(Context context) { this.context = context; }

    private static byte[] get(String url, String token) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(20_000);
            c.setReadTimeout(20_000);
            c.setInstanceFollowRedirects(false);
            if (token != null) c.setRequestProperty("token", token);
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                byte[] b = in.readNBytes(MAX + 1);
                if (b.length > MAX) throw new IOException("Файл завеликий");
                return b;
            }
        } finally { c.disconnect(); }
    }

    private static String fileUrl(String s) throws IOException {
        URL u = new URL(s.replaceFirst("^http:", "https:"));
        if (!"https".equals(u.getProtocol()) || !HOST.equals(u.getHost()) || u.getPort() != -1 || u.getUserInfo() != null) throw new IOException("Неочікувана адреса файлу");
        return u.toString();
    }

    private synchronized Map<String, Item> items() throws IOException, JSONException {
        if (items != null) return items;
        String token = new JSONObject(new String(get(API + "token/getToken?key=qcwx_android", null), StandardCharsets.UTF_8)).getString("data");
        JSONArray a = new JSONObject(new String(get(API + "device-file/list-watch-face?hardwareVersion=" + HARDWARE, token), StandardCharsets.UTF_8)).getJSONArray("data");
        Map<String, Item> out = new LinkedHashMap<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            String name = o.optString("name");
            if (o.optDouble("price", 1) != 0 || !name.matches("[0-9a-f]{16}\\.d[ie]")) continue;
            try { out.put(name, new Item(fileUrl(o.getString("binUrl")), o.optString("preImageUrl"))); } catch (IOException e) { /* чужа адреса */ }
        }
        return items = out;
    }

    byte[] list() throws IOException, JSONException { return new JSONArray(items().keySet()).toString().getBytes(StandardCharsets.UTF_8); }

    /** Перевіряє заголовок файлу й розмір екрана 320×376. */
    static boolean fits(byte[] b) {
        if (b.length < 28 || b[2] != 'J' || b[3] != 'L') return false;
        ByteBuffer d = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        int head = (d.getShort(0) & 0xffff) * 24 + 4;
        return d.getInt(20) == head && b.length > head && (d.getShort(14) & 0xffff) <= 320 && (d.getShort(16) & 0xffff) <= 376;
    }

    byte[] file(String name) throws IOException, JSONException {
        Item i = items().get(name);
        if (i == null) throw new IOException("Немає в каталозі");
        byte[] b = get(i.bin(), null);
        if (!fits(b)) throw new IOException("Файл не підходить до цього годинника");
        return b;
    }

    private static boolean image(byte[] b) {
        return b.length > 8 && ((b[0] & 255) == 0x89 && b[1] == 'P' || b[0] == 'G' && b[1] == 'I' && b[2] == 'F' || (b[0] & 255) == 0xff && (b[1] & 255) == 0xd8);
    }

    byte[] picture(String id) throws IOException, JSONException {
        try (InputStream in = context.getAssets().open("faces/" + id + ".png")) {
            return in.readAllBytes();
        } catch (FileNotFoundException e) { /* не вбудована, шукаємо далі */ }
        File cached = new File(context.getCacheDir(), id + ".png");
        if (cached.exists()) return Files.readAllBytes(cached.toPath());
        Item i = items().get(id + ".di");
        if (i == null) i = items().get(id + ".de");
        if (i == null || i.pic().isEmpty()) return null;
        byte[] b = get(fileUrl(i.pic()), null);
        if (!image(b)) return null;
        File tmp = File.createTempFile("pic", null, context.getCacheDir());
        Files.write(tmp.toPath(), b);
        if (!tmp.renameTo(cached)) tmp.delete();
        return b;
    }
}
