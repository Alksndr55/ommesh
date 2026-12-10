import { useCallback, useEffect, useMemo, useState } from "react";
import type { FoundDevice } from "../../transports/index.js";
import { useBackLayer } from "../../lib/back.js";
import { closeJournal, useJournal } from "../../lib/portJournal.js";
import { PortJournal } from "./PortJournal.js";
import { cancelConnect, getLink, useLink } from "../../lib/link.js";
import { closeAddRadio, useRadios } from "../../lib/radios.js";
import { shell } from "../../lib/platform.js";
import { connectors, lastLink, type Connector } from "../../transports/index.js";
import { BackIcon, LinkIcon, PlayIcon } from "../Icons.js";
import { PrivacyButton } from "../Privacy.js";
import { UpdateButton } from "../Updates.js";
import { IconButton } from "../../ui/Button.js";
import { MenuHost, ToastHost } from "../../ui/Menu.js";
import { t } from "../../i18n/index.js";
import { ConnectorPanel } from "./ConnectorPanel.js";
import type { CardSignal } from "./parts.js";
import { cardRadio, RadioCard } from "./RadioCard.js";

/**
 * The screen before a radio is connected (or when adding another radio while
 * existing links remain connected in the background): the radio to connect to
 * at the top, one tab per way of reaching a radio below it, and the app's
 * updates and privacy policy at the bottom.
 */
export function ConnectView({ addMode = false }: { addMode?: boolean }) {
  const list = useMemo(connectors, []);
  const link = useLink();
  const radios = useRadios();
  // In addMode, only show RadioCard while actively connecting or displaying a failed attempt for the new radio.
  const found = addMode && link.phase === "idle" ? null : cardRadio(list, link);
  const journal = useJournal();
  // The board on the card's port, as the list finds it: a port remembered from before was kept without it.
  const [cardUsb, setCardUsb] = useState<FoundDevice["usb"]>(undefined);
  const onCardFound = useCallback(
    (device: FoundDevice | null) => setCardUsb((was) => (was?.vid === device?.usb?.vid && was?.pid === device?.usb?.pid ? was : device?.usb)),
    [],
  );
  const cardDevice = found?.device ?? null;
  const device = useMemo(() => (cardDevice && !cardDevice.usb && cardUsb ? { ...cardDevice, usb: cardUsb } : cardDevice), [cardDevice, cardUsb]);
  const card = found ? { ...found, device } : null;

  // Hardware/swipe back exits addMode without disconnecting active radios.
  useBackLayer(addMode, closeAddRadio);

  // The port's log lets its port go with the screen.
  useEffect(() => () => void closeJournal(), []);
  const [active, setActive] = useState<Connector | null>(() => {
    const wanted = link.target?.connectorId ?? lastLink()?.connectorId;
    return list.find((c) => c.id === wanted) ?? list[0] ?? null;
  });
  // How well the card's radio is heard, from the search under its own tab.
  const [signal, setSignal] = useState<CardSignal>(null);
  const cardHidden = card && active && card.connector.id === active.id ? (card.device?.id ?? null) : null;

  // Esc gives up a connect, or closes addMode when idle.
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key !== "Escape") return;
      if (getLink().phase === "connecting") void cancelConnect();
      else if (addMode) closeAddRadio();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [addMode]);

  const activeNames = radios.slots.map((s) => s.name).filter(Boolean);
  const bgStripText = t("connect.multi.stayConnected", {
    names: activeNames.length > 0 ? activeNames.join(", ") : t("connect.rail.theRadio"),
  });

  return (
    <div className={["connect", journal.device ? "with-log" : ""].join(" ")}>
      <div className="connect-column">
        {addMode ? (
          <header className="connect-brand connect-add-head">
            <IconButton label={t("common.back")} onClick={closeAddRadio}>
              <BackIcon size={20} />
            </IconButton>
            <h1>{t("connect.multi.addTitle")}</h1>
          </header>
        ) : (
          <header className="connect-brand">
            <img src="./icon.svg" alt="" width={28} height={28} />
            <h1>Ommesh</h1>
          </header>
        )}

        {addMode ? (
          <div className="connect-bg-strip" role="status">
            <span className="connect-bg-dot" aria-hidden="true" />
            <span>{bgStripText}</span>
          </div>
        ) : null}

        {list.length === 0 ? (
          <NoLink />
        ) : (
          <>
            {card ? <RadioCard {...card} signal={cardHidden ? signal : null} /> : null}
            <section className="connect-ways">
              {list.length > 1 ? (
                <div className="segmented" role="tablist">
                  {list.map((c) => (
                    <button
                      key={c.id}
                      type="button"
                      role="tab"
                      aria-selected={active?.id === c.id}
                      className={active?.id === c.id ? "on" : ""}
                      onClick={() => setActive(c)}
                    >
                      {/* The pretend radio is not a way to reach one: a Bluetooth mark here hid it from App Review. */}
                      {c.id === "demo" ? <PlayIcon size={16} /> : <LinkIcon kind={c.kind} />}
                      {c.title}
                    </button>
                  ))}
                </div>
              ) : null}
              {active ? (
                <ConnectorPanel
                  key={active.id}
                  connector={active}
                  hideId={cardHidden}
                  other={card !== null}
                  addMode={addMode}
                  onCardSignal={setSignal}
                  onCardFound={onCardFound}
                />
              ) : null}
            </section>
          </>
        )}

        {addMode ? null : (
          <footer className="connect-foot">
            <UpdateButton />
            <PrivacyButton />
          </footer>
        )}
      </div>
      {journal.device ? <PortJournal /> : null}
      {/* The port settings' choices. */}
      <MenuHost />
      {/* The card's bars say their figure in a toast. */}
      <ToastHost />
    </div>
  );
}

function NoLink() {
  const where = shell();
  return (
    <div className="stack">
      <p>{t("connect.noLink.title")}</p>
      <p className="muted">{where === "browser" ? t("connect.noLink.browser") : t("connect.noLink.shell")}</p>
    </div>
  );
}
