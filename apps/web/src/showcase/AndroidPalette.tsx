import { useState, type ReactNode } from "react";
import { AdvType } from "@meshnet/meshcore";
import { Avatar } from "../components/Avatar.js";
import {
  AirIcon,
  AlertIcon,
  BackIcon,
  BluetoothIcon,
  ChatIcon,
  CheckIcon,
  ChevronRightIcon,
  CloseIcon,
  EyeIcon,
  EyeOffIcon,
  HeartFilledIcon,
  MinusIcon,
  MoreIcon,
  PaletteIcon,
  PlayIcon,
  PlusIcon,
  RadioIcon,
  RefreshIcon,
  SearchIcon,
  ShieldIcon,
  TrashIcon,
  WavesIcon,
  WifiIcon,
} from "../components/Icons.js";
import { t } from "../i18n/index.js";
import { toast } from "../lib/toast.js";
import type { Theme } from "../theme/themes.js";
import { MarkedSlider } from "../ui/Slider.js";
import { ICON_CATALOG } from "./iconCatalog.js";

function Card({ title, meta, children }: { title: string; meta?: string; children: ReactNode }) {
  return (
    <div className="sc-card">
      <div className="sc-card-head">
        <span className="sc-card-title">{title}</span>
        {meta ? <span className="sc-card-meta">{meta}</span> : null}
      </div>
      <div className="sc-card-body">{children}</div>
    </div>
  );
}

const ANDROID_COMPOSITE_COMPONENTS = [
  { file: "EmojiPicker.kt", symbols: ["OmmeshEmojiPicker"], desc: "Полный пикер реакций и категорий эмодзи для шторки сообщения" },
  { file: "LinkPreviewCards.kt", symbols: ["LinkPreviewSection"], desc: "Карточка превью ссылки под пузырём сообщения" },
  { file: "LosViewSheet.kt", symbols: ["LosViewSheet"], desc: "Профиль рельефа и прямой видимости (Line of Sight) с зоной Френеля" },
  { file: "MapToolsSheets.kt", symbols: ["CoverageCellPanel", "WhoHearsPanel", "SurveyPanel"], desc: "Панели инструментов карты: гексы покрытия, кто слышит, обследование" },
  { file: "PlaceComposerComponents.kt", symbols: ["HoldRingButton", "PlaceThumbCanvas", "PlaceComposerPanel", "AttachComposerBar", "AttachMenuSheet", "PlacePickerScreen", "PlaceViewScreen"], desc: "Отправка геопозиции, вложений, удержание кнопки и просмотр места на карте" },
  { file: "RegionSheet.kt", symbols: ["RegionSheet"], desc: "Шторка выбора региона и частотного плана LoRa" },
  { file: "RoutePingComponents.kt", symbols: ["QualityChip", "PingDots", "RouteRow", "CheckResultCard"], desc: "Качество сигнала SNR, пульсирующие точки пинга и строки маршрутов" },
  { file: "RouteSheetComponents.kt", symbols: ["RouteSheetPanel", "ToolSheetHeader"], desc: "Редактор маршрута на карте и шапка шторки инструментов" },
  { file: "SpanAndNeighboursSheets.kt", symbols: ["SpanSheetPanel", "NeighboursSheetPanel"], desc: "Анализ пролёта между узлами и список соседей ретранслятора" },
  { file: "AndroidUiUtils.kt", symbols: ["OmmeshToastBanner", "MuteDurationSheet"], desc: "Тёмная карточка тоста 1-в-1 с Web (detail, error, Undo-кольцо) и шторка тишины" },
];

export const ANDROID_SECTIONS = [
  { id: "android-phone", label: "Экран-превью (Compose)" },
  { id: "android-controls", label: "Кнопки, поля, свич" },
  { id: "android-rows", label: "OmmeshGroup и строки" },
  { id: "android-indicators", label: "Аватары, бейджи, тост" },
  { id: "android-icons", label: `OmmeshIcons (${ICON_CATALOG.length})` },
  { id: "android-sheets", label: "Составные шторки и панели" },
] as const;

export function AndroidPalette({ activeTheme, query }: { activeTheme: Theme; query: string }) {
  const [phoneWidth, setPhoneWidth] = useState<"360px" | "412px" | "100%">("412px");
  const [chatActive, setChatActive] = useState(true);
  const [switchOn, setSwitchOn] = useState(true);
  const [iconActive, setIconActive] = useState(true);
  const [search, setSearch] = useState("");
  const [textVal, setTextVal] = useState("Ommesh-Android");
  const [channelVal, setChannelVal] = useState("test");
  const [pwdVal, setPwdVal] = useState("meshcore-secret");
  const [pwdShown, setPwdShown] = useState(false);
  const [seg, setSeg] = useState<"ble" | "tcp" | "demo">("ble");
  const [stepperVal, setStepperVal] = useState(3);
  const [choiceVal, setChoiceVal] = useState<"fast" | "balanced">("balanced");
  const [actionBusy, setActionBusy] = useState(false);
  const [pingLive, setPingLive] = useState(true);
  const [snrPlace, setSnrPlace] = useState(0.43);
  const [distRange, setDistRange] = useState<[number, number]>([0.18, 0.78]);
  const [androidToast, setAndroidToast] = useState<{ text: string; detail?: string; error?: boolean; action?: string } | null>({
    text: "Чат скрыт",
    detail: "Нажмите «Отменить» до конца таймера",
    action: "Отменить",
  });

  const q = query.trim().toLowerCase();
  const match = (text: string) => !q || text.toLowerCase().includes(q);
  const androidIcons = ICON_CATALOG.filter((item) => match(`${item.androidName} ${item.name} ${item.group}`));

  return (
    <div className="sc-android-stage">
      {/* 1. LIVE PHONE PREVIEW */}
      {match("android compose экран превью screenhead radiotag appicon chattabicon look lcd classic") ? (
        <section id="android-phone" className="sc-section">
          <div className="sc-section-head">
            <h2>Нативный Android · превью компоновки</h2>
            <span className="sc-source">apps/android/.../ui/components/OmmeshComponents.kt · OmmeshTheme.kt</span>
          </div>

          <Card
            title="OmmeshScreenHead + ThemeLook (LCD / Classic) + OmmeshToastBanner"
            meta={activeTheme.look ? `ThemeLook.${activeTheme.look.toUpperCase()}` : "Jetpack Compose · 1-в-1 с Web"}
          >
            <div className="sc-row" style={{ justifyContent: "space-between" }}>
              <div className="chips" style={{ padding: 0 }}>
                {(["360px", "412px", "100%"] as const).map((w) => (
                  <button key={w} type="button" className={["chip", phoneWidth === w ? "on" : ""].join(" ")} onClick={() => setPhoneWidth(w)}>
                    {w === "100%" ? "Во всю ширину" : w}
                  </button>
                ))}
              </div>
              <span className="sc-card-meta">12 тем + ThemeLook (Olive LCD / Pebble Classic)</span>
            </div>

            <div className="sc-android-phone" style={{ maxWidth: phoneWidth }}>
              <div className="sc-android-bar">
                <span>12:15</span>
                <span>5G · BLE · 84%</span>
              </div>

              <div className="sc-a-head">
                <button type="button" className="sc-a-iconbtn" aria-label="Назад" onClick={() => toast("onBack()")}>
                  <BackIcon size={20} />
                </button>
                <Avatar name="Алиса 🦊" size={32} />
                <div className="sc-a-head-text">
                  <div className="sc-a-head-title">Алиса 🦊</div>
                  <div className="sc-a-head-sub">Прямой маршрут · +7.5 дБ</div>
                </div>
                <button type="button" className={["sc-a-iconbtn", iconActive ? "active" : ""].join(" ")} onClick={() => setIconActive((v) => !v)}>
                  <WavesIcon size={18} />
                </button>
                <button type="button" className="sc-a-iconbtn" onClick={() => toast("OmmeshIconButton (32dp)")}>
                  <MoreIcon size={18} />
                </button>
              </div>

              <div style={{ padding: 12, display: "flex", flexDirection: "column", gap: 12 }}>
                <div className="sc-a-search">
                  <SearchIcon size={15} />
                  <input value={search} onChange={(e) => setSearch(e.target.value)} placeholder="OmmeshSearchField (32dp, r=8dp)" />
                  {search ? (
                    <button
                      type="button"
                      style={{ border: 0, background: "none", color: "inherit", cursor: "pointer", display: "grid", placeItems: "center" }}
                      onClick={() => setSearch("")}
                    >
                      <CloseIcon size={14} />
                    </button>
                  ) : (
                    <span style={{ fontSize: 12, color: "var(--accent)" }}>12</span>
                  )}
                </div>

                <div className="sc-a-segmented">
                  {[
                    { id: "ble" as const, label: "BLE", icon: <BluetoothIcon size={15} /> },
                    { id: "tcp" as const, label: "TCP", icon: <WifiIcon size={15} /> },
                    { id: "demo" as const, label: "Демо", icon: <PlayIcon size={15} /> },
                  ].map((tab) => (
                    <button key={tab.id} type="button" className={seg === tab.id ? "on" : ""} onClick={() => setSeg(tab.id)}>
                      {tab.icon}
                      <span>{tab.label}</span>
                    </button>
                  ))}
                </div>

                <div>
                  <div className="sc-a-group-title">Подключённое радио</div>
                  <div className="sc-a-group-body">
                    <div className="sc-a-row" onClick={() => setSwitchOn((v) => !v)}>
                      <RadioIcon size={17} style={{ color: "var(--text-muted)" }} />
                      <div style={{ flex: 1 }}>
                        <div>Автоподключение</div>
                        <div style={{ fontSize: 12, color: "var(--text-faint)" }}>OmmeshSwitchRow · 40×24dp</div>
                      </div>
                      <span role="switch" aria-checked={switchOn} className={["sc-a-switch", switchOn ? "on" : ""].join(" ")} />
                    </div>
                    <button type="button" className="sc-a-row" onClick={() => toast("OmmeshLinkRow")}>
                      <PaletteIcon size={17} style={{ color: "var(--text-muted)" }} />
                      <div style={{ flex: 1 }}>Тема оформления</div>
                      <span style={{ color: "var(--text-muted)" }}>{t(activeTheme.name)}</span>
                      <ChevronRightIcon size={14} style={{ color: "var(--text-faint)" }} />
                    </button>
                  </div>
                </div>

                {androidToast ? (
                  <div
                    className={["sc-a-toast", androidToast.error ? "error" : ""].join(" ")}
                    onClick={() => setAndroidToast(null)}
                    style={{ cursor: "pointer" }}
                  >
                    {androidToast.error || androidToast.action ? (
                      <span className="toast-icon">{androidToast.error ? "!" : "✓"}</span>
                    ) : null}
                    <span className="toast-text">
                      <span className="toast-main">{androidToast.text}</span>
                      {androidToast.detail ? <span className="toast-detail">{androidToast.detail}</span> : null}
                    </span>
                    {androidToast.action ? (
                      <button
                        type="button"
                        className="toast-action"
                        onClick={(e) => {
                          e.stopPropagation();
                          setAndroidToast({ text: "Чат возвращён" });
                        }}
                      >
                        {androidToast.action}
                      </button>
                    ) : null}
                  </div>
                ) : null}
              </div>
            </div>
          </Card>
        </section>
      ) : null}

      {/* 2. CONTROLS */}
      {match("кнопки ommeshbutton ommeshiconbutton ommeshswitch ommeshfield ommeshpasswordinput ommeshtextinput ommeshmarkedslider slider ползунок segmented") ? (
        <section id="android-controls" className="sc-section">
          <div className="sc-section-head">
            <h2>Примитивы ввода и кнопки (24 / 32 / 40dp — 1-в-1 с Web)</h2>
            <span className="sc-source">OmmeshComponents.kt</span>
          </div>

          <div className="sc-grid">
            <Card title="OmmeshButton" meta="DEFAULT · PRIMARY · DANGER · GHOST · busy">
              <div className="sc-row">
                <button type="button" className="sc-a-btn" onClick={() => toast("OmmeshButtonVariant.DEFAULT")}>
                  Default
                </button>
                <button type="button" className="sc-a-btn primary" onClick={() => toast("OmmeshButtonVariant.PRIMARY")}>
                  Primary
                </button>
                <button type="button" className="sc-a-btn danger" onClick={() => toast("OmmeshButtonVariant.DANGER", "error")}>
                  Danger
                </button>
                <button type="button" className="sc-a-btn ghost">
                  Ghost
                </button>
              </div>
              <div className="sc-row">
                <button type="button" className="sc-a-btn sm">
                  SM (24dp)
                </button>
                <button type="button" className="sc-a-btn">
                  DEFAULT (32dp)
                </button>
                <button type="button" className="sc-a-btn lg primary">
                  LG (40dp)
                </button>
              </div>
              <div className="sc-row">
                <button type="button" className="sc-a-btn busy" disabled>
                  Busy
                </button>
                <button type="button" className="sc-a-btn primary busy" disabled>
                  Busy Primary
                </button>
                <button type="button" className="sc-a-btn" disabled>
                  Disabled
                </button>
              </div>
            </Card>

            <Card title="OmmeshField, OmmeshTextInput (prefix), OmmeshPasswordInput" meta="32dp · r=4dp">
              <div className="field">
                <span className="field-label">Имя узла (OmmeshField)</span>
                <input className="sc-a-input" value={textVal} onChange={(e) => setTextVal(e.target.value)} />
                <span className="field-hint">Видно другим участникам сети в объявлениях.</span>
              </div>
              <div className="field">
                <span className="field-label">Канал с префиксом (prefix = &quot;#&quot;)</span>
                <span className="input-prefixed">
                  <span className="input-prefix">#</span>
                  <input className="sc-a-input" style={{ paddingLeft: "calc(8px + 1ch)" }} value={channelVal} onChange={(e) => setChannelVal(e.target.value)} />
                </span>
              </div>
              <div className="field">
                <span className="field-label">Пароль (OmmeshPasswordInput)</span>
                <span className="input-reveal">
                  <input
                    className="sc-a-input"
                    style={{ paddingRight: 32 }}
                    type={pwdShown ? "text" : "password"}
                    value={pwdVal}
                    onChange={(e) => setPwdVal(e.target.value)}
                  />
                  <button
                    type="button"
                    className="input-reveal-button"
                    aria-pressed={pwdShown}
                    onClick={() => setPwdShown((v) => !v)}
                  >
                    {pwdShown ? <EyeOffIcon size={18} /> : <EyeIcon size={18} />}
                  </button>
                </span>
              </div>
              <div className="sc-row">
                <button type="button" className="sc-a-iconbtn" onClick={() => toast("OmmeshIconButton (32dp)")}>
                  <SearchIcon size={16} />
                </button>
                <button type="button" className={["sc-a-iconbtn", iconActive ? "active" : ""].join(" ")} onClick={() => setIconActive((v) => !v)}>
                  <WavesIcon size={16} />
                </button>
                <button type="button" className="sc-a-iconbtn" disabled>
                  <TrashIcon size={16} />
                </button>
                <span className="muted small">32dp · disabled α=0.4</span>
              </div>
            </Card>

            <Card title="OmmeshMarkedSlider" meta="1 или 2 ползунка · 22dp · 3 ряда точек · риски">
              <div className="nb-filter" style={{ margin: 0 }}>
                <div className="nb-filter-head">
                  <span>Сигнал не хуже</span>
                  <b>{snrPlace <= 0 ? "любой" : `${Math.round((-20 + snrPlace * 35) * 2) / 2} дБ`}</b>
                </div>
                <MarkedSlider
                  values={[snrPlace]}
                  onChange={([v]) => setSnrPlace(v ?? 0)}
                  marks={[
                    { at: 0.14, tone: "weak", out: snrPlace > 0.14 },
                    { at: 0.34, tone: "weak", out: snrPlace > 0.34 },
                    { at: 0.48, tone: "fair", out: snrPlace > 0.48 },
                    { at: 0.62, tone: "good", out: snrPlace > 0.62 },
                    { at: 0.74, tone: "good", out: snrPlace > 0.74 },
                    { at: 0.86, tone: "good", out: snrPlace > 0.86 },
                  ]}
                  ticks={[(-5 + 20) / 35, 20 / 35]}
                  scale={[
                    { at: 0, text: "−20" },
                    { at: (-5 + 20) / 35, text: "−5" },
                    { at: 20 / 35, text: "0" },
                    { at: 1, text: "+15 дБ" },
                  ]}
                  names={["Сигнал не хуже"]}
                  texts={[`${Math.round(-20 + snrPlace * 35)} дБ`]}
                />
                <div className="nb-filter-head">
                  <span>Расстояние</span>
                  <b>
                    {Math.round(distRange[0] * distRange[0] * 50)}–{Math.round(distRange[1] * distRange[1] * 50)} км
                  </b>
                </div>
                <MarkedSlider
                  values={distRange}
                  onChange={([a, b]) => setDistRange([a ?? 0, b ?? 1])}
                  marks={[
                    { at: 0.22, tone: "good", out: 0.22 < distRange[0] || 0.22 > distRange[1] },
                    { at: 0.45, tone: "good", out: 0.45 < distRange[0] || 0.45 > distRange[1] },
                    { at: 0.61, tone: "fair", out: 0.61 < distRange[0] || 0.61 > distRange[1] },
                    { at: 0.85, tone: "weak", out: 0.85 < distRange[0] || 0.85 > distRange[1] },
                  ]}
                  scale={[
                    { at: 0, text: "0" },
                    { at: Math.sqrt(5 / 50), text: "5" },
                    { at: Math.sqrt(20 / 50), text: "20" },
                    { at: 1, text: "50 км" },
                  ]}
                  names={["Не ближе", "Не дальше"]}
                  texts={["", ""]}
                />
              </div>
            </Card>
          </div>
        </section>
      ) : null}

      {/* 3. GROUPS & ROWS */}
      {match("группы строки ommeshgroup ommeshlinkrow ommeshswitchrow ommeshactionrow ommeshinforow ommeshchoicerow ommeshstepperrow airmark") ? (
        <section id="android-rows" className="sc-section">
          <div className="sc-section-head">
            <h2>Единые строки настроек Android</h2>
            <span className="sc-source">OmmeshGroup · LinkRow · SwitchRow · ActionRow · InfoRow · ChoiceRow · StepperRow</span>
          </div>

          <div className="sc-grid-wide">
            <Card title="OmmeshGroup + все типы строк" meta="panel · r=10dp · minHeight=48dp">
              <div>
                <div className="sc-a-group-title">Параметры радиостанции</div>
                <div className="sc-a-group-body">
                  <button type="button" className="sc-a-row" onClick={() => toast("OmmeshLinkRow (tone = ACCENT)")}>
                    <ShieldIcon size={17} style={{ color: "var(--accent)" }} />
                    <div style={{ flex: 1 }}>
                      <div style={{ color: "var(--accent)" }}>Доверенные узлы</div>
                      <div style={{ fontSize: 12, color: "var(--text-faint)" }}>OmmeshLinkRow · tone = ACCENT</div>
                    </div>
                    <span style={{ color: "var(--text-muted)" }}>14</span>
                    <ChevronRightIcon size={14} style={{ color: "var(--text-faint)" }} />
                  </button>
                  <div className="sc-a-row" onClick={() => setSwitchOn((v) => !v)}>
                    <RadioIcon size={17} style={{ color: "var(--text-muted)" }} />
                    <div style={{ flex: 1 }}>
                      <div>Приём объявлений</div>
                      <div style={{ fontSize: 12, color: "var(--text-faint)" }}>OmmeshSwitchRow</div>
                    </div>
                    <span role="switch" aria-checked={switchOn} className={["sc-a-switch", switchOn ? "on" : ""].join(" ")} />
                  </div>
                  <div className="sc-a-row" style={{ cursor: "default" }}>
                    <RefreshIcon size={17} style={{ color: "var(--text-muted)" }} />
                    <div style={{ flex: 1 }}>
                      <div>Повторов доставки</div>
                      <div style={{ fontSize: 12, color: "var(--text-faint)" }}>OmmeshStepperRow</div>
                    </div>
                    <span className="step-control">
                      <button type="button" disabled={stepperVal <= 1} onClick={() => setStepperVal((n) => Math.max(1, n - 1))}>
                        <MinusIcon size={14} />
                      </button>
                      <output>{stepperVal}×</output>
                      <button type="button" disabled={stepperVal >= 6} onClick={() => setStepperVal((n) => Math.min(6, n + 1))}>
                        <PlusIcon size={14} />
                      </button>
                    </span>
                  </div>
                  <button
                    type="button"
                    className="sc-a-row"
                    onClick={() => {
                      setActionBusy(true);
                      setTimeout(() => {
                        setActionBusy(false);
                        toast("OmmeshActionRow (air = true)");
                      }, 800);
                    }}
                  >
                    <AirIcon size={17} style={{ color: "var(--text-muted)" }} />
                    <div style={{ flex: 1 }}>
                      <div>Отправить объявление поблизости</div>
                      <div style={{ fontSize: 12, color: "var(--text-faint)" }}>OmmeshActionRow · OmmeshAirMark / busy</div>
                    </div>
                    {actionBusy ? <span className="spinner" /> : <AirIcon size={14} style={{ color: "var(--text-faint)" }} />}
                  </button>
                  <div className="sc-a-row" style={{ cursor: "default" }}>
                    <div style={{ flex: 1 }}>Публичный ключ (OmmeshInfoRow · mono)</div>
                    <span className="mono" style={{ color: "var(--text-muted)" }}>
                      4A7F2C90E1B8
                    </span>
                  </div>
                </div>
                <div className="sc-a-group-note">Подпись под группой (note): 12sp, цвет c.textFaint.</div>
              </div>
            </Card>

            <Card title="OmmeshChoiceRow" meta="radio group + Check">
              <div>
                <div className="sc-a-group-title">Профиль модуляции</div>
                <div className="sc-a-group-body">
                  {[
                    { id: "fast" as const, label: "Быстрый", value: "SF9 · BW 250" },
                    { id: "balanced" as const, label: "Сбалансированный", value: "SF11 · BW 250" },
                  ].map((item) => (
                    <button key={item.id} type="button" className="sc-a-row" onClick={() => setChoiceVal(item.id)}>
                      <div style={{ flex: 1 }}>{item.label}</div>
                      <span style={{ color: "var(--text-muted)" }}>{item.value}</span>
                      <span style={{ width: 16, display: "grid", placeItems: "center", color: "var(--accent)" }}>
                        {choiceVal === item.id ? <CheckIcon size={16} /> : null}
                      </span>
                    </button>
                  ))}
                </div>
              </div>
            </Card>
          </div>
        </section>
      ) : null}

      {/* 4. AVATARS, SIGNAL, BADGES, PING, TOAST */}
      {match("аватары ommeshavatar signalbars ommeshbadge ommeshreactionbadge ommeshradiotag qualitychip pingdots ommeshtoastbanner") ? (
        <section id="android-indicators" className="sc-section">
          <div className="sc-section-head">
            <h2>Аватары, бейджи, радио-тег и тост</h2>
            <span className="sc-source">OmmeshComponents.kt · RoutePingComponents.kt · AndroidUiUtils.kt</span>
          </div>

          <div className="sc-grid">
            <Card title="OmmeshAvatar + OmmeshAppIcon + OmmeshChatTabIcon" meta="OKLCH + LCD square">
              <div className="sc-row">
                <img src="./icon.svg" alt="OmmeshAppIcon" width={36} height={36} style={{ borderRadius: 8 }} />
                <button
                  type="button"
                  className="sc-a-iconbtn"
                  title="Клик переключает active apex"
                  style={{ color: chatActive ? "var(--accent)" : "var(--text-muted)" }}
                  onClick={() => setChatActive((v) => !v)}
                >
                  <ChatIcon size={22} className={chatActive ? "sc-apex-on" : ""} />
                </button>
                <Avatar name="Сергей М." size={40} />
                <Avatar name="Лиса 🦊" size={40} />
                <Avatar name="#public" channel="public" size={40} />
                <Avatar name="Закрытый" channel="private" size={40} />
                <Avatar name="Репитер" type={AdvType.Repeater} size={40} />
                <Avatar name="Датчик" type={AdvType.Sensor} size={40} />
              </div>
            </Card>

            <Card title="SignalBars, OmmeshBadge, OmmeshReactionBadge, OmmeshRadioTag" meta="1-в-1 с Web">
              <div className="sc-row">
                {[4, 3, 2, 1].map((bars) => (
                  <span key={bars} className="sc-a-sigbars" title={`${bars} bars`}>
                    {[25, 50, 75, 100].map((h, i) => (
                      <i key={h} className={i < bars ? "on" : ""} style={{ height: `${h}%` }} />
                    ))}
                  </span>
                ))}
                <span className="sc-a-sigbars large" title="large = true (18dp)">
                  {[25, 50, 75, 100].map((h, i) => (
                    <i key={h} className={i < 3 ? "on" : ""} style={{ height: `${h}%` }} />
                  ))}
                </span>
                <span className="sc-a-sigbars quiet" title="quiet = true">
                  {[25, 50, 75, 100].map((h) => (
                    <i key={h} style={{ height: `${h}%` }} />
                  ))}
                </span>
              </div>
              <div className="sc-row">
                <span className="sc-a-badge">5</span>
                <span className="sc-a-badge compact">12</span>
                <span className="badge react" title="OmmeshReactionBadge">
                  <HeartFilledIcon size={10} />
                </span>
                <button type="button" className="sc-a-radiotag" onClick={() => toast("OmmeshRadioTag online")}>
                  <span>T-Beam</span>
                  <span style={{ fontSize: 12, color: "var(--text-muted)" }}>76%</span>
                </button>
                <button type="button" className="sc-a-radiotag" onClick={() => toast("OmmeshRadioTag low battery + AlertIcon")}>
                  <span>Heltec</span>
                  <span style={{ display: "inline-flex", alignItems: "center", gap: 3, fontSize: 12, color: "var(--warning)" }}>
                    <AlertIcon size={11} /> 15%
                  </span>
                </button>
                <button type="button" className="sc-a-radiotag" onClick={() => toast("OmmeshRadioTag offline")}>
                  <span className="dot off" />
                  <span style={{ color: "var(--text-muted)" }}>Оффлайн</span>
                </button>
              </div>
            </Card>

            <Card title="QualityChip, PingDots, OmmeshToastBanner" meta="OmmeshSharedTokens · dark card">
              <div className="sc-row">
                <span className="sc-a-quality good">
                  Отлично <span className="mono">+9.2 дБ</span>
                </span>
                <span className="sc-a-quality fair">
                  Средне <span className="mono">-2.5 дБ</span>
                </span>
                <span className="sc-a-quality weak">
                  Слабо <span className="mono">-11.0 дБ</span>
                </span>
              </div>
              <div className="sc-row">
                <span className="sc-a-pingdots" aria-label="PingDots">
                  <i className="ok" />
                  <i className="ok" />
                  <i className="miss" />
                  <i className={pingLive ? "live" : "pending"} />
                  <i className="pending" />
                </span>
                <button type="button" className="chip" onClick={() => setPingLive((v) => !v)}>
                  {pingLive ? "Остановить пульс" : "Запустить пульс"}
                </button>
              </div>
              <div className="sc-row">
                <button type="button" className="sc-a-btn sm" onClick={() => setAndroidToast({ text: "Ссылка скопирована" })}>
                  Короткий
                </button>
                <button
                  type="button"
                  className="sc-a-btn sm primary"
                  onClick={() => setAndroidToast({ text: "Чат скрыт", detail: "Нажмите «Отменить» до конца таймера", action: "Отменить" })}
                >
                  Undo-тост
                </button>
                <button
                  type="button"
                  className="sc-a-btn sm danger"
                  onClick={() => setAndroidToast({ text: "Нет ответа от ретранслятора", detail: "Таймаут 8 с", error: true })}
                >
                  Ошибка
                </button>
              </div>
            </Card>
          </div>
        </section>
      ) : null}

      {/* 5. ANDROID ICONS */}
      {match("иконки ommeshicons android") || androidIcons.length > 0 ? (
        <section id="android-icons" className="sc-section">
          <div className="sc-section-head">
            <h2>OmmeshIcons ({androidIcons.length} из {ICON_CATALOG.length} — 100% паритет)</h2>
            <span className="sc-source">apps/android/.../ui/components/OmmeshIcons.kt · 24dp · stroke 1.75</span>
          </div>

          <Card title="Клик копирует Kotlin-вызов OmmeshIcon(...)" meta="ImageVector · PathParser">
            <div className="sc-icon-grid">
              {androidIcons.map(({ name, Component, androidName }) => (
                <button
                  key={name}
                  type="button"
                  className="sc-icon-tile"
                  onClick={() => {
                    const snippet =
                      androidName === "OmmeshChatTabIcon"
                        ? "OmmeshChatTabIcon(tint = c.textMuted, apexColor = c.success, active = true)"
                        : `OmmeshIcon(${androidName}, tint = c.textMuted, size = 18.dp)`;
                    navigator.clipboard?.writeText(snippet).catch(() => undefined);
                    toast(`Скопировано: ${androidName}`);
                  }}
                >
                  <Component size={20} />
                  <span className="sc-icon-name">{androidName.replace("OmmeshIcons.", "")}</span>
                </button>
              ))}
            </div>
          </Card>
        </section>
      ) : null}

      {/* 6. COMPOSITE SHEETS INVENTORY */}
      {match("шторки панели sheets map route los place emoji preview region") ? (
        <section id="android-sheets" className="sc-section">
          <div className="sc-section-head">
            <h2>Составные панели и шторки Android</h2>
            <span className="sc-source">apps/android/.../ui/components/*.kt</span>
          </div>

          <div className="sc-table-wrap">
            <table className="sc-table">
              <thead>
                <tr>
                  <th>Файл</th>
                  <th>Composable-функции</th>
                  <th>Назначение</th>
                </tr>
              </thead>
              <tbody>
                {ANDROID_COMPOSITE_COMPONENTS.filter((row) => match(`${row.file} ${row.symbols.join(" ")} ${row.desc}`)).map((row) => (
                  <tr key={row.file}>
                    <td className="mono">{row.file}</td>
                    <td className="mono" style={{ color: "var(--accent)" }}>
                      {row.symbols.join(", ")}
                    </td>
                    <td>{row.desc}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      ) : null}
    </div>
  );
}
