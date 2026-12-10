import { useBatteryType } from "../lib/batteryType.js";
import { batteryPercent } from "../lib/format.js";
import {
  closeRadioSwitcher,
  disconnectSlot,
  MAX_RADIOS,
  openAddRadio,
  switchToSlot,
  useRadios,
  type RadioSlotSummary,
} from "../lib/radios.js";
import { t } from "../i18n/index.js";
import { Button } from "../ui/Button.js";
import { Sheet } from "../ui/Sheet.js";
import { Avatar } from "./Avatar.js";
import { CheckIcon, PlusIcon, RadioIcon } from "./Icons.js";

function transportLabel(slot: RadioSlotSummary): string {
  if (slot.connectorId === "demo") return t("connect.transport.demo");
  if (slot.linkKind === "ble") return t("connect.transport.bluetooth");
  if (slot.linkKind === "tcp") return t("connect.transport.wifi");
  if (slot.linkKind === "serial") return t("connect.transport.usb");
  return "";
}

function SlotRow({ slot }: { slot: RadioSlotSummary }) {
  const cell = useBatteryType(slot.radioKey ?? undefined);
  const online = slot.status === "ready";
  const dotClass = online ? "ok" : slot.reconnecting ? "reconnecting" : "off";
  const pct = online && slot.batteryMv !== null && cell !== "none" ? `${batteryPercent(slot.batteryMv, cell)}%` : null;
  const freq = slot.freqMhz ? t("common.megahertz", { value: slot.freqMhz.toFixed(1) }) : null;
  const metaParts = [transportLabel(slot), freq, pct].filter(Boolean);
  const statusLine = online
    ? slot.active
      ? t("connect.multi.activeNow")
      : t("connect.multi.inBackground")
    : slot.reconnecting
      ? t("connect.status.reconnecting")
      : t("connect.status.disconnected");

  return (
    <div
      className={["radio-slot-row", slot.active ? "active" : ""].join(" ")}
      role="button"
      tabIndex={0}
      aria-current={slot.active ? "true" : undefined}
      onClick={() => switchToSlot(slot.id)}
      onKeyDown={(e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          switchToSlot(slot.id);
        }
      }}
    >
      <span className="radio-slot-avatar">
        <Avatar name={slot.name} size={40} icon={<RadioIcon size={20} />} />
        <span className={["radio-slot-dot", dotClass].join(" ")} aria-hidden="true" />
      </span>
      <span className="radio-slot-main">
        <span className="radio-slot-name">
          <span className="radio-slot-title">{slot.name}</span>
          {slot.active ? <CheckIcon size={15} className="radio-slot-check" /> : null}
        </span>
        {metaParts.length > 0 ? <span className="radio-slot-meta">{metaParts.join(" · ")}</span> : null}
        <span className={["radio-slot-status", online ? "" : slot.reconnecting ? "warn" : "bad"].join(" ")}>{statusLine}</span>
      </span>
      {!slot.active && slot.unread > 0 ? <span className="radio-slot-unread">{slot.unread}</span> : null}
      <Button
        size="sm"
        onClick={(e) => {
          e.stopPropagation();
          void disconnectSlot(slot.id);
        }}
      >
        {t("connect.multi.disconnectShort")}
      </Button>
    </div>
  );
}

/** Bottom sheet / modal listing every connected radio slot with quick switch, disconnect, and "+ Connect another radio". */
export function RadioSwitcherSheet() {
  const radios = useRadios();
  const atLimit = radios.slots.length >= MAX_RADIOS;
  return (
    <Sheet open={radios.switcherOpen} onClose={closeRadioSwitcher} title={t("connect.multi.title")}>
      <div className="radio-switcher">
        <div className="radio-switcher-list">
          {radios.slots.map((slot) => (
            <SlotRow key={slot.id} slot={slot} />
          ))}
        </div>
        <Button variant="primary" size="lg" className="radio-switcher-add" disabled={atLimit} onClick={openAddRadio}>
          <PlusIcon size={17} />
          {t("connect.multi.addAnother")}
        </Button>
        {atLimit ? (
          <p className="radio-switcher-hint">{t("connect.multi.limitReached", { max: MAX_RADIOS })}</p>
        ) : radios.slots.length >= 2 ? (
          <p className="radio-switcher-hint">{t("connect.multi.holdHint")}</p>
        ) : null}
      </div>
    </Sheet>
  );
}
