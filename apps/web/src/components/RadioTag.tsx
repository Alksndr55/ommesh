import { useRef } from "react";
import { useBatteryType } from "../lib/batteryType.js";
import { batteryPercent, lowCharge, ownBatteryMv } from "../lib/format.js";
import { openRadioSwitcher, switchToNextSlot, useRadios } from "../lib/radios.js";
import { useSelector } from "../lib/session.js";
import { t } from "../i18n/index.js";
import { AlertIcon, ChevronDownIcon } from "./Icons.js";

/**
 * This radio's name and charge at the end of a list's head (#10).
 *
 * Tapping opens the connected-radios switcher sheet (where another radio can be
 * added or switched to). When 2+ radios are connected, the pill adds a status
 * dot, chevron, background unread badge, and long-press quick-cycle.
 */
export function RadioTag() {
  const key = useSelector((state) => state.self?.key);
  const name = useSelector((state) => state.self?.name);
  const mv = useSelector(ownBatteryMv);
  const online = useSelector((state) => state.status === "ready");
  const cell = useBatteryType(key);
  const radios = useRadios();
  const multi = radios.slots.length >= 2;
  const activeSlot = radios.slots.find((s) => s.active);
  const reconnecting = Boolean(activeSlot?.reconnecting);

  const holdTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const held = useRef(false);

  if (key === undefined && !multi) return null;

  const shown = name || activeSlot?.name || t("connect.rail.theRadio");
  const charge = online && mv !== null && cell !== "none" ? { percent: batteryPercent(mv, cell), low: lowCharge(mv, cell) } : null;
  const label = !online ? t("connect.tag.offline", { name: shown }) : charge ? t(charge.low ? "connect.tag.lowCharge" : "connect.tag.charge", { name: shown, percent: charge.percent }) : shown;

  const clearHold = () => {
    if (holdTimer.current) clearTimeout(holdTimer.current);
    holdTimer.current = null;
  };

  return (
    <button
      type="button"
      className={["radio-tag", online ? "" : "off", multi ? "multi" : ""].join(" ")}
      title={label}
      aria-label={label}
      onPointerDown={() => {
        held.current = false;
        if (!multi) return;
        clearHold();
        holdTimer.current = setTimeout(() => {
          holdTimer.current = null;
          held.current = true;
          switchToNextSlot();
        }, 450);
      }}
      onPointerUp={clearHold}
      onPointerCancel={clearHold}
      onPointerLeave={clearHold}
      onContextMenu={(e) => {
        if (!multi) return;
        e.preventDefault();
        clearHold();
        held.current = true;
        switchToNextSlot();
      }}
      onClick={() => {
        if (held.current) {
          held.current = false;
          return;
        }
        openRadioSwitcher();
      }}
    >
      {multi ? (
        <span className={["radio-tag-dot", online ? "ok" : reconnecting ? "reconnecting" : "off"].join(" ")} aria-hidden="true" />
      ) : online ? null : (
        <span className="dot off" aria-hidden="true" />
      )}
      <span className="radio-tag-name">{shown}</span>
      {charge ? (
        <span className={["radio-tag-charge", charge.low ? "low" : ""].join(" ")}>
          {charge.low ? <AlertIcon size={11} /> : null}
          {charge.percent}%
        </span>
      ) : null}
      {multi ? <ChevronDownIcon size={12} className="radio-tag-chevron" /> : null}
      {multi && radios.backgroundUnread > 0 ? <span className="radio-tag-unread">{radios.backgroundUnread}</span> : null}
    </button>
  );
}
