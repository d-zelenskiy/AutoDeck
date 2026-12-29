# TODO

## Голосовой ассистент (временно скрыт)

Иконка микрофона временно скрыта в боковой панели Classic UI; код ассистента сохранён
(`actions.assistant()`, `VoiceAssistantController`, `AssistantVoiceBar`) и может быть возвращён.

- [ ] Доработать встроенного голосового ассистента и вернуть иконку микрофона в боковую панель Classic.
- [ ] Проверить на устройстве команды: навигация, погода, звонки, музыка, ответ на сообщение, открытие приложений.
- [ ] Проверить распознавание речи (локальный/сетевой движок), состояния панели и голосовые ответы TTS.
- [ ] Проверить геокодинг погоды, контакты, громкость/фокус и автозакрытие панели.

## Референсы и лицензии (внешние репозитории)

- [prototux/AARE](https://github.com/prototux/AARE) — открытая реализация телефонной стороны Android Auto (**GPL-3.0**): идеи, протокольные факты и UX-паттерны можно изучать, но код копировать в AutoDeck нельзя без совместимости лицензий (AutoDeck — отдельная лицензия). Полезные части: `aap/` (протокол/тесты), `headunit/` (desktop head unit с fault-injection), `app/.../media/`, `app/.../host/`, `app/.../audio/`, `docs/research/`, wiki: `Developers`, `Car-audio`, `AA-key-extraction`.
- [iscle/android-auto-certificates](https://github.com/iscle/android-auto-certificates) — архив projection identities (`certificate.pem` + `private-key.pem`): `android-auto/<версия>` (сертификат CarService + Google Automotive Link CA из APK AA) и `dhu/` (Desktop Head Unit, O=Android-Auto-Internal). Нужны для TLS-хендшейка Android Auto (голова/receiver предъявляет Google-issued сертификат телефону); это **не** ключи подписи APK.
  - В AutoDeck уже используется аналогичная пара `app/src/main/assets/aa/headunit.crt/.key` (JVC Kenwood из openauto/aasdk); альтернативные серты можно подкладывать в `<externalFilesDir>/aa/headunit.crt` + `headunit.key` (PKCS#8) без пересборки.
  - [ ] Задокументировать осторожность: приватные ключи публичные, Google может отозвать.

## AARE — видео-пайплайн

- [ ] Codec config/SPS-PPS как отдельная конфигурация: проверить/улучшить `MEDIA_CODEC_CONFIG` / `csd-0/csd-1` в `AaVideoDecoder` и CarbitLink/QDLink.
- [ ] Ack-based flow control / backpressure и keyframe recovery при потере/отставании (`AaSessionProbe` video ack, `CarSession`, `QdTransport`).
- [ ] Сравнить adaptive bitrate по lag/acks с нашим `VideoQualityPolicy`; обновление ext-header/effBitRate в QDLink при `setBitrate`.
- [ ] Software H.264 encoder fallback (`OMX.google.h264.encoder`) при сбое/ошибке HW-энкодера; пересоздание энкодера/декодера, replay cached SPS/PPS+IDR при ошибках/дропах.
- [ ] «One frame per USB transfer» / капризные головы (PCCV), zero-panel/touch calibration per head unit (+ QDLink legacy signed-short fix), portrait/ultrawide layout.
- [ ] Обработка `MEDIA_VIDEO_FOCUS_REQUEST` / `MEDIA_STOP`, guard 0x0 в `onCaptureConfig`.

## AARE — карудио

- [ ] Раздельные AA-потоки media и guidance (сейчас один audio sink в `AaServiceDiscovery`).
- [ ] Реальный аудио-фокус: `AUDIO_FOCUS_REQUEST` → системный focus request/abandon, ducking/pause AA media при TTS/навигации.
- [ ] `AudioPlaybackCapture` / Shizuku / root / `appops PROJECT_MEDIA allow` (оговорка: CarbitLink/QDLink не передаёт аудио в машину — путь только BT/телефон/ducking/мониторинг; нужен продуктовый выбор).
- [ ] Кар-микрофон в hosted Car Apps (`CarAudioRecord`) — базовый мост уже в alpha #29, проверить; permission prompts; jitter/underrun buffering.
- [ ] Pause/resume музыки с подключением машины (`resumeMedia` добавлен в alpha #29 — проверить на устройстве).

## AARE — Car App Library host

- [ ] HostValidator/allow-list: новые приложения принимают только package+SHA-256 host-сертификата; старые (car-app <=1.8.0-beta01) пускают по `TEMPLATE_RENDERER` (уже запрошен). Задокументировать/добавить explain UX при `carapp_error_google_only`; Xposed/root для Google-locked apps — отложить.
- [ ] CarHardwareResults: расширены SPEED/MODEL/ENERGY_LEVEL/ACCELEROMETER/GYROSCOPE (alpha #29) — проверить на устройстве; топливо/EV/двери/свет/шины — когда появится источник данных.
- [ ] `CarDataScreen` сейчас placeholder (GPS скорость); наполнять реальными данными по мере появления; permission prompts/микрофон/GPS на реальной машине проверить.
- [ ] Шаблоны/фичи хоста: search/sign-in/grid/pane/message/alerts/navigation trips/map surface — проверить полноту; обновление `androidx.car.app` только при совместимости Kotlin/Kadb SpillingKt.

## AARE — голос и уведомления

- [ ] `CarControlProvider` (`content://...car`) + JSON-schema инструменты для внешних ассистентов: `car_status`, `car_navigate`, `car_media`, `car_open`, `car_messages`, `car_reply`, `car_mark_read`, `car_display`; авторизация вызывающего пакета через `Assistants.authorized()`; deep-link интенты по аналогии с `aare://`.
- [ ] Голосовые команды сообщений: «прочитай сообщения», «отметь прочитанным», «ответь <контакту>» (ответ только на парковке); быстрый ответ/скрытие из баннера.
- [ ] AA navigation metadata → F-Auto `phoneGuidance`/RoutePlate (сейчас AA-навигация только в M3Launcher; F-Auto — из уведомлений Google Maps/Waze); улучшить разбор turn-by-turn.
- [ ] Cleanup unused `CarRuntime.active` / `onPhoneGuidance` / `Assistants.authorized` при реализации car-tools.

## AARE — тесты/безопасность/UX

- [ ] Стенд с fault-injection / desktop head unit / headless screenshots / симулятором поездки по мотивам AARE `headunit/` для проверки нашего `AaSessionProbe` без машины (реконнекты, video/audio focus, деградация).
- [ ] Проверить security-review пункты: trust/approval сертификата головы, ограничение dev head-unit server loopback/adb, cap fragment reassembly, owner-check artwork/notification images, screen-off/while-in-use permissions (FGS location уже добавлен в alpha #29).
- [ ] D-pad/knob reachability чек-лист (каждое управление достижимо не только тачем) + touch calibration per head unit.
