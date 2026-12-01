import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { initLanguage } from "../i18n/index.js";
import "../i18n/languages.js";
import { initTheme } from "../theme/store.js";
import { initTextSize } from "../theme/textSize.js";
import "../styles.css";
import "./showcase.css";
import { ShowcaseApp } from "./ShowcaseApp.js";

initTheme();
initTextSize();
await initLanguage();

const root = document.getElementById("root");
if (!root) throw new Error("missing #root");

createRoot(root).render(
  <StrictMode>
    <ShowcaseApp />
  </StrictMode>,
);
