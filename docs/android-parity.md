# Матрица паритета Ommesh Native Android vs Original (`apps/web`)

Эталон: `apps/web/src/components/*.tsx` (86 компонентов, 35 подстраниц настроек).  
Цель: 100% функциональный и визуальный паритет в `apps/android` при сохранении нативной скорости (**120 fps / ≤ 8 мс p50**, **≤ 60 МБ PSS**, **R8 release**).

Легенда:
- `✅` — портировано 1 в 1 и проверено
- `🟡` — есть база, но не хватает части состояний / кнопок / экранов
- `❌` — ещё не портировано

---

## 1. Подключение (`connect/*`)

| ID | Эталон (`apps/web`) | Натив (`apps/android`) | Статус | Что осталось |
|---|---|---|---|---|
| `C1` | `ConnectView.tsx` + `RadioCard.tsx` | `ConnectScreen.kt` | 🟡 | Портировать карточку последнего радио, автоподключение с отменой, состояния ошибок BLE/TCP |
| `C2` | `PortSettings.tsx` / `PortJournal.tsx` | — | ❌ | Настройки подключения и журнал транспорта при сбое |
| `C3` | `BleTransport` / `TcpTransport` / `DemoTransport` | `radio/*.kt` | 🟡 | Авто-переподключение при обрыве, индикатор «подключаюсь…» в шапке |

---

## 2. Список чатов (`ChatList.tsx`, `NewChat.tsx`)

| ID | Эталон (`apps/web`) | Натив (`apps/android`) | Статус | Что осталось |
|---|---|---|---|---|
| `L1` | `ChatList.tsx` (поиск по чатам и сообщениям) | `ChatsScreen.kt` | ✅ | Индексированный поиск, сортировка, закрепы, мьют |
| `L2` | `ChatList.tsx` (меню удержания строки чата) | `ChatsScreen.kt` | ✅ | «Отметить прочитанным», «Без уведомлений…» (1ч / 8ч / 2д / Навсегда), «Закрепить», «Профиль / О канале», «Очистить / Удалить» |
| `L3` | `NewChat.tsx` (люди / открытый #канал / закрытый / создать / по ключу) | `NewChatSheet.kt` | ✅ | Вкладка «По ключу» (`meshcore://` и 64 hex), проверка своего/канального ключа и свободных слотов |
| `L4` | `ChatList.tsx` (превью места `📍`, непрочитанные реакции, черновики) | `ChatsScreen.kt` | 🟡 | Форматирование `geo:` → `📍 Место` и очистка markdown-разметки готовы; остался бейдж непрочитанных реакций |

---

## 3. Экран чата и композер (`ChatView.tsx`, `Composer.tsx`, `ComposerPlace.tsx`)

| ID | Эталон (`apps/web`) | Натив (`apps/android`) | Статус | Что осталось |
|---|---|---|---|---|
| `M1` | `Composer.tsx` — кнопка **Скрепка** (S3 SigV4, сжатие фото, прогресс) | `ConversationScreen.kt` + `AttachmentsStore.kt` | ✅ | Готово (`4f04db0`) |
| `M2` | `ComposerPlace.tsx` + `PlaceView.tsx` — кнопка **Позиция** (`PlacePanel`, `PlaceBar`, `PlacePicker`) | `PlaceComposerComponents.kt` + `PlaceModels.kt` | ✅ | Готово (`4f04db0`) |
| `M3` | `Composer.tsx` — **упоминания `@`**, **переполнение лимита** (разбить на части / транслит / рукописные / сократить ссылку), **hold на Отправить** (по всей сети / как набрано) | `ConversationScreen.kt` + `ComposerEngine.kt` | ✅ | Готово (`036b455`) |
| `M4` | `Marked.tsx` — форматирование текста (`**жирный**`, `*курсив*`, `~~зачёркнутый~~`, `` `код` ``, `||спойлер||`, `$$математика$$`) | `ConversationScreen.kt` + `TextFormat.kt` | ✅ | Готово (`c22ba9a`) |
| `M5` | `LinkPreview.tsx` — превью ссылок через `preview.ommesh.ru` | `LinkPreviewStore.kt` + `LinkPreviewCards.kt` | ✅ | Готово (`1610fd6`) |
| `M6` | `PlaceCard.tsx` + `PlaceView.tsx` — карточка места в пузыре и полноэкранный просмотр | `ConversationScreen.kt` + `PlaceComposerComponents.kt` | ✅ | Готово (`68f8682`) |
| `M7` | `Reactions.tsx` + `EmojiPicker.tsx` | `EmojiPicker.kt` + `ConversationScreen.kt` | 🟡 | Отправка/приём реальных реакций по протоколу (сейчас локальный state), счётчики и кнопка прыжка к непрочитанным реакциям |
| `M8` | `ChatView.tsx` — клик на пользователя в сообщении | `ConversationScreen.kt` | ✅ | Готово (`3959107`) |
| `M9` | `ChatView.tsx` — свайп ответа, HoldMenu, мультивыбор, переход к цитате | `ConversationScreen.kt` | ✅ | Готово |
| `M10` | `MessageDetails.tsx` — путь сообщения, повторы, попытки доставки | `ConversationScreen.kt` | ✅ | Хопы, SNR, RTT, размер в байтах, кнопки «Повторить по сети» и «Копировать» (`34005d4`) |
| `M11` | `ChatView.tsx` — панель «Потяните к следующему непрочитанному», баннер «не в контактах» | `ConversationScreen.kt` | 🟡 | Баннер «не в контактах» с кнопкой «Анонс» готов (`34005d4`); осталась тянущаяся панель перехода к следующему непрочитанному |

---

## 4. Канал и Профиль узла (`ChannelView.tsx`, `Profile.tsx`, `node/*`)

| ID | Эталон (`apps/web`) | Натив (`apps/android`) | Статус | Что осталось |
|---|---|---|---|---|
| `P1` | `ChannelView.tsx` + `ChatNotices.tsx` + `ChannelWriters.tsx` | `ChannelInfoScreen.kt` | ✅ | Готово (`63c9506`) + регион канала (`099a454`) |
| `P2` | `RegionSheet.tsx` — регион канала и радио (flood scope + опрос репитеров рядом) | `RegionSheet.kt` + `ChannelInfoScreen.kt` + `RadioScreen.kt` | ✅ | Выбор и сохранение региона (`#region` / «Вся сеть») для каналов и радио (`099a454`) |
| `P3` | `Profile.tsx` — профиль человека / комнаты / репитера / датчика | `NodeProfileScreen.kt` | ✅ | `ChatNotices` (уведомления 1ч/8ч/2д/навсегда + звук), переключатель «Избранное», «На карте», меню «Ещё», `meshcore://` шаринг (`8d516b5`) |
| `P4` | `node/SignIn.tsx` + `node/NodePage.tsx` — вход в репитер/комнату с паролем | `NodeConsoleScreen.kt` + `meshcore-session` + `session_ffi.rs` | ✅ | Реальный `CMD_SEND_LOGIN` через Rust FFI, роли ACL, сохранение пароля, обработка `LoginSuccess/Fail` |
| `P5` | `node/Console.tsx` + `node/CommandHelp.tsx` — CLI-консоль репитера с подсказками | `NodeConsoleScreen.kt` + `meshcore-session` | ✅ | Реальный `TXT_TYPE_CLI_DATA`, терминал, быстрые команды, справка, подтверждение опасных команд |
| `P6` | `node/Settings.tsx` + `node/Clock.tsx` + `node/Access.tsx` + `node/Neighbours.tsx` + `node/History.tsx` + `node/Sparkline.tsx` | `NodeProfileScreen.kt` | 🟡 | Быстрые действия (`stats`, `neighbors`, `clock`) через консоль готовы; графики/отдельные экраны ACL — по мере надобности |

---

## 5. Вкладка «Сеть» и инструменты карты (`Mesh.tsx`, `MapView.tsx`, `tools/*`)

| ID | Эталон (`apps/web`) | Натив (`apps/android`) | Статус | Что осталось |
|---|---|---|---|---|
| `N1` | `MeshPhone` (3-detent GPU pull-sheet, свайпы по списку/шапке, поиск, фильтр, мультивыбор) | `NodesScreen.kt` | ✅ | Готово (`1a324c3`) |
| `N2` | `MapView.tsx` — 5 кнопок карты (группировка, соты `nw.ommesh.ru`, `WhoHears`, `Fit`, `Locate`) | `NodesScreen.kt` + `CommunityCoverageStore.kt` + `MapToolsSheets.kt` | ✅ | Готово (`9e4bf45`, `7b3ce72`) |
| `N3` | `tools/WhoHears.tsx` — реальный протокольный Discover + hold-кольцо запуска замера | `MapToolsSheets.kt` | 🟡 | Подключить реальный discover-пакет в `meshcore-core` (сейчас 0-hop advert) + `Survey` |
| `N4` | `tools/Survey.tsx` — замер покрытия в движении (wardrive) + выгрузка на `nw.ommesh.ru` | `SurveyStore.kt` + `MapToolsSheets.kt` + `NodesScreen.kt` | ✅ | Авто-пинг каждые 150 м / 30 с по GPS, ручная точка, список замеров, экспорт GeoJSON |
| `N5` | `tools/LosView.tsx` — профиль высот (прямая видимость) между двумя точками/узлами | `LosEngine.kt` + `LosViewSheet.kt` + `NodeProfileScreen.kt` | ✅ | Тайлы Mapzen Terrarium + 1-я зона Френеля + ITU-R P.526 + бюджет канала (`7489c10`) |
| `N6` | `tools/RouteSheet.tsx` + `tools/RoutePing.tsx` + `tools/SpanSheet.tsx` + `tools/NeighboursSheet.tsx` | `RoutePingComponents.kt` + `RouteSheetComponents.kt` + `SpanAndNeighboursSheets.kt` + `routing/*.kt` | ✅ | 4 режима маршрута (Авто / Напрямую / Свой путь / Всегда по сети), редактор цепочки + перетаскивание ручек на карте + `RelayPicker` по `LinkGraph`, быстрый пинг + `WaysCard` (hold), поиск обрыва и обхода, трассировка пролёта (`SpanSheet`), граф и фильтр соседей (`NeighboursSheet` + `LinkCard`), авто-сброс маршрутов |
| `N7` | `CleanUp.tsx` — массовая уборка старых контактов при заполнении памяти радио | `RadioScreen.kt` (`CONTACTS`) | ✅ | Полоска заполнения памяти, фильтр по давности (7/14/30 дн) и массовое удаление |

---

## 6. Настройки (`RadioHome.tsx` + все 35 страниц `RadioPages.tsx`)

| ID | Подстраница (`RadioPages.tsx`) | Натив (`RadioScreen.kt`) | Статус | Что осталось |
|---|---|---|---|---|
| `S1` | `name` (Имя) | `SettingsSubPage.NAME` | ✅ | Сверить валидацию байт |
| `S2` | `frequency` (Частота, пресеты, мощность, ретрансляция, хеш маршрута, регион) | `SettingsSubPage.FREQUENCY` | ✅ | Пресеты, мощность, регион радио, длина хеша (1–3 Б), ретрансляция (`099a454`) |
| `S3` | `readings` (Показания: батарея + тип АКБ + датчики) | `SettingsSubPage.READINGS` | ✅ | Выбор типа АКБ (`Li-Ion / LiFePO4 / Na-Ion / LTO / Без АКБ`) с пересчётом процентов по напряжению (`ea41a1d`) |
| `S4` | `contacts` + `removed` (Контакты, автодобавление, удалённые) | `SettingsSubPage.CONTACTS` | ✅ | Память контактов, автодобавление, мастер уборки старых узлов |
| `S5` | `privacy` + `trusted` + `remote` (Место, брать с телефона, доверенные, управление по воздуху) | `SettingsSubPage.PRIVACY` | 🟡 | «Взять с телефона (GPS)» и ручной ввод/скрытие готовы; остались «Доверенные» и «Кто может управлять» |
| `S6` | `advanced` + `key` + `pin` + `wifi` + `console` (Дополнительно, ключ, Bluetooth PIN, Wi-Fi, консоль) | `SettingsSubPage.ADVANCED` | 🟡 | Копирование ключа и `meshcore://` шаринг готовы; остались PIN, Wi-Fi, консоль радио |
| `S7` | `notifications` + `quiet` + `sound*` (Уведомления, тишина, звуки по категориям) | `NOTIFICATIONS` + `QUIET` | ✅ | Уведомления, «Не беспокоить», выбор мелодии (`Чирп / Принято / Хоп / Сонар`), вибрация (`ea41a1d`) |
| `S8` | `messages` + `blocked` (Похожие буквы 3 уровня, читать кириллицей, превью, попытки, маршруты, заблокированные) | `SettingsSubPage.MESSAGES` | ✅ | 3 уровня похожих букв, «Читать русскими буквами», 3 режима превью (`Выкл / По нажатию / Сразу`) (`ea41a1d`) |
| `S9` | `attachments` + `attachmentsServer` (S3-корзина) | `ATTACHMENTS` + `ATTACHMENTS_SERVER` | ✅ | Готово (`4f04db0`) |
| `S10` | `history` + `backup` + `restore` (Экспорт/импорт истории, полная копия и перенос радио) | `SettingsSubPage.BACKUP` | ✅ | Экспорт и импорт JSON-резервной копии (настройки, тема, каналы, контакты) |
| `S11` | `appearance` + `background` (Темы, системная тема, размер текста, крупные эмодзи, фон, язык, единицы) | `APPEARANCE` + `BACKGROUND` | 🟡 | Темы, системная тема, размер текста, крупные эмодзи, давление/температура готовы; остались доп. фоны |
| `S12` | `connection` (Автоподключение, ретранслятор на ПК, синхронизация настроек) | `SettingsSubPage.CONNECTION` | 🟡 | Добавить шаринг радио по TCP (ретранслятор) |
| `S13` | `air` + `log` + `power` + `about` + `people` + `news` + `report` | `AIR`, `LOG`, `POWER`, `ABOUT` | ✅ | Подтверждение перезагрузки, сброс настроек, «Сайт Ommesh», «Сообщить о проблеме» |

---

## 7. Мини-приложения и системная интеграция

| ID | Эталон (`apps/web`) | Натив (`apps/android`) | Статус | Что осталось |
|---|---|---|---|---|
| `A1` | `AppsHome.tsx` + `AppsStoreView.tsx` + `MiniAppHostView.tsx` | `MiniAppsStore.kt` + `MiniAppsScreens.kt` + `WorkspaceScreen.kt` | ✅ | 4-я вкладка «Приложения», каталог `cm4ker.github.io/ommesh-miniapps`, проверка SHA-256, sideload `.omapp`, офлайн-песочница WebView |
| `A2` | `shareIn.ts` (приём текста/координат из других приложений Android `ACTION_SEND`) | `AndroidManifest.xml` + `MainActivity.kt` + `WorkspaceScreen.kt` | ✅ | `ACTION_SEND` (`text/plain`) + выбор чата с вставкой в черновик |
| `A3` | Офлайн-очередь и автоповторы доставки (`sendTries`, `retry`) | `OmmeshController.kt` | 🟡 | Автоповторы неподтверждённых сообщений и полоска попыток на пузыре |

---

## Как мы автоматизируем доведение до 100% без твоего ручного поиска багов

1. **Единый чек-лист в репозитории** (`docs/android-parity.md` в ветке `feat/rust-core`): каждый пункт имеет ID (`M3`, `M4`, `M5`…), ссылки на исходник-эталон и чекбокс.
2. **Конвейер на каждый пункт (автономно):**
   - Читаю **весь** эталонный `.tsx` + `.css` + `i18n/ru/*.json` (ничего не угадывая по памяти).
   - Переношу 1 в 1 (логика, все состояния, ошибки, жесты, сохранение настроек).
   - Пишу JUnit-тесты на бизнес-логику.
   - Собираю `assembleDebug testDebugUnitTest` + делаю промежуточный коммит.
   - Ставлю на `RMX5111`, открываю **тот же самый экран в Capacitor-оригинале и в Native Android**, делаю парные скриншоты (`adb screencap`) и сверяю их глазами **сам**, пока отличий не останется.
   - Раз в группу прогоняю `assembleRelease` + замер `dumpsys meminfo` (PSS) и `dumpsys gfxinfo` (frame p50/p95), чтобы не сломать 120fps и бюджет памяти.
3. **Приоритет очередей:**
   - **Волна 1 (Ежедневное общение):** `M3` (упоминания `@`, переполнение, hold отправки), `M4` (форматирование + спойлеры), `M5` (превью ссылок/фото/файлов в чате), `M6` (тайлы OSM в пузыре места + полноэкранный `PlaceView`), `L2` (полное меню чата), `L3` (добавить контакт по ключу).
   - **Волна 2 (Профиль и узлы):** `P3` (полный `NodeProfileScreen`), `P2` (регионы), `P4–P6` (вход в репитер, консоль, настройки, соседи, графики).
   - **Волна 3 (Настройки `S1–S13`):** доведение всех 35 подстраниц настроек, включая `history`/`backup`/`restore`.
   - **Волна 4 (Продвинутая карта и мини-приложения):** `N3–N7` (discover, wardrive survey, LoS, редактор маршрута, уборка), `A1–A2`.
