package ua.helloplum;

import java.util.LinkedHashMap;
import java.util.Map;

/** Відомі месенджери. Типи — з PushMsgUintReq у SDK виробника; для решти годинник має лише SMS. */
final class Messengers {
    static final int SMS = 1, WECHAT = 3, FACEBOOK = 5, WHATSAPP = 6, TWITTER = 7, LINE = 9;

    /** tag — коротка позначка в тексті, коли власного типу немає. */
    record App(String name, int type, String tag) {}

    static final Map<String, App> ALL = new LinkedHashMap<>();
    static {
        ALL.put("org.telegram.messenger", new App("Telegram", SMS, "TG"));
        ALL.put("org.telegram.messenger.web", new App("Telegram (із сайту)", SMS, "TG"));
        ALL.put("org.thunderdog.challegram", new App("Telegram X", SMS, "TG"));
        ALL.put("com.whatsapp", new App("WhatsApp", WHATSAPP, "WA"));
        ALL.put("com.whatsapp.w4b", new App("WhatsApp Business", WHATSAPP, "WA"));
        ALL.put("com.viber.voip", new App("Viber", SMS, "Viber"));
        ALL.put("org.thoughtcrime.securesms", new App("Signal", SMS, "Signal"));
        ALL.put("com.facebook.orca", new App("Messenger", FACEBOOK, "FB"));
        ALL.put("com.instagram.android", new App("Instagram", SMS, "Insta"));
        ALL.put("com.google.android.apps.messaging", new App("Google Повідомлення", SMS, "SMS"));
        ALL.put("com.samsung.android.messaging", new App("Повідомлення Samsung", SMS, "SMS"));
        ALL.put("com.android.mms", new App("SMS", SMS, "SMS"));
        ALL.put("com.discord", new App("Discord", SMS, "Discord"));
        ALL.put("com.Slack", new App("Slack", SMS, "Slack"));
        ALL.put("com.microsoft.teams", new App("Teams", SMS, "Teams"));
        ALL.put("com.google.android.apps.dynamite", new App("Google Chat", SMS, "Chat"));
        ALL.put("jp.naver.line.android", new App("LINE", LINE, "LINE"));
        ALL.put("com.tencent.mm", new App("WeChat", WECHAT, "WeChat"));
        ALL.put("com.twitter.android", new App("X", TWITTER, "X"));
    }

    private Messengers() {}
}
