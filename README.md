# Hello Plum

Застосунок для Android 14+, який керує годинником C_Hello plum через Bluetooth: кроки, пульс, SpO₂, циферблати, сповіщення месенджерів, налаштування вигляду.

- `assets/` — інтерфейс (HTML/JS) і протокол годинника
- `java/` — Bluetooth, служба сповіщень, каталог циферблатів
- `res/`, `AndroidManifest.xml` — ресурси й дозволи

## Збірка

Потрібні JDK 17+, `aapt2`, `zipalign`, `apksigner`, `android.jar` (API 36) і `r8.jar`.

```sh
KEYSTORE=/шлях/plum.p12 KEY_PASS=… ANDROID_JAR=/шлях/android.jar R8_JAR=/шлях/r8.jar ./build.sh
```

Результат — `HelloPlum-2.1.apk`. Ключ підпису в репозиторії не зберігається. Оновлення поверх установленої версії має бути підписане тим самим ключем.
