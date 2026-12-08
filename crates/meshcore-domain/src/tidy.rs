//! Shared contact freshness (`heard_at` / `last_word`) and radio clean-up (`tidy`) logic.
//!
//! Single source of truth across Web/WASM, Desktop, and Android/iOS (UniFFI).
//!
//! Freshness for clean-up and silent-node hiding NEVER trusts a remote node's own advert
//! clock when the local radio stamped `last_mod`: a repeater restarted without an RTC or
//! NTP stamps its adverts in the past (e.g. 1970 or firmware build date), and taking
//! `min(last_advert, last_mod)` caused auto-tidy to delete actively heard repeaters every
//! day in a loop (#145).

use serde::{Deserialize, Serialize};

use crate::node_order::FLAG_FAVOURITE;

pub const DAY_MS: i64 = 24 * 3600 * 1000;
pub const RULE_EVERY_MS: i64 = 24 * 3600 * 1000;
pub const MEMORY_WARN_RATIO: f64 = 0.9;

/// Whether a contact's MeshCore advert type is an infrastructure node (repeater, room, sensor).
pub const fn is_node_type(kind: u8) -> bool {
    matches!(kind, 2 | 3 | 4)
}

/// Whether a contact has the favourite star flag set.
pub const fn is_favourite(flags: u8) -> bool {
    (flags & FLAG_FAVOURITE) != 0
}

/// When this radio or app last heard the node, ms, or 0 — for display and list sorting.
///
/// An advert carries the sender's own clock, and some run hours ahead: taken as is, such a
/// node reads "just now" and tops every list for as long as its clock is wrong. The radio
/// stamps the contact with its own clock (`last_mod`) when it stores the advert, so the
/// advert counts no later than `last_mod`. Direct local evidence (`last_heard_at_ms`) from
/// adverts in `LogRxData`, DMs, ACKs, path updates, and node replies overrides stale clocks.
pub fn contact_heard_at_ms(
    last_advert: u32,
    last_mod: u32,
    last_heard_at_ms: Option<i64>,
) -> i64 {
    let advert_secs = if last_mod > 0 {
        last_advert.min(last_mod)
    } else {
        last_advert
    };
    let advert_ms = i64::from(advert_secs) * 1000;
    last_heard_at_ms.unwrap_or(0).max(advert_ms).max(0)
}

/// When this radio or app last had word of the node, local ms, by their own clocks and never
/// the remote node's (#101, #145).
///
/// Used for clean-up (`tidy`) and hiding silent nodes:
/// - If the local radio stamped `last_mod > 0`, trust `min(last_mod * 1000, now_ms)` instead
///   of `last_advert` so a repeater with a slow or reset RTC is never treated as stale.
/// - Fall back to `min(last_advert * 1000, now_ms)` only when `last_mod == 0`.
/// - Always take the maximum with `last_heard_at_ms` (local clock observations when the radio
///   dropped a reset-clock advert due to replay protection, or heard a reply/DM/ACK/path).
pub fn contact_last_word_ms(
    last_advert: u32,
    last_mod: u32,
    last_heard_at_ms: Option<i64>,
    now_ms: i64,
) -> i64 {
    let radio_ms = if last_mod > 0 {
        (i64::from(last_mod) * 1000).min(now_ms)
    } else {
        (i64::from(last_advert) * 1000).min(now_ms)
    };
    last_heard_at_ms.unwrap_or(0).max(radio_ms).max(0)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum KeepReason {
    Favourite,
    Yours,
    Chat,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TidyContactInput {
    pub key: String,
    pub kind: u8,
    pub flags: u8,
    pub last_advert: u32,
    #[serde(default)]
    pub last_mod: u32,
    #[serde(default)]
    pub last_heard_at: Option<i64>,
    #[serde(default)]
    pub unsaved: bool,
    #[serde(default)]
    pub is_yours: bool,
    #[serde(default)]
    pub has_chat: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TidyKeptItem {
    pub key: String,
    pub reason: KeepReason,
}

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TidyPlan {
    /// Keys of stale contacts eligible for removal, longest-unheard first.
    pub remove: Vec<String>,
    /// Keys of equally stale contacts protected because they are starred, yours, or have a chat.
    pub kept: Vec<TidyKeptItem>,
}

/// Why a contact is protected from clean-up, or `None` when it may be removed.
pub fn keep_reason(contact: &TidyContactInput) -> Option<KeepReason> {
    if is_favourite(contact.flags) {
        return Some(KeepReason::Favourite);
    }
    if is_node_type(contact.kind) && contact.is_yours {
        return Some(KeepReason::Yours);
    }
    if contact.has_chat {
        return Some(KeepReason::Chat);
    }
    None
}

/// Computes which saved contacts would be removed vs kept for a clean-up threshold of `days`.
/// Passing `days == 0` evaluates every saved contact regardless of last-word timestamp.
pub fn compute_tidy_plan(contacts: &[TidyContactInput], days: u32, now_ms: i64) -> TidyPlan {
    let cutoff_ms = now_ms.saturating_sub(i64::from(days).saturating_mul(DAY_MS));
    let mut quiet: Vec<(&TidyContactInput, i64)> = contacts
        .iter()
        .filter(|c| !c.unsaved)
        .filter_map(|c| {
            let word = contact_last_word_ms(c.last_advert, c.last_mod, c.last_heard_at, now_ms);
            if days == 0 || word < cutoff_ms {
                Some((c, word))
            } else {
                None
            }
        })
        .collect();

    quiet.sort_by_key(|(_, w)| *w);

    let mut plan = TidyPlan::default();
    for (c, _) in quiet {
        if let Some(reason) = keep_reason(c) {
            plan.kept.push(TidyKeptItem {
                key: c.key.clone(),
                reason,
            });
        } else {
            plan.remove.push(c.key.clone());
        }
    }
    plan
}

/// Whether the radio's contact table is at or above the 90% warning mark, or reported full.
pub fn is_memory_tight(used: usize, max: usize, contacts_full: bool) -> bool {
    contacts_full || (max > 0 && (used as f64) >= (max as f64) * MEMORY_WARN_RATIO)
}

/// Pure check for whether the automatic tidy rule should run now.
pub fn should_run_auto_tidy(
    days: Option<u32>,
    last_run_at_ms: i64,
    force: bool,
    now_ms: i64,
) -> bool {
    let Some(d) = days else {
        return false;
    };
    if d == 0 {
        return false;
    }
    force || last_run_at_ms <= 0 || now_ms.saturating_sub(last_run_at_ms) >= RULE_EVERY_MS
}

#[cfg(test)]
mod tests {
    use super::*;

    const NOW_SECS: u32 = 1_750_000_000;
    const NOW_MS: i64 = (NOW_SECS as i64) * 1000;
    const DAY_SECS: u32 = 86_400;

    fn make_contact(key: &str, days_ago: i64) -> TidyContactInput {
        let secs = ((NOW_MS - days_ago * DAY_MS) / 1000).max(0) as u32;
        TidyContactInput {
            key: key.to_string(),
            kind: 2,
            flags: 0,
            last_advert: secs,
            last_mod: secs,
            last_heard_at: None,
            unsaved: false,
            is_yours: false,
            has_chat: false,
        }
    }

    #[test]
    fn slow_or_reset_repeater_clock_is_not_removed_when_last_mod_is_recent() {
        // Issue #145: repeater with reset/slow RTC (2 years behind), stored by local radio 5 min ago.
        let mut rpt = make_contact("rpt_slow_clock", 0);
        rpt.last_advert = NOW_SECS - 700 * DAY_SECS;
        rpt.last_mod = NOW_SECS - 300;
        rpt.last_heard_at = None;

        let plan = compute_tidy_plan(&[rpt], 30, NOW_MS);
        assert!(plan.remove.is_empty(), "recently heard slow-clock repeater must not be removed");
        assert!(plan.kept.is_empty());
    }

    #[test]
    fn rebooted_repeater_with_dropped_adverts_is_saved_by_last_heard_at() {
        // Radio dropped reset-clock adverts so last_mod is 40 days old, but app saw advert in LogRxData 1h ago.
        let mut rpt = make_contact("rpt_dropped", 40);
        rpt.last_heard_at = Some(NOW_MS - 3_600_000);

        let plan = compute_tidy_plan(&[rpt], 30, NOW_MS);
        assert!(plan.remove.is_empty());
    }

    #[test]
    fn fast_clock_node_is_still_removed_when_last_mod_is_old() {
        // Advert claims tomorrow, but radio actually stored it 50 days ago.
        let mut ahead = make_contact("ahead", 50);
        ahead.last_advert = NOW_SECS + DAY_SECS;

        let plan = compute_tidy_plan(&[ahead], 30, NOW_MS);
        assert_eq!(plan.remove, vec!["ahead"]);
    }

    #[test]
    fn restored_or_added_by_key_contact_with_zero_last_advert_is_not_removed() {
        // Added by key or restored: last_advert=0 (or old), last_mod=now.
        let mut added = make_contact("added_by_key", 0);
        added.last_advert = 0;
        added.last_mod = NOW_SECS;

        let plan = compute_tidy_plan(&[added], 30, NOW_MS);
        assert!(plan.remove.is_empty());
    }

    #[test]
    fn clean_up_orders_longest_quiet_first_and_protects_fav_yours_chat_and_skips_unsaved() {
        let fresh = make_contact("fresh", 2);
        let old = make_contact("old", 40);
        let older = make_contact("older", 95);
        let mut fav = make_contact("fav", 60);
        fav.flags = FLAG_FAVOURITE;
        let mut yours = make_contact("yours", 60);
        yours.is_yours = true;
        let mut chat = make_contact("chat", 60);
        chat.kind = 1;
        chat.has_chat = true;
        let mut unsaved = make_contact("unsaved", 60);
        unsaved.unsaved = true;

        let plan = compute_tidy_plan(
            &[fresh, old, older, fav, yours, chat, unsaved],
            30,
            NOW_MS,
        );
        assert_eq!(plan.remove, vec!["older", "old"]);
        assert_eq!(
            plan.kept,
            vec![
                TidyKeptItem {
                    key: "fav".to_string(),
                    reason: KeepReason::Favourite,
                },
                TidyKeptItem {
                    key: "yours".to_string(),
                    reason: KeepReason::Yours,
                },
                TidyKeptItem {
                    key: "chat".to_string(),
                    reason: KeepReason::Chat,
                },
            ]
        );
    }

    #[test]
    fn zero_days_takes_everyone_even_with_fast_radio_clock() {
        let mut ahead_radio = make_contact("now", 0);
        ahead_radio.last_mod = NOW_SECS + 60;
        let old = make_contact("old", 40);
        let mut fav = make_contact("fav", 3);
        fav.flags = FLAG_FAVOURITE;
        let mut unsaved = make_contact("unsaved", 60);
        unsaved.unsaved = true;

        let plan = compute_tidy_plan(&[old, ahead_radio, fav, unsaved], 0, NOW_MS);
        assert_eq!(plan.remove, vec!["old", "now"]);
        assert_eq!(plan.kept.len(), 1);
        assert_eq!(plan.kept[0].key, "fav");
    }

    #[test]
    fn memory_tight_and_auto_tidy_schedule() {
        assert!(!is_memory_tight(8, 10, false));
        assert!(is_memory_tight(9, 10, false));
        assert!(is_memory_tight(2, 10, true));
        assert!(!is_memory_tight(10, 0, false));

        assert!(!should_run_auto_tidy(None, 0, true, NOW_MS));
        assert!(!should_run_auto_tidy(Some(0), 0, true, NOW_MS));
        assert!(should_run_auto_tidy(Some(30), 0, false, NOW_MS));
        assert!(!should_run_auto_tidy(Some(30), NOW_MS - 1_000, false, NOW_MS));
        assert!(should_run_auto_tidy(Some(30), NOW_MS - 1_000, true, NOW_MS));
        assert!(should_run_auto_tidy(
            Some(30),
            NOW_MS - RULE_EVERY_MS,
            false,
            NOW_MS
        ));
    }
}
