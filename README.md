# AutoDeck

[![CloudTips — Поддержать разработку](https://img.shields.io/badge/CloudTips-%D0%9F%D0%BE%D0%B4%D0%B4%D0%B5%D1%80%D0%B6%D0%B0%D1%82%D1%8C%20%D1%80%D0%B0%D0%B7%D1%80%D0%B0%D0%B1%D0%BE%D1%82%D0%BA%D1%83-2ea44f?style=for-the-badge)](https://pay.cloudtips.ru/p/03133133)

**AutoDeck** — Android-приложение для телефона, которое выводит на штатный дисплей автомобиля (CarbitLink / EasyConnection / QDLink) рабочий стол с любыми приложениями телефона, одновременно эмулируя сессию Android Auto в фоне.

> [!TIP]
> Пробуете новые функции? Скачать [альфа-сборки](https://github.com/d-zelenskiy/AutoDeck/releases?q=alpha) (нестабильно).

> [!IMPORTANT]
> Сейчас поддерживается **только подключение по USB-кабелю**. Беспроводное подключение отключено в интерфейсе: код остался в проекте, но не используется и не поддерживается.

## Загрузки

- **Стабильные релизы:** [Стабильные релизы](https://github.com/d-zelenskiy/AutoDeck/releases)
- **Альфа-сборки (предварительные релизы):** [Альфа-сборки (предварительные релизы)](https://github.com/d-zelenskiy/AutoDeck/releases?q=alpha) — публикуются как предварительные релизы GitHub с тегами `vX.Y.Z-alpha.N`. Исходный код альфы — в [ветке alpha](https://github.com/d-zelenskiy/AutoDeck/tree/alpha).

> [!WARNING]
> Альфа-сборки нестабильны и находятся в работе: возможны ошибки, незавершённые функции и изменения поведения без предупреждения. Для повседневного использования берите стабильный релиз.

## Статус разработки

Лаунчер автомобиля находится в активной разработке. Сейчас в работе:

- классический интерфейс автомобиля и сам лаунчер;
- медиаплеер;
- единые настройки;
- уведомления;
- синтез речи (TTS) и приглушение музыки, офлайн-голоса Piper;
- встроенный голосовой ассистент (временно скрыт в боковой панели, дорабатывается — см. [TODO.md](TODO.md)).

Новые функции могут менять интерфейс и поведение приложения от версии к версии.

## Что делает

- Подключается к головному устройству автомобиля **только по USB-кабелю** через CarbitLink (беспроводное подключение пока отключено в интерфейсе).
- Эмулирует сессию головного устройства Android Auto на телефоне (локальный сервер Android Auto `127.0.0.1:5277`), чтобы Android Auto оставался запущенным в фоне.
- Показывает на экране автомобиля лаунчер AutoDeck с плитками приложений и позволяет открывать **любые приложения телефона** на весь экран (через помощник Wi‑Fi ADB).
- Кнопка **Android Auto** на панели лаунчера переключает экран автомобиля на саму сессию Android Auto без её перезапуска.
- Если Wi‑Fi ADB ещё не настроен, AutoDeck запускает обычный экран Android Auto — настроить Wi‑Fi ADB можно в настройках приложения.

## Скриншоты

<p align="center">
  <img src="screenshots/autodeck_launcher.png" alt="Классический лаунчер AutoDeck на экране автомобиля" width="900">
</p>

<p align="center"><sub>Классический лаунчер AutoDeck на экране автомобиля</sub></p>

<table align="center">
  <tr>
    <td align="center" width="25%">
      <img src="screenshots/theme_home_light.png" alt="Главный экран приложения на телефоне в светлой теме" width="220"><br>
      <sub>Главный экран приложения в светлой теме</sub>
    </td>
    <td align="center" width="25%">
      <img src="screenshots/launcher_light.png" alt="Лаунчер приложений в светлой теме" width="220"><br>
      <sub>Лаунчер приложений в светлой теме</sub>
    </td>
    <td align="center" width="25%">
      <img src="screenshots/theme_dialog_dark.png" alt="Выбор темы экрана — тёмная тема" width="220"><br>
      <sub>Выбор темы экрана — тёмная тема</sub>
    </td>
    <td align="center" width="25%">
      <img src="screenshots/theme_dialog_light.png" alt="Выбор темы экрана — светлая тема" width="220"><br>
      <sub>Выбор темы экрана — светлая тема</sub>
    </td>
  </tr>
</table>

## Работа с выключенным экраном телефона

- Подключение к автомобилю по USB, экран телефона, фоновая сессия Android Auto и лаунчер приложений работают внутри `UsbLinkForegroundService` с `PARTIAL_WAKE_LOCK` — экран телефона можно гасить/блокировать.
- Для запуска/перезапуска сервера Android Auto через Wi‑Fi ADB телефон нужно один раз разблокировать (используется автоматизация интерфейса настроек Android Auto). Если сервер уже запущен, выключение экрана ему не мешает.
- Зеркалирование экрана телефона («Экран телефона») требует разблокировки для выдачи разрешения MediaProjection и при выключенном экране может показывать чёрный экран; режимы Android Auto и лаунчер приложений от экрана телефона не зависят.

## Требования

- Телефон на Android 10+ с установленным Android Auto.
- Автомобиль с CarbitLink / EasyConnection / QDLink.
- USB-кабель для подключения к автомобилю (единственный поддерживаемый способ подключения).
- Для режима лаунчера приложений — включённая «Отладка по Wi‑Fi» на телефоне и одноразовое сопряжение в настройках AutoDeck.

## Поддержать разработку

Если проект полезен, разработку можно поддержать через CloudTips:

**[pay.cloudtips.ru/p/03133133](https://pay.cloudtips.ru/p/03133133)**

## Сборка

Нужны JDK 21 и Android SDK 34.

```bash
./gradlew assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew assembleRelease
```

Релизная сборка подписывается ключом из `keystore.properties`; если его нет — используется `debug.keystore`.

## Архитектура

- `app/src/main/kotlin/dev/caraalink/link/CarSession.kt` — сессия с головным устройством, переключение режимов Android Auto / лаунчер / зеркало.
- `app/src/main/kotlin/dev/caraalink/aa/` — эмуляция протокола головного устройства Android Auto (`AaSessionProbe`, `AaServiceDiscovery`, `AaTlsChannel`).
- `app/src/main/kotlin/dev/caraalink/desktop/` — помощник Wi‑Fi ADB и виртуальный дисплей для запуска произвольных приложений на экране автомобиля.
- `app/src/main/kotlin/dev/caraalink/video/` — виртуальный дисплей автомобиля, кодирование H.264 и экраны статуса.
- `app/src/main/kotlin/dev/caraalink/mirror/` — трансляция экрана телефона.
- `protocol/` — протокол CarbitLink/PXC.

## Автор и лицензия

Разработано dzelenskiy · [github.com/d-zelenskiy](https://github.com/d-zelenskiy)

GPL-3.0 — см. [LICENSE](LICENSE).

Автономный хост Car Apps основан на проектах [F-Auto](https://github.com/malashhab/F-Auto) и [AARE](https://github.com/prototux/AARE) (GPL-3.0-or-later).
