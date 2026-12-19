# Luxin Wish URL Exporter (Android / Kotlin)

Отдельный внешний модуль для приложения **Luxin** (`io.github.d3tal.luxin`), предназначенный для получения и валидации ссылки истории молитв Genshin Impact (**Wish History URL** с `authkey`) на Android:

1. **Wireless ADB (Android 11+, без root и без ПК)** — одноразовое TLS + SPAKE2 сопряжение через уведомление в шторке (`RemoteInput`) или Split-Screen → чтение `logcat` (сначала быстрый проход `logcat -d`, затем живой поток при открытии «Молитвы → История» в Genshin Impact).
2. **Чтение без ADB (`READ_LOGS`, включается в «Настройках модуля»)** — одноразовая выдача права `READ_LOGS` (через Wireless ADB в 1 нажатие или по USB с ПК), сохраняется после перезагрузки. Работает **только при открытом окне модуля** (ограничение Android 13+): сначала откройте в Genshin Impact «Молитвы → История», затем в оверлее Luxin нажмите «Считать молитвы» — откроется модуль, подтвердите системный запрос доступа к логам, и ссылка считается без Wi-Fi и без Wireless ADB.
3. **Ручной ввод** — вставка чистой ссылки или сырого фрагмента `logcat` из буфера обмена с автоматическим извлечением и валидацией параметров.

> Модуль работает полностью оффлайн (не отправляет сетевые запросы к API HoYoverse) и маскирует `authkey` в диагностическом логе.

## Идентификатор и протокол Luxin

- `applicationId`: `io.github.d3tal.luxin.module.wish`
- Intent action: `io.github.d3tal.luxin.module.ACTION_FETCH_WISH_URL` (`CATEGORY_DEFAULT`)
- Метаданные Activity:
  - `luxin.module.id` = `"wish_url"`
  - `luxin.module.protocol_version` = `1`
  - `luxin.module.title` = `"Молитвы (URL)"`
- Входные extras от Luxin:
  - `luxin.extra.PROTOCOL_VERSION` (`Int = 1`)
  - `luxin.extra.DARK_THEME` (`Boolean`)
  - `luxin.extra.AUTO_CAPTURE` (`Boolean`, опционально — сразу считать из `READ_LOGS` при открытии из оверлея)
- Возвращаемые extras (`RESULT_OK`):
  - `luxin.extra.WISH_URL` (`String`)
  - `luxin.extra.AUTHKEY` (`String`)
  - `luxin.extra.AUTHKEY_VER` (`String?`)
  - `luxin.extra.SIGN_TYPE` (`String?`)
  - `luxin.extra.GAME_BIZ` (`String?`)
  - `luxin.extra.REGION` (`String?`)
  - `luxin.extra.LANG` (`String?`)
  - `luxin.extra.API_ENDPOINT` (`String`)
  - `luxin.extra.SOURCE_METHOD` (`"wireless_adb"` | `"local_logcat"` | `"manual"`)
  - `luxin.extra.CAPTURED_AT_MS` (`Long`)

## Сборка

Сборка и unit-тесты запускаются в **GitHub Actions** (`.github/workflows/build-apk.yml`), артефакт: `luxin-wish-exporter-debug`.
Для единой подписи с Luxin поддерживаются секреты репозитория: `LUXIN_KEYSTORE_BASE64`, `LUXIN_KEYSTORE_PASSWORD`, `LUXIN_KEY_ALIAS`, `LUXIN_KEY_PASSWORD`.
