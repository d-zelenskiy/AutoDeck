# AutoDeck

**AutoDeck** — Android-приложение для телефона, которое выводит на штатный дисплей автомобиля (CarbitLink / EasyConnection / QDLink) рабочий стол с любыми приложениями телефона, одновременно эмулируя сессию Android Auto в фоне.

## Что делает

- Подключается к головному устройству автомобиля **только по USB-кабелю** через CarbitLink (беспроводное подключение пока отключено в интерфейсе).
- Эмулирует head-unit сессию Android Auto на телефоне (локальный сервер Android Auto `127.0.0.1:5277`), чтобы Android Auto оставался запущенным в фоне.
- Показывает на экране автомобиля лаунчер AutoDeck с плитками приложений и позволяет открывать **любые приложения телефона** на весь экран (через Wi‑Fi ADB helper).
- Кнопка **Android Auto** на панели лаунчера переключает экран автомобиля на саму AA-сессию без её перезапуска.
- Если Wi‑Fi ADB ещё не настроен, AutoDeck запускает обычный экран Android Auto — настроить Wi‑Fi ADB можно в настройках приложения.

## Работа с выключенным экраном телефона

- Подключение к автомобилю по USB, экран телефона, фоновая сессия Android Auto и лаунчер приложений работают внутри `UsbLinkForegroundService` с `PARTIAL_WAKE_LOCK` — экран телефона можно гасить/блокировать.
- Для запуска/перезапуска сервера Android Auto через Wi‑Fi ADB телефон нужно один раз разблокировать (используется UI-автоматизация настроек AA). Если сервер уже запущен, выключение экрана ему не мешает.
- Зеркалирование экрана телефона («Экран телефона») требует разблокировки для выдачи разрешения MediaProjection и при выключенном экране может показывать чёрный экран; режимы AA и лаунчер приложений от экрана телефона не зависят.

## Требования

- Телефон на Android 10+ с установленным Android Auto.
- Автомобиль с CarbitLink / EasyConnection / QDLink.
- Для режима лаунчера приложений — включённая «Отладка по Wi‑Fi» на телефоне и одноразовое сопряжение в настройках AutoDeck.

## Сборка

Нужны JDK 21 и Android SDK 34.

```bash
./gradlew assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew assembleRelease
```

Release-сборка подписывается ключом из `keystore.properties`; если его нет — используется `debug.keystore`.

## Архитектура

- `app/src/main/kotlin/dev/caraalink/link/CarSession.kt` — сессия с головным устройством, переключение режимов AA / лаунчер / зеркало.
- `app/src/main/kotlin/dev/caraalink/aa/` — эмуляция head-unit протокола Android Auto (`AaSessionProbe`, `AaServiceDiscovery`, `AaTlsChannel`).
- `app/src/main/kotlin/dev/caraalink/desktop/` — Wi‑Fi ADB helper и виртуальный дисплей для запуска произвольных приложений на экране автомобиля.
- `app/src/main/kotlin/dev/caraalink/video/` — виртуальный дисплей автомобиля, кодирование H.264 и экраны статуса.
- `app/src/main/kotlin/dev/caraalink/mirror/` — трансляция экрана телефона.
- `protocol/` — протокол CarbitLink/PXC.

## Автор и лицензия

Разработано dzelenskiy · [github.com/d-zelenskiy](https://github.com/d-zelenskiy)

GPL-3.0 — см. [LICENSE](LICENSE).

Standalone Car Apps host is based on [F-Auto](https://github.com/malashhab/F-Auto) / [AARE](https://github.com/prototux/AARE) (GPL-3.0-or-later).
