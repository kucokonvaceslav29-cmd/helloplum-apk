package ua.helloplum;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Готує текст і пакети сповіщень (команда 0x72): до 4 частин по 11 байтів UTF-8 на одне сповіщення. */
final class Push {
    static final int LIMIT = 44;
    private static final String CYR = "абвгґдеєжзиіїйклмнопрстуфхцчшщьюя";
    private static final String[] LAT = {"a", "b", "v", "h", "g", "d", "e", "ie", "zh", "z", "y", "i", "i", "i", "k", "l", "m", "n",
        "o", "p", "r", "s", "t", "u", "f", "kh", "ts", "ch", "sh", "shch", "", "iu", "ia"};

    private Push() {}

    static byte[] packet(int... bytes) {
        byte[] p = new byte[16];
        int sum = 0;
        for (int i = 0; i < bytes.length; i++) { p[i] = (byte) bytes[i]; sum += bytes[i] & 255; }
        p[15] = (byte) sum;
        return p;
    }

    /** Прибирає емодзі та керівні символи, яких немає у шрифті годинника. */
    static String clean(String s) {
        StringBuilder out = new StringBuilder();
        s.codePoints().forEach(c -> {
            int t = Character.getType(c);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) out.append(' ');
            else if (c <= 0xffff && t != Character.CONTROL && t != Character.FORMAT && t != Character.SURROGATE
                && t != Character.OTHER_SYMBOL && t != Character.NON_SPACING_MARK && t != Character.ENCLOSING_MARK) out.appendCodePoint(c);
        });
        return out.toString().replaceAll(" +", " ").trim();
    }

    static String latin(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) {
            char low = Character.toLowerCase(c);
            int i = CYR.indexOf(low);
            if (i < 0) { out.append(c); continue; }
            String l = LAT[i];
            out.append(low != c && !l.isEmpty() ? Character.toUpperCase(l.charAt(0)) + l.substring(1) : l);
        }
        return out.toString();
    }

    private static int size(String s) { return s.getBytes(StandardCharsets.UTF_8).length; }

    /** Ділить на сторінки до 44 байтів, за змоги між словами; зайве відкидає. */
    static List<String> pages(String text, int max) {
        List<String> out = new ArrayList<>();
        String rest = text.trim();
        while (!rest.isEmpty() && out.size() < max) {
            int end = 0, bytes = 0;
            while (end < rest.length()) {
                int step = Character.charCount(rest.codePointAt(end)), n = size(rest.substring(end, end + step));
                if (bytes + n > LIMIT) break;
                bytes += n; end += step;
            }
            if (end < rest.length() && out.size() + 1 < max) {
                int space = rest.lastIndexOf(' ', end);
                if (space > end / 2) end = space;
            }
            out.add(rest.substring(0, end).trim());
            rest = rest.substring(end).trim();
        }
        return out;
    }

    static List<byte[]> packets(int type, String page) {
        byte[] b = page.getBytes(StandardCharsets.UTF_8);
        int total = Math.max(1, (b.length + 10) / 11);
        List<byte[]> out = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            byte[] part = Arrays.copyOfRange(b, i * 11, Math.min(b.length, i * 11 + 11));
            int[] p = new int[4 + part.length];
            p[0] = 0x72; p[1] = type; p[2] = total; p[3] = i + 1;
            for (int k = 0; k < part.length; k++) p[4 + k] = part[k];
            out.add(packet(p));
        }
        return out;
    }
}
