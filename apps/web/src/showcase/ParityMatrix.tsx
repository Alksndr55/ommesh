import { themes } from "../theme/themes.js";
import { t } from "../i18n/index.js";
import { ICON_CATALOG } from "./iconCatalog.js";

interface ParityRow {
  area: string;
  web: string;
  android: string;
  status: "match" | "diff" | "only";
  notes: string;
}

const COMPONENT_PARITY: ParityRow[] = [
  {
    area: "Темы и спец-облики (12)",
    web: "theme/themes.ts (18 tokens + BubblePalette + look)",
    android: "OmmeshTheme.kt (AllOmmeshThemes + ThemeLook + OmmeshSharedTokens)",
    status: "match",
    notes: "12 палитр 1-в-1 (включая Onyx BubblePalette), ThemeLook.LCD (квадратные углы, LCD-сетка, моноширинный шрифт) и ThemeLook.CLASSIC (квадратные углы, 3D-фаски, градиент шапки).",
  },
  {
    area: "Кнопки",
    web: "Button (24 / 32 / 40px, r=4px, busy)",
    android: "OmmeshButton (24 / 32 / 40dp, r=4dp, busy)",
    status: "match",
    notes: "Полное совпадение высот, вариантов (default/primary/danger/ghost), Classic-фасок и busy-спиннера.",
  },
  {
    area: "Кнопка-иконка",
    web: "IconButton (32px, r=4px, .on, disabled 0.4)",
    android: "OmmeshIconButton (32dp, r=4dp, active, disabled 0.4)",
    status: "match",
    notes: "Одинаковый размер 32, активный фон accentSubtle и прозрачность 0.4 при disabled.",
  },
  {
    area: "Переключатель",
    web: "SwitchRow / .switch (40×24px, knob 20px)",
    android: "OmmeshSwitch (40×24dp, knob 20dp, LCD bg-knob)",
    status: "match",
    notes: "Полное совпадение геометрии, анимации 150ms, цветов и квадратного вида в LCD/Classic.",
  },
  {
    area: "Поле поиска",
    web: "SearchField (32px, r=8px, note, clear cross)",
    android: "OmmeshSearchField (32dp, r=8dp, note, clear cross)",
    status: "match",
    notes: "Совпадают высота, скругление, иконка, крестик очистки и sunken-стиль в Classic.",
  },
  {
    area: "Поля ввода и пароли",
    web: "Field, Input (.input-prefixed), PasswordInput",
    android: "OmmeshField, OmmeshTextInput (prefix), OmmeshPasswordInput",
    status: "match",
    notes: "Единая высота 32, поддержка префикса (#), обёртки с label/hint и кнопки показа пароля (Eye/EyeOff).",
  },
  {
    area: "Сегментированный таб",
    web: ".segmented (32px, r=4px, selected bg)",
    android: "OmmeshSegmentedControl (32dp, r=4dp, selected bg)",
    status: "match",
    notes: "Единая рамка borderStrong, разделители 1px/1dp, фон selected.",
  },
  {
    area: "Группы и строки настроек",
    web: "Group + LinkRow / ActionRow / SwitchRow / StepperRow / ChoiceRow / InfoRow / AirMark",
    android: "OmmeshGroup + LinkRow / ActionRow / SwitchRow / StepperRow / ChoiceRow / InfoRow / AirMark",
    status: "match",
    notes: "Полный набор строк в OmmeshComponents.kt с minHeight 48, радиусом 10, тонами (ACCENT/WARN/DANGER), AirMark и спиннером busy.",
  },
  {
    area: "Аватары и хэш-цвета",
    web: "Avatar + SenderName (CSS oklch + LCD square)",
    android: "OmmeshAvatar + senderNameColor (oklchToColor + LCD square)",
    status: "match",
    notes: "Идентичный хэш (h * 31), параметры OKLCH, trailing emoji и контурный квадрат в теме Олива.",
  },
  {
    area: "Индикатор сигнала",
    web: "SignalBars (4 полосы RSSI + quiet)",
    android: "SignalBars (4 полосы, normal 14dp / large 18dp + quiet)",
    status: "match",
    notes: "Пороги RSSI (-60 / -75 / -90) и стиль quiet-контуров полностью совпадают.",
  },
  {
    area: "Бейджи непрочитанных",
    web: ".badge (18px) + .badge.react (danger + HeartFilled)",
    android: "OmmeshBadge (18dp / 16dp) + OmmeshReactionBadge (danger + HeartFilled)",
    status: "match",
    notes: "Оба клиента используют 18px/18dp бейдж непрочитанных и красный кружок с сердечком для реакций (подключено в ChatsScreen.kt).",
  },
  {
    area: "Тег радиостанции",
    web: "RadioTag (имя, %, low + AlertIcon, off dot)",
    android: "OmmeshRadioTag (имя, %, low + AlertIcon, off dot)",
    status: "match",
    notes: "Единый вид в шапке списка, включая AlertIcon при низком заряде <= 20%.",
  },
  {
    area: "Тосты / уведомления",
    web: "ToastHost (тёмная карточка 14px, error, detail, Undo-кольцо)",
    android: "OmmeshToastBanner (OmmeshSharedTokens, 14dp, error, detail, Undo-кольцо)",
    status: "match",
    notes: "Общие токены sharedTokens/OmmeshSharedTokens, одинаковый радиус 14, круглая иконка статуса, detail-строка и анимированное кольцо отсчёта.",
  },
  {
    area: "Качество SNR и пинг-точки",
    web: "RoutePing.tsx (CSS-классы)",
    android: "QualityChip + PingDots (RoutePingComponents.kt)",
    status: "match",
    notes: "Оба клиента визуализируют GOOD/FAIR/WEAK через success/warning/danger и серию точек пинга.",
  },
  {
    area: "Слайдер с метками",
    web: "MarkedSlider (1 или 2 ползунка, точки сигнала)",
    android: "OmmeshMarkedSlider (OmmeshComponents.kt)",
    status: "match",
    notes: "1 или 2 ползунка (22dp, зазор 0.02), 3 ряда цветных точек распределения, риски на шкале и моноширинные подписи.",
  },
  {
    area: "График телеметрии",
    web: "Sparkline (SVG с hover-подсказкой)",
    android: "OmmeshSparkline (Canvas с touch-scrubbing)",
    status: "match",
    notes: "Общая геометрия (38dp, область 12%, линия 2dp, конечная точка, скраббинг по касанию и подпись диапазона).",
  },
];

export const PARITY_SECTIONS = [
  { id: "parity-summary", label: "Сводка покрытия" },
  { id: "parity-components", label: "Таблица компонентов" },
  { id: "parity-themes", label: "12 тем Web ↔ Android" },
] as const;

export function ParityMatrix({ query }: { query: string }) {
  const q = query.trim().toLowerCase();
  const match = (text: string) => !q || text.toLowerCase().includes(q);

  const webIconCount = ICON_CATALOG.length;
  const androidIconCount = ICON_CATALOG.filter((i) => i.androidName).length;
  const matchedComponents = COMPONENT_PARITY.filter((r) => r.status === "match").length;
  const onlyWebComponents = COMPONENT_PARITY.filter((r) => r.status === "only").length;

  return (
    <>
      <section id="parity-summary" className="sc-section">
        <div className="sc-section-head">
          <h2>Сводка паритета Web ↔ Android</h2>
          <span className="sc-source">apps/web ↔ apps/android</span>
        </div>

        <div className="sc-grid">
          <div className="sc-card">
            <div className="sc-card-head">
              <span className="sc-card-title">Темы и спец-облики</span>
              <span className="sc-pill match">12 / 12 · 1-в-1</span>
            </div>
            <div className="sc-card-body">
              <div style={{ fontSize: "var(--text-xl)", fontWeight: 700 }}>100% совпадение тем</div>
              <span className="muted small">Все 12 палитр, OmmeshSharedTokens и спец-облики Olive (LCD) и Pebble (Classic) синхронизированы.</span>
            </div>
          </div>

          <div className="sc-card">
            <div className="sc-card-head">
              <span className="sc-card-title">UI-примитивы</span>
              <span className="sc-pill match">{matchedComponents} из {COMPONENT_PARITY.length} · 1-в-1</span>
            </div>
            <div className="sc-card-body">
              <div style={{ fontSize: "var(--text-xl)", fontWeight: 700 }}>0 визуальных расхождений</div>
              <span className="muted small">
                Точные размеры (24/32/40dp), тосты, бейджи, поля, строки и графики совпадают.
                {onlyWebComponents > 0 ? ` ${onlyWebComponents} спец-виджета остаются Web-only.` : " Все UI-примитивы синхронизированы 1-в-1."}
              </span>
            </div>
          </div>

          <div className="sc-card">
            <div className="sc-card-head">
              <span className="sc-card-title">Векторные иконки</span>
              <span className="sc-pill match">{androidIconCount} / {webIconCount} · 100%</span>
            </div>
            <div className="sc-card-body">
              <div style={{ fontSize: "var(--text-xl)", fontWeight: 700 }}>100% общих SVG-путей</div>
              <span className="muted small">Все {webIconCount} иконок из Icons.tsx портированы 1-в-1 в OmmeshIcons.kt (24×24, stroke 1.75).</span>
            </div>
          </div>
        </div>
      </section>

      <section id="parity-components" className="sc-section">
        <div className="sc-section-head">
          <h2>Соответствие компонентов</h2>
          <span className="sc-source">Сверка размеров, токенов и API</span>
        </div>

        <div className="sc-table-wrap">
          <table className="sc-table">
            <thead>
              <tr>
                <th>Компонент</th>
                <th>Web (React)</th>
                <th>Android (Compose)</th>
                <th>Статус</th>
                <th>Детали</th>
              </tr>
            </thead>
            <tbody>
              {COMPONENT_PARITY.filter((row) => match(`${row.area} ${row.web} ${row.android} ${row.notes}`)).map((row) => (
                <tr key={row.area}>
                  <td style={{ fontWeight: 600 }}>{row.area}</td>
                  <td className="mono">{row.web}</td>
                  <td className="mono">{row.android}</td>
                  <td>
                    <span className={["sc-pill", row.status].join(" ")}>
                      {row.status === "match" ? "1-в-1" : row.status === "diff" ? "Есть отличия" : "Только Web"}
                    </span>
                  </td>
                  <td>{row.notes}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>

      <section id="parity-themes" className="sc-section">
        <div className="sc-section-head">
          <h2>Сравнение всех 12 тем</h2>
          <span className="sc-source">themes.ts ↔ OmmeshTheme.kt</span>
        </div>

        <div className="sc-table-wrap">
          <table className="sc-table">
            <thead>
              <tr>
                <th>Тема</th>
                <th>ID</th>
                <th>Режим</th>
                <th>Свотчи (bg · panel · accent · bubbleOut · bubbleIn)</th>
                <th>Особенности</th>
              </tr>
            </thead>
            <tbody>
              {themes
                .filter((theme) => match(`${theme.id} ${t(theme.name)} ${theme.appearance} ${theme.look ?? ""}`))
                .map((theme) => (
                  <tr key={theme.id}>
                    <td style={{ fontWeight: 600 }}>{t(theme.name)}</td>
                    <td className="mono">{theme.id}</td>
                    <td>{theme.appearance}</td>
                    <td>
                      <div className="sc-row" style={{ gap: 5 }}>
                        {[theme.tokens.bg, theme.tokens.panel, theme.tokens.accent, theme.tokens.bubbleOut, theme.tokens.bubbleIn].map((hex, i) => (
                          <span
                            key={i}
                            title={hex}
                            style={{
                              width: 18,
                              height: 18,
                              borderRadius: 4,
                              background: hex,
                              border: "1px solid var(--border-strong)",
                              display: "inline-block",
                            }}
                          />
                        ))}
                      </div>
                    </td>
                    <td className="small muted">
                      {theme.bubble
                        ? "Инвертированные светлые пузыри (Web + Android)"
                        : theme.look
                          ? `Спец-облик look="${theme.look}" (Web + Android)`
                          : "Полное совпадение Web и Android"}
                    </td>
                  </tr>
                ))}
            </tbody>
          </table>
        </div>
      </section>
    </>
  );
}
