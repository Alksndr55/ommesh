import { useEffect, useState } from "react";
import type { SessionState } from "@meshnet/meshcore";
import { t } from "../i18n/index.js";
import { useSession } from "./session.js";

export interface RemoteWait {
  active: boolean;
  queued: boolean;
  /** Seconds left until the reply times out, or "queued" while waiting its turn; null before the radio has sent it. */
  text: string | null;
}

/**
 * Where one remote request stands in the radio's queue, as a short label to
 * show beside the button that sent it: the seconds left once on air, "queued"
 * while waiting behind another request, and nothing when idle.
 */
export function remoteWaitLabel(remote: SessionState["remote"], key: string, label: string, now: number): RemoteWait {
  const { active, queued } = remote;
  if (active && active.key === key && active.label === label) {
    if (active.until === null) return { active: true, queued: false, text: null };
    const secs = Math.max(1, Math.ceil((active.until - now) / 1000));
    return { active: true, queued: false, text: t("node.unit.seconds", { value: secs }) };
  }
  if (queued.some((j) => j.key === key && j.label === label)) {
    return { active: false, queued: true, text: t("node.console.queued") };
  }
  return { active: false, queued: false, text: null };
}

/** Live countdown beside a remote action button; ticks only while that request is on the air. */
export function useRemoteWait(key: string, label: string): RemoteWait {
  const state = useSession();
  const { active } = state.remote;
  const counting = !!active && active.key === key && active.label === label && active.until !== null;
  const [now, setNow] = useState(() => Date.now());

  useEffect(() => {
    if (!counting) return;
    setNow(Date.now());
    const timer = setInterval(() => setNow(Date.now()), 250);
    return () => clearInterval(timer);
  }, [counting, active?.id, active?.until]);

  return remoteWaitLabel(state.remote, key, label, now);
}
