import { useState, useSyncExternalStore } from "react";
import { t, useLanguage } from "../i18n/index.js";
import { getActiveTheme, setPreference, subscribeTheme } from "../theme/store.js";
import { themes } from "../theme/themes.js";
import { getTextScale, setTextSizePreference, subscribeTextSize, TEXT_STEPS } from "../theme/textSize.js";
import { SearchField } from "../ui/Field.js";
import { MenuHost, ToastHost } from "../ui/Menu.js";
import { ANDROID_SECTIONS, AndroidPalette } from "./AndroidPalette.js";
import { PARITY_SECTIONS, ParityMatrix } from "./ParityMatrix.js";
import { WEB_SECTIONS, WebPalette } from "./WebPalette.js";

type PlatformTab = "web" | "android" | "parity";

export function ShowcaseApp() {
  useLanguage();
  const activeTheme = useSyncExternalStore(subscribeTheme, getActiveTheme);
  const textScale = useSyncExternalStore(subscribeTextSize, getTextScale);
  const [tab, setTab] = useState<PlatformTab>("web");
  const [query, setQuery] = useState("");

  const sections = tab === "web" ? WEB_SECTIONS : tab === "android" ? ANDROID_SECTIONS : PARITY_SECTIONS;

  return (
    <div className="sc-shell">
      <header className="sc-topbar">
        <div className="sc-brand">
          <img src="./icon.svg" alt="Ommesh" />
          <div className="sc-brand-title">
            <strong>Палитра компонентов</strong>
            <span>Ommesh · dev-only (не попадает в сборку)</span>
          </div>
        </div>

        <nav className="sc-tabs" aria-label="Платформа">
          <button type="button" className={tab === "web" ? "on" : ""} onClick={() => setTab("web")}>
            Web (React)
          </button>
          <button type="button" className={tab === "android" ? "on" : ""} onClick={() => setTab("android")}>
            Android (Compose)
          </button>
          <button type="button" className={tab === "parity" ? "on" : ""} onClick={() => setTab("parity")}>
            Сравнение (Parity)
          </button>
        </nav>

        <div className="sc-controls">
          <label className="sc-select-wrap">
            <span>Тема</span>
            <select value={activeTheme.id} onChange={(e) => setPreference(e.target.value)}>
              {themes.map((theme) => (
                <option key={theme.id} value={theme.id}>
                  {t(theme.name)} ({theme.appearance === "dark" ? "тёмная" : "светлая"})
                </option>
              ))}
            </select>
          </label>

          <label className="sc-select-wrap">
            <span>Текст</span>
            <select value={String(textScale)} onChange={(e) => setTextSizePreference(e.target.value)}>
              {TEXT_STEPS.map((step) => (
                <option key={step} value={String(step)}>
                  {Math.round(step * 100)}%
                </option>
              ))}
            </select>
          </label>

          <div className="sc-search">
            <SearchField value={query} onValue={setQuery} placeholder="Фильтр секций / иконок…" />
          </div>
        </div>
      </header>

      <div className="sc-body">
        <aside className="sc-sidebar" aria-label="Оглавление">
          <div className="sc-sidebar-label">Разделы</div>
          {sections.map((section) => (
            <a key={section.id} href={`#${section.id}`} className="sc-toc-link">
              <span>{section.label}</span>
            </a>
          ))}
        </aside>

        <main className="sc-main">
          {tab === "web" ? <WebPalette activeTheme={activeTheme} onSelectTheme={setPreference} query={query} /> : null}
          {tab === "android" ? <AndroidPalette activeTheme={activeTheme} query={query} /> : null}
          {tab === "parity" ? <ParityMatrix query={query} /> : null}
        </main>
      </div>

      <MenuHost />
      <ToastHost />
    </div>
  );
}
