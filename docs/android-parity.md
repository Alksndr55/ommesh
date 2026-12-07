# Матрица паритета Ommesh Native Android vs Original (`apps/web`)

Эталон: `apps/web/src/components/*.tsx` (87 компонентов, 37 подстраниц настроек в `RADIO_PAGES` из `apps/web/src/lib/nav.ts`), `packages/meshcore`, `packages/miniapp-sdk`, `crates/meshcore-{protocol,domain,session,core}`.  
Цель: 100% функциональный и визуальный паритет в `apps/android` (`dev.cm4ker.meshnet`) при сохранении нативной скорости (**120 fps / ≤ 8 мс p50**, **≤ 60 МБ PSS**, **R8 release**).

Легенда:
- `✅` — портировано 1-в-1 и проверено по коду и тестам
- `🖥️` — только десктоп/веб (USB Serial / Tauri / Ctrl+K; отсутствует также и в Capacitor-мобильной версии)

---

## 1. Подключение, Ретранслятор и Синхронизация (`connect/*`, `radio/*`, `service/*`)

| ID | Эталон (`apps/web`) | Натив (`apps/android`) | Статус | Реализация |
|---|---|---|---|---|
| `C1` | `ConnectView.tsx` + `RadioCard.tsx` + `ConnectorPanel.tsx` | `ConnectScreen.kt` + `MainActivity.kt` | ✅ | Карточка последнего радио (обновляется только при `READY`), временная карточка цели + «Закрыть», 3 попытки подключения (`N/3`), 8 запомненных BLE с «Забыть», сворачиваемая группа телефонов-ретрансляторов, IPv6 TCP, `MeshCore-demo` + `Ommesh demo`, подсказки BT-off / pairing / геолокации |
| `C2` | `PortSettings.tsx` + `PortJournal.tsx` + `portLog.ts` | — | 🖥️ | USB Serial / OTG настройки и журнал порта (только десктоп/веб; в `apps/mobile` Capacitor тоже нет) |
| `C3` | `BleTransport` / `TcpTransport` / `DemoTransport` + `relay.ts` | `radio/*.kt` + `BleRelayServer.kt` + `MeshRelayService.kt` + `OmmeshController.kt` | ✅ | Автопереподключение с backoff (1→30 с), офлайн-открытие кешированных чатов (`resumeCached`) и удержание Workspace с `OfflineReconnectBanner`, `createBond()`, `getConnectedMeshCoreDevices()`, `CONNECTION_PRIORITY_HIGH`, ретраи discovery/CCCD, BLE GATT Peripheral сервер `BleRelayServer` на Rust `Radio`/`Mux`, `START_NOT_STICKY` |
| `C4` | `settingsSync.ts` + `sharedSettings.ts` | `AppSettingsStore.kt` + `BleRelayServer.kt` + `OmmeshController.kt` | ✅ | LWW-снимок и синхронизация общих настроек (`exportSyncSettingsJson` / `adoptSyncSettingsJson`) через `PEER_ENTRY` (`s:*`) |

---

## 2. Чаты, Композер, Реакции и Уведомления (`ChatList`, `ChatView`, `Composer`, `Reactions`, `notify`)

| ID | Эталон (`apps/web`) | Натив (`apps/android`) | Статус | Реализация |
|---|---|---|---|---|
| `L1` | `ChatList.tsx` (поиск по чатам и сообщениям) | `ChatsScreen.kt` | ✅ | Постраничный поиск (по 40 + «Показать ещё»), фильтр заблокированных, прямой прыжок и подсветка найденного сообщения |
| `L2` | `ChatList.tsx` (меню удержания строки чата, полосы сверху) | `ChatsScreen.kt` | ✅ | Полное меню удержания (с проверкой непрочитанных реакций), по-радио закрепы, `QuietChip` с переходом в расписание, полосы `TwoAppsStrip`, `NewsStrip`, `NewBuildStrip`, `BlankRadioStrip` |
| `L3` | `NewChat.tsx` (люди / `#канал` / закрытый / создать / по ключу) | `NewChatSheet.kt` + `crates/meshcore-domain/src/text.rs` | ✅ | Полный `parse_pasted_key`: `meshcore://channel/add?...`, сырые advert hex `meshcore://<hex>` с `lat`/`lon`, предупреждение на 128-hex приватный ключ, открытие профиля репитера/датчика, `freeChannelIndex`, блокировка в офлайне |
| `L4` | `ChatList.tsx` (превью `geo:`, черновики, бейдж непрочитанных реакций) | `ChatsScreen.kt` + `DraftsStore.kt` | ✅ | Персистентные черновики на диске по `radioKey/convId`, превью места и бейдж непрочитанных реакций |
| `M1` | `Composer.tsx` — **Скрепка** (S3 SigV4, сжатие фото, прогресс) | `ConversationScreen.kt` + `AttachmentsStore.kt` | ✅ | S3 SigV4, сжатие фото 1600px / ≤400 КБ, файлы до 25 МБ |
| `M2` | `ComposerPlace.tsx` + `PlaceView.tsx` — **Позиция** (`PlacePanel`, `PlaceBar`, `PlacePicker`) | `PlaceComposerComponents.kt` + `PlaceModels.kt` | ✅ | Полная панель/пикер/просмотр, GPS телеметрия радио, стрелка-компас без сети, форматированная подпись, метка в `geo:` intent |
| `M3` | `Composer.tsx` — `@`-упоминания, переполнение, hold «Отправить», тулбар форматирования | `ConversationScreen.kt` + `ComposerEngine.kt` + `ConversationOverlays.kt` | ✅ | Hold-меню («Отправить по сети» + «Как набрано»), тулбар форматирования выделения (`B/I/S/</>/||/∑`), скрытие «Сократить» при `previewMode=off`, фильтрация заблокированных в `@` |
| `M4` | `Marked.tsx` + `formula.ts` — форматирование и `$$математика$$` | `TextFormat.kt` + `MathFormulaRenderer.kt` | ✅ | Pure-Compose 120fps рендерер LaTeX (`\frac`, `\sqrt`, `^/_`, греческие, матрицы), блочный код, независимые спойлеры, `www.` и инлайн `geo:`-чипы, 3-уровневые крупные эмодзи |
| `M5` | `LinkPreview.tsx` — превью ссылок через `preview.ommesh.ru` | `LinkPreviewStore.kt` + `LinkPreviewCards.kt` | ✅ | Исправлен баг `file.mark`, дисковый кеш (500 шт. / 24 ч), `linkAllowed` фильтр LAN/IP, лимит 20/мин, инлайн `LinkMark` со сворачиванием/повтором, Play-оверлей на видео, снят лимит в 3 ссылки |
| `M6` | `PlaceCard.tsx` + `PlaceView.tsx` | `ConversationScreen.kt` + `PlaceComposerComponents.kt` | ✅ | OSM-тайлы (`OsmTileCache`), офлайн-компас, полный `PlaceView` с метаданными отправителя |
| `M7` | `Reactions.tsx` + `EmojiPicker.tsx` + `emojiData.ts` | `EmojiPicker.kt` + `ConversationOverlays.kt` + `session.rs` | ✅ | Полный локализованный каталог эмодзи (`assets/emoji/{en,ru}.json`, 1 580 шт.), отслеживание ретрансляций/эхо и повтор `unheard`, hold-to-peek, плавающая кнопка прыжка к непрочитанным реакциям и снятие по мере прокрутки |
| `M8` | `ChatView.tsx` — клик на автора, свайпы, мультивыбор, возврат к цитате, поиск | `ConversationScreen.kt` + `ConversationOverlays.kt` | ✅ | Свайп ответа + свайп влево для SNR/хопов, стек возврата после цитаты, мультивыбор с ответом на 1 сообщение и Undo удаления, поиск по автору + подсветка совпадений |
| `M9` | `MessageDetails.tsx` — `Spread`, `HopChain`, `Arrived`, байты, попытки | `ConversationOverlays.kt` + `session.rs` + `session_ffi.rs` | ✅ | Полные эхо, цепочка хопов, `original` vs packed байты, `sentAt`/`receivedAt`, RTT, номер попытки и список реакций |
| `M10` | `ChatView.tsx` — `NextChat`, 5 read-only баннеров, `openAtUnread`, pinch-to-zoom, `sendTries` | `ConversationScreen.kt` + `ChatDayNavigation.kt` + `session.rs` | ✅ | Все 7 статусов (`QUEUED`/`UNHEARD`/`UNCONFIRMED`), офлайн-очередь и автоповторы `sendTries` с таймером/Stop, тянущаяся панель `NextChat`, все 5 read-only футеров, `openAtUnread` по входящим, pinch-to-zoom (7 шагов) |
| `M11` | `notify.ts` + `NoticesPlugin.java` + `noticePrefs.ts` + `quiet.ts` | `MessageNotifier.kt` + `AppSettingsStore.kt` + `MainActivity.kt` + `res/raw/signal_*.wav` | ✅ | Рантайм-запрос `POST_NOTIFICATIONS` (Android 13+), 4 категории каналов (`direct`/`chats`/`nodes`/`apps`) + тихий `dnd`, кастомные WAV-каналы с живым превью, расписание «Ночь» + исключения, уведомления о новых узлах и мини-приложениях, снятие при прочтении |

---

## 3. Каналы, Профили и Удалённые узлы (`ChannelView`, `Profile`, `node/*`)

| ID | Эталон (`apps/web`) | Натив (`apps/android`) | Статус | Реализация |
|---|---|---|---|---|
| `P1` | `ChannelView.tsx` + `ChatNotices.tsx` + `ChannelWriters.tsx` | `ChannelInfoScreen.kt` | ✅ | Режим без ключа (`KeylessView`), все 9 фонов, превью звуков, «Сообщения участника», блокировка по имени, `wayOf`, `heardAgo`, блокировка правки в офлайне |
| `P2` | `RegionSheet.tsx` | `RegionSheet.kt` + `session.rs` | ✅ | Регионы радио/канала + реальный опрос репитеров рядом (`start_region_survey`) |
| `P3` | `Profile.tsx` + `NodeReadings.tsx` | `NodeProfileScreen.kt` + `NodeReadingsSection.kt` | ✅ | `NotOnRadio` («Вернуть»), «Только упоминания» для комнат, 9 фонов, учёт единиц °C/°F и гПа/мм рт. ст., отслеживание `silentAt`, переходы в историю и push датчика |
| `P4` | `node/SignIn.tsx` + `node/Console.tsx` + `node/CommandHelp.tsx` + `QueuePill.tsx` | `NodeConsoleScreen.kt` + `OmmeshComponents.kt` | ✅ | `CMD_SEND_LOGIN`, CLI-терминал с подсказками, баннер `wayBack` при таймауте, `OmmeshQueuePill` со счётчиком `+N` и отменой |
| `P5` | `node/Neighbours.tsx` + `node/Settings.tsx` + `node/Access.tsx` + `node/Clock.tsx` | `NodePagesScreens.kt` + `NodeProfileScreen.kt` | ✅ | Реальное ожидание CLI-ответов и баннеры ошибок во всех 4 экранах, «Указать на карте» в настройках узла, динамический `neighbourSearchWaitMs` и исправленный stale-snapshot в поиске соседей |
| `P6` | `node/History.tsx` + `node/SensorPush.tsx` + `node/Sparkline.tsx` | `NodePagesScreens.kt` + `session.rs` + `session_ffi.rs` | ✅ | Полноценные `NodeHistoryScreen` (окна `1h`/`24h`/`7d`/`30d`, min/avg/max + `OmmeshSparkline`) и `NodeSensorPushScreen` (пороги 14 Б, `watch_sensor` / `unwatch_sensor`) |

---

## 4. Вкладка «Сеть», Карта и Инструменты (`Mesh`, `MapView`, `tools/*`)

| ID | Эталон (`apps/web`) | Натив (`apps/android`) | Статус | Реализация |
|---|---|---|---|---|
| `N1` | `MeshPhone` (3-detent GPU pull-sheet, поиск, фильтр, мультивыбор) | `NodesScreen.kt` | ✅ | Заряд батареи и `yours`/`notOnRadio` в списке, «Загрузить контакты заново», персистентные фильтры, прогресс/Stop/Undo при удалении |
| `N2` | `MapView.tsx` (5 кнопок, поворот, кластеры, соты `nw.ommesh.ru`) | `NodesScreen.kt` + `MapEngine.kt` + `CommunityCoverageStore.kt` | ✅ | Поворот карты двумя пальцами (`calculateRotation`), прилипание ручек маршрута к кластерам и `self`, приглушение несовпадающих сот (`alpha=0.1`) |
| `N3` | `tools/WhoHears.tsx` | `MapToolsSheets.kt` + `session.rs` | ✅ | Реальный `CTL_NODE_DISCOVER_REQ` + hold-кольцо 250+700 мс |
| `N4` | `tools/Survey.tsx` + `CoverageSheet.tsx` | `SurveyStore.kt` + `SurveyComponents.kt` + `SurveyFiles.kt` + `WardriveUpload.kt` | ✅ | Wardrive GPS, 200 м соты, подпись Ed25519 и выгрузка на `nw.ommesh.ru` / `meshcoretel.ru`, экспорт Wardrive JSON / GPX / KML / CSV |
| `N5` | `tools/LosView.tsx` | `LosEngine.kt` + `LosViewSheet.kt` | ✅ | Передача измеренного SNR (`heard`), красные/жёлтые участки рельефа, выноска худшей точки, метки км, высоты концов, `1.5 м`/`10 м` по умолчанию, кнопка «Назад» |
| `N6` | `tools/RouteSheet.tsx` + `RoutePing.tsx` + `SpanSheet.tsx` + `NeighboursSheet.tsx` | `RouteSheetComponents.kt` + `RoutePingComponents.kt` + `SpanAndNeighboursSheets.kt` + `routing/*.kt` | ✅ | Предупреждение о заблокированных рельефом пролётах, Undo сброса маршрута, live `tryNo/tries`, компактный `WaysCardPopover` (hold-and-slide), инлайн-вход в заблокированного соседа, локализованные оверлеи |
| `N7` | `CleanUp.tsx` + `tidy.ts` | `NodesScreen.kt` + `TidyRuleManager.kt` + `RadioSubPagesRadio.kt` | ✅ | Баннер `MemoryStrip` (≥90%), `MeshCleanUpSheet` с защитой избранных/чатов/своих узлов, прогресс/Stop/Undo, автоуборка по расписанию |

---

## 5. Все 37 подстраниц Настроек (`apps/web/src/lib/nav.ts` → `RADIO_PAGES`)

Реализованы все **37 / 37** подстраниц (`SettingsSubPage`) + поиск по **114** пунктам (`RadioSettingsSearch.kt`) с синонимами, крошками и 2-секундной подсветкой строки:

| # | `RADIO_PAGES` ID | Реализация в Android | Статус |
|---|---|---|---|
| 1 | `name` | `RadioSubPagesRadio.kt` (`NAME`) | ✅ |
| 2 | `frequency` | `RadioSubPagesRadio.kt` (`FREQUENCY`, включая проверку `repeatAllowed`) | ✅ |
| 3 | `readings` | `RadioSubPagesRadio.kt` (`READINGS`: 27 LPP-типов, `steadyMv`, `OmmeshSparkline`, фикс `mmHg`/`°F`) | ✅ |
| 4 | `privacy` | `RadioSubPagesRadio.kt` (`PRIVACY`: `FollowPhoneManager`, `advertLocPolicy`, права телеметрии) | ✅ |
| 5 | `trusted` | `RadioSubPagesRadio.kt` (`TRUSTED`: `set_trusted`) | ✅ |
| 6 | `remote` | `RadioSubPagesRadio.kt` (`REMOTE`: MeshCore 1.18 `set_remote_control`) | ✅ |
| 7 | `contacts` | `RadioSubPagesRadio.kt` (`CONTACTS`: `set_other_params`, `set_auto_add_config`, автоуборка, `CleanUp`) | ✅ |
| 8 | `removed` | `RadioSubPagesRadio.kt` (`REMOVED`: архив 90 дней, восстановление и забывание) | ✅ |
| 9 | `advanced` | `RadioSubPagesRadio.kt` (`ADVANCED`: часы/TZ, протокол/MCRS, переходы) | ✅ |
| 10 | `console` | `NodeConsoleScreen.kt` (`CONSOLE` + детекция SmartUI `smartui_cli`) | ✅ |
| 11 | `key` | `RadioSubPagesRadio.kt` (`KEY`: экспорт/импорт приватного ключа Ed25519) | ✅ |
| 12 | `pin` | `RadioSubPagesRadio.kt` (`PIN`: показ `blePin`, случайный/свой PIN, перезагрузка) | ✅ |
| 13 | `wifi` | `RadioSubPagesRadio.kt` (`WIFI`: MeshCore 1.18 вкл/выкл, SSID/пароль, IP) | ✅ |
| 14 | `notifications` | `RadioSubPagesNotifMsg.kt` (`NOTIFICATIONS`: категории, мини-приложения, настройки ОС) | ✅ |
| 15 | `quiet` | `RadioSubPagesNotifMsg.kt` (`QUIET`: «До утра», расписание «Ночь», исключения) | ✅ |
| 16–20 | `sound`, `soundDirect`, `soundChats`, `soundNodes`, `soundApps` | `RadioSubPagesNotifMsg.kt` (живое превью `R.raw.signal_*` + каналы ОС) | ✅ |
| 21 | `messages` | `RadioSubPagesNotifMsg.kt` (`MESSAGES`: `openAtUnread`, 3 тумблера похожих букв, `sendTries` 1–8) | ✅ |
| 22 | `blocked` | `RadioSubPagesNotifMsg.kt` (`BLOCKED`: глобальный список каналов/комнат с Undo) | ✅ |
| 23–24 | `attachments`, `attachmentsServer` | `RadioSubPagesNotifMsg.kt` (маскированный Secret + валидация URL + тест S3) | ✅ |
| 25 | `history` | `RadioSubPagesBackup.kt` (`HISTORY`: экспорт/импорт JSON + импорт SQLite `.db` MeshCore) | ✅ |
| 26 | `backup` | `RadioSubPagesBackup.kt` (`BACKUP`: полный `ommesh-backup` v1 с ключом, настройками и историей) | ✅ |
| 27 | `restore` | `RadioSubPagesBackup.kt` (`RESTORE`: 6-пунктный чек-лист переноса на радио) | ✅ |
| 28 | `appearance` | `RadioSubPagesBackup.kt` (`APPEARANCE`: 12 тем, 7 размеров текста 90–200% + системный, язык, единицы) | ✅ |
| 29 | `background` | `RadioSubPagesBackup.kt` (`BACKGROUND`: 9 фонов + сила 0–100% + масштаб 80–160%) | ✅ |
| 30 | `connection` | `RadioSubPagesBackup.kt` (`CONNECTION`: автоподключение, PIN, Wi-Fi, BLE-шаринг, общие настройки) | ✅ |
| 31 | `air` | `RadioSubPagesInfo.kt` (`AIR`: 3 живых тайла + спарклайны, декодирование 200 пакетов) | ✅ |
| 32 | `log` | `RadioSubPagesInfo.kt` (`LOG`: персистентный журнал, диагностический отчёт, запись сырых фреймов) | ✅ |
| 33 | `power` | `RadioSubPagesInfo.kt` (`POWER`: перезагрузка, выключение `powerOff`, заводской сброс, «Забыть радио», полный сброс настроек) | ✅ |
| 34 | `about` | `RadioSubPagesInfo.kt` (`ABOUT`: `cm4ker/ommesh`, политика `info/privacy.html`, `UpdateChecker`, `ApplicationExitInfo`) | ✅ |
| 35 | `people` | `RadioSubPagesInfo.kt` (`PEOPLE`: `info/people.json` + 14 аватаров + `R.font.caveat_thanks`) | ✅ |
| 36 | `news` | `RadioSubPagesInfo.kt` (`NEWS`: офлайн release notes + переходы «Показать») | ✅ |
| 37 | `report` | `RadioSubPagesInfo.kt` (`REPORT`: анонимная отправка на `preview.ommesh.ru/v1/report` + превью отчёта) | ✅ |

---

## 6. Мини-приложения, SDK, Ассеты, i18n и Адаптивная вёрстка

| ID | Эталон (`apps/web`) | Натив (`apps/android`) | Статус | Реализация |
|---|---|---|---|---|
| `A1` | `AppsHome` + `AppsStoreView` + 4 встроенных `.omapp` | `MiniAppsStore.kt` + `MiniAppsScreens.kt` + `build.gradle.kts` | ✅ | 4 офлайн-приложения (`chess`, `checkers`, `battleship`, `lora-calc`), SemVer-обновления, обязательный 64-hex SHA-256, проверка `id`/`appId` и дублей, права, App Info, подтверждение удаления, SVG-иконки, постоянная вкладка Apps |
| `A2` | `MiniAppHostView` + `sandbox.ts` + `workerHost.ts` + `runtime.ts` | `MiniAppsScreens.kt` + `MiniAppBackgroundRuntime.kt` | ✅ | Полный `window.ommesh` (живой `viewport`/клавиатура, динамическая `locale`, `hasPeerGrant` + `RateLimiter`, KV по `radioKey` с квотой 1 МБ, `ui.setActivities` + бейдж вкладки, `ui.notify`, LCD-сетка), фоновый `workerJs`-раннер + буфер 32 пакетов |
| `A3` | `shareIn.ts` + `ShareInPlugin.java` | `DirectShareManager.kt` + `res/xml/shortcuts.xml` + `MainActivity.kt` | ✅ | Android Direct Share ярлыки до 4 чатов с аватарами, защита `LAUNCHED_FROM_HISTORY`, `EXTRA_SUBJECT` + `EXTRA_TEXT` |
| `U1` | 12 модулей i18n EN + RU | `syncCliI18n` + `OmmeshI18n.kt` | ✅ | Все экраны переведены на `OmmeshI18n` (0 захардкоженных UI-строк в экранах) |
| `U2` | 12 тем + `Handjet` + `Caveat` + 9 фонов + 6 звуков | `OmmeshTheme.kt` + `ChatBackdropCanvas.kt` + `res/font/` + `res/raw/` | ✅ | Шрифты `Handjet` (4 начертания) и `Caveat`, LCD-виньетка, 9 фонов WebP (сила/масштаб/по-чату), 6 WAV через `scripts/sounds.mjs` |
| `U3` | `layout.ts` — `wide` (планшеты) и `sideways` (альбомный телефон) | `WorkspaceScreen.kt` | ✅ | 2-колоночный режим (≥ 840 dp) с левой панелью навигации + боковая панель в альбомной ориентации телефона |
| `R1–R9` | Протокольные команды и доставка в `packages/meshcore` | `crates/meshcore-{domain,protocol,session,core}` (`session_ffi.rs`) | ✅ | Экспортированы и покрыты тестами все команды: `key`, `auto_add`, `other_params`, `custom_vars`, `allowed_repeat_freq`, `factory_reset`, `power_off`, `tuning`, `wifi`, `trusted`, `remote`, `removed`, `sensor_series/watch`, `backup` + SQLite `.db`, `sendTries`, эхо и офлайн-очередь |
