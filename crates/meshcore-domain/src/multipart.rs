//! Multi-part message parsing, invisible group tagging, and stream reassembly (#128).
//!
//! Shared 1-to-1 between Web/Desktop (via `meshcore-wasm`) and Android Native (via UniFFI) so
//! both clients split with the same invisible group prefix and reassemble incoming parts into
//! identical bubbles with identical ordering, gap ranges, and timeout transitions.

use serde::{Deserialize, Serialize};

/// Maximum supported part count for a split message.
pub const MAX_PARTS: u8 = 16;

/// Default sliding timeout after the last received part before an incomplete group settles, ms.
pub const DEFAULT_TIMEOUT_MS: i64 = 45_000;

/// Maximum time an incomplete group stays in the active assembling state from its first part, ms.
pub const MAX_ASSEMBLY_WINDOW_MS: i64 = 120_000;

/// Window during which a late-arriving part with a matching invisible group tag still joins its group.
pub const TAGGED_MERGE_WINDOW_MS: i64 = 10 * 60 * 1000;

/// Tighter merge window for untagged parts from third-party clients to avoid joining unrelated messages.
pub const UNTAGGED_MERGE_WINDOW_MS: i64 = 120_000;

/// Four Unicode Default_Ignorable_Code_Point (`Cf`) invisible format characters encoding a 2-bit
/// rolling group ID (`0..=3`, 3 bytes UTF-8 each). They never join emoji (unlike ZWJ), carry no
/// BiDi effect, are preserved by `trim()`, and render with zero width on other MeshCore clients.
pub const GROUP_MARKERS: [char; 4] = ['\u{2060}', '\u{2062}', '\u{2063}', '\u{2064}'];

/// Returns the invisible group marker character for `group_id` (wrapped modulo 4).
pub fn group_marker(group_id: u8) -> char {
    GROUP_MARKERS[(group_id as usize) & 3]
}

/// Decodes a single invisible group marker character back to its 2-bit group ID (`0..=3`).
pub fn decode_group_marker(ch: char) -> Option<u8> {
    GROUP_MARKERS
        .iter()
        .position(|&m| m == ch)
        .map(|idx| idx as u8)
}

/// Result of parsing a single message text as a numbered multi-part chunk.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ParsedPart {
    /// 1-based part index (`1..=total`).
    pub index: u8,
    /// Total parts declared (`2..=MAX_PARTS`).
    pub total: u8,
    /// Invisible 2-bit group ID (`0..=3`) when sent by an Ommesh client, or `None` for third-party parts.
    pub group_id: Option<u8>,
    /// Message text with the invisible group marker and `(i/N)` / `[i/N]` tag removed.
    pub body: String,
}

/// Minimal message metadata needed to group and order a conversation's incoming parts.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MultipartInput {
    pub id: String,
    /// `"in"` or `"out"`. Only incoming messages are grouped into reassembled bubbles.
    pub direction: String,
    pub sender: Option<String>,
    pub text: String,
    /// Sender's unix timestamp in seconds.
    pub timestamp_sec: i64,
    /// Local arrival timestamp in unix milliseconds.
    pub received_at_ms: i64,
}

/// Lifecycle state of an assembled multi-part group.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum AssemblyStatus {
    /// Missing at least one part, and the sliding assembly timeout has not yet expired.
    Assembling,
    /// Missing at least one part after the timeout expired; still accepts late arrivals.
    Incomplete,
    /// Every part `1..=total` has arrived.
    Complete,
}

/// One received part inside an assembled group, ordered by its logical `index`.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AssembledPart {
    /// 1-based part index (`1..=total`).
    pub index: u8,
    /// Original `MessageRecord.id` for this part.
    pub message_id: String,
    /// Cleaned part text (without invisible marker or `(i/N)`).
    pub text: String,
    /// Local arrival timestamp in unix milliseconds.
    pub received_at_ms: i64,
    /// 1-based arrival order within the group (`1` = first part received, etc.).
    pub arrival_order: u8,
}

/// Either a contiguous run of received text or a collapsed range of missing part indices.
/// Drives the live A2 skeleton directly in both Web and Android Native without duplicating logic.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum BodyPiece {
    /// One or more consecutive received parts joined together cleanly.
    Text { text: String },
    /// One missing part (`from == to`) or a consecutive missing range (`from < to`).
    Gap { from: u8, to: u8 },
}

/// A reassembled incoming multi-part group anchored on its first-arrived message.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AssembledGroup {
    /// `MessageRecord.id` of the first-arrived part where the bubble stays anchored in the chat.
    pub anchor_id: String,
    /// IDs of all other received parts folded into this bubble.
    pub hidden_ids: Vec<String>,
    /// Total declared parts (`2..=MAX_PARTS`).
    pub total: u8,
    /// Number of distinct parts received so far (`1..=total`).
    pub received: u8,
    /// Invisible 2-bit group ID when present.
    pub group_id: Option<u8>,
    /// Current lifecycle status at `now_ms`.
    pub status: AssemblyStatus,
    /// Milliseconds remaining until `Assembling` transitions to `Incomplete` (`0` otherwise).
    pub remaining_ms: i64,
    /// Boolean presence bitmap of length `total` (index `i` is part `i + 1`).
    pub present: Vec<bool>,
    /// Ordered pieces of text and collapsed missing-part gaps for A2 rendering.
    pub pieces: Vec<BodyPiece>,
    /// Received parts joined in logical order `1..=total`, suitable for copy/share/reply/complete display.
    pub joined_text: String,
    /// Received parts sorted by `index`, with arrival order for the "How it travelled" sheet.
    pub parts: Vec<AssembledPart>,
    /// Earliest arrival timestamp among parts in the group, ms.
    pub first_received_at_ms: i64,
    /// Latest arrival timestamp among parts in the group, ms.
    pub last_received_at_ms: i64,
}

/// Parses a `(i/N)` or `[i/N]` pair from the interior of brackets/parens.
fn parse_fraction(inner: &str) -> Option<(u8, u8)> {
    let (a, b) = inner.split_once('/')?;
    if a.is_empty() || b.is_empty() || a.len() > 2 || b.len() > 2 {
        return None;
    }
    if !a.bytes().all(|c| c.is_ascii_digit()) || !b.bytes().all(|c| c.is_ascii_digit()) {
        return None;
    }
    let idx: u8 = a.parse().ok()?;
    let total: u8 = b.parse().ok()?;
    if total >= 2 && total <= MAX_PARTS && idx >= 1 && idx <= total {
        Some((idx, total))
    } else {
        None
    }
}

/// Strips a single leading invisible group marker from `s`, returning `(marker_id, rest)`.
fn take_leading_marker(s: &str) -> (Option<u8>, &str) {
    if let Some(first) = s.chars().next() {
        if let Some(gid) = decode_group_marker(first) {
            return (Some(gid), &s[first.len_utf8()..]);
        }
    }
    (None, s)
}

/// Strips a single trailing invisible group marker from `s`, returning `(marker_id, rest)`.
fn take_trailing_marker(s: &str) -> (Option<u8>, &str) {
    if let Some(last) = s.chars().next_back() {
        if let Some(gid) = decode_group_marker(last) {
            return (Some(gid), &s[..s.len() - last.len_utf8()]);
        }
    }
    (None, s)
}

/// Removes any stray invisible group markers from cleaned body text.
fn strip_markers(s: &str) -> String {
    if !s.chars().any(|c| decode_group_marker(c).is_some()) {
        return s.to_string();
    }
    s.chars()
        .filter(|&c| decode_group_marker(c).is_none())
        .collect()
}

/// Parses a message text as a multi-part chunk if it carries a valid `(i/N)` or `[i/N]` tag
/// (at the end or start), extracting any invisible group prefix marker.
pub fn parse_multipart_part(text: &str) -> Option<ParsedPart> {
    let trimmed = text.trim_end_matches([' ', '\t']);
    if trimmed.is_empty() {
        return None;
    }

    // Check for an optional leading invisible prefix marker.
    let (lead_gid, after_lead) = take_leading_marker(trimmed);

    // 1) Trailing tag: `...<marker>? (i/N)` or `... [i/N]` (Ommesh's own format and common MeshCore clients).
    let last_byte = after_lead.as_bytes().last().copied()?;
    if last_byte == b')' || last_byte == b']' {
        let open = if last_byte == b')' { '(' } else { '[' };
        if let Some(open_pos) = after_lead.rfind(open) {
            let inner = &after_lead[open_pos + 1..after_lead.len() - 1];
            if let Some((index, total)) = parse_fraction(inner) {
                let before_tag = &after_lead[..open_pos];
                // Allow optional invisible marker right before `(` or right before the space preceding `(`.
                let (mid_gid, before_mid) = take_trailing_marker(before_tag);
                // Require whitespace separation before the tag (or empty body if a part is tag-only, which we reject).
                let before_space = before_mid.strip_suffix(' ').or_else(|| before_mid.strip_suffix('\n'));
                if let Some(raw_body) = before_space {
                    let (pre_gid, clean_body) = take_trailing_marker(raw_body);
                    let group_id = pre_gid.or(mid_gid).or(lead_gid);
                    let body = strip_markers(clean_body).trim_end().to_string();
                    if !body.is_empty() {
                        return Some(ParsedPart {
                            index,
                            total,
                            group_id,
                            body,
                        });
                    }
                }
            }
        }
    }

    // 2) Leading tag: `(i/N) ...` or `[i/N] ...` (used by some third-party MeshCore clients).
    let after_lead_ws = after_lead.trim_start_matches([' ', '\t']);
    let first_byte = after_lead_ws.as_bytes().first().copied()?;
    if first_byte == b'(' || first_byte == b'[' {
        let close = if first_byte == b'(' { ')' } else { ']' };
        if let Some(close_pos) = after_lead_ws.find(close) {
            let inner = &after_lead_ws[1..close_pos];
            if let Some((index, total)) = parse_fraction(inner) {
                let rest = &after_lead_ws[close_pos + 1..];
                let (after_gid, after_tag) = take_leading_marker(rest);
                if let Some(raw_body) = after_tag
                    .strip_prefix(' ')
                    .or_else(|| after_tag.strip_prefix('\n'))
                {
                    let (post_gid, clean_body) = take_leading_marker(raw_body);
                    let group_id = lead_gid.or(after_gid).or(post_gid);
                    let body = strip_markers(clean_body).trim().to_string();
                    if !body.is_empty() {
                        return Some(ParsedPart {
                            index,
                            total,
                            group_id,
                            body,
                        });
                    }
                }
            }
        }
    }

    None
}

/// Joins two consecutive part bodies cleanly, avoiding double spaces or spaces around newlines.
fn append_body(out: &mut String, piece: &str) {
    if piece.is_empty() {
        return;
    }
    if out.is_empty() {
        out.push_str(piece);
        return;
    }
    let ends_ws = out.chars().next_back().is_some_and(char::is_whitespace);
    let starts_ws = piece.chars().next().is_some_and(char::is_whitespace);
    if !ends_ws && !starts_ws {
        out.push(' ');
    }
    out.push_str(piece);
}

struct OpenGroup {
    sender: Option<String>,
    total: u8,
    group_id: Option<u8>,
    anchor_id: String,
    first_received_at_ms: i64,
    last_received_at_ms: i64,
    parts: Vec<(u8, String, String, i64, u8)>, // (index, id, body, received_at_ms, arrival_order)
}

/// Groups and sorts incoming split messages in a conversation into [`AssembledGroup`]s.
///
/// Only incoming messages (`direction == "in"`) that parse as a multi-part chunk are grouped.
/// Parts with an invisible group marker match only parts carrying the same marker (separating
/// interleaved multi-part messages from the same sender). Untagged parts from third-party clients
/// fall back to matching by `(sender, total)` within [`UNTAGGED_MERGE_WINDOW_MS`] as long as the
/// part index does not collide.
///
/// Single-part groups that have already timed out are only kept as an assembled group when they
/// carry an invisible group marker or belong to a valid multi-part message whose missing parts
/// should be shown; an untagged stray message like `"hello (2/5)"` with only 1 part still shows
/// while assembling and settles cleanly as an incomplete group once timed out.
pub fn assemble_multipart(
    inputs: &[MultipartInput],
    now_ms: i64,
    timeout_ms: i64,
) -> Vec<AssembledGroup> {
    let effective_timeout = if timeout_ms > 0 {
        timeout_ms
    } else {
        DEFAULT_TIMEOUT_MS
    };

    let mut groups: Vec<OpenGroup> = Vec::new();

    for input in inputs {
        if input.direction != "in" {
            continue;
        }
        let Some(parsed) = parse_multipart_part(&input.text) else {
            continue;
        };

        let merge_window = if parsed.group_id.is_some() {
            TAGGED_MERGE_WINDOW_MS
        } else {
            UNTAGGED_MERGE_WINDOW_MS
        };

        // Match against the most recent compatible group from the same sender.
        let found = groups.iter_mut().rev().find(|g| {
            if g.sender != input.sender || g.total != parsed.total {
                return false;
            }
            if g.group_id != parsed.group_id {
                return false;
            }
            if g.parts.iter().any(|p| p.0 == parsed.index) {
                return false;
            }
            (input.received_at_ms - g.last_received_at_ms).abs() <= merge_window
                && (input.received_at_ms - g.first_received_at_ms).abs() <= TAGGED_MERGE_WINDOW_MS
        });

        if let Some(group) = found {
            let arrival_order = (group.parts.len() + 1) as u8;
            if input.received_at_ms < group.first_received_at_ms {
                group.first_received_at_ms = input.received_at_ms;
            }
            if input.received_at_ms > group.last_received_at_ms {
                group.last_received_at_ms = input.received_at_ms;
            }
            group.parts.push((
                parsed.index,
                input.id.clone(),
                parsed.body,
                input.received_at_ms,
                arrival_order,
            ));
        } else {
            groups.push(OpenGroup {
                sender: input.sender.clone(),
                total: parsed.total,
                group_id: parsed.group_id,
                anchor_id: input.id.clone(),
                first_received_at_ms: input.received_at_ms,
                last_received_at_ms: input.received_at_ms,
                parts: vec![(
                    parsed.index,
                    input.id.clone(),
                    parsed.body,
                    input.received_at_ms,
                    1,
                )],
            });
        }
    }

    groups
        .into_iter()
        .map(|mut g| {
            g.parts.sort_by_key(|p| p.0);

            let total = g.total;
            let received = g.parts.len() as u8;
            let complete = received == total;

            // Sliding deadline from the latest part, capped from the first part so an infinite trickle never stalls forever.
            let sliding_deadline = g.last_received_at_ms.saturating_add(effective_timeout);
            let hard_deadline = g
                .first_received_at_ms
                .saturating_add(MAX_ASSEMBLY_WINDOW_MS.max(effective_timeout));
            let deadline = sliding_deadline.min(hard_deadline);
            let remaining_ms = if complete {
                0
            } else {
                (deadline - now_ms).max(0)
            };
            let status = if complete {
                AssemblyStatus::Complete
            } else if remaining_ms > 0 {
                AssemblyStatus::Assembling
            } else {
                AssemblyStatus::Incomplete
            };

            let mut present = vec![false; total as usize];
            let mut slot_text: Vec<Option<&str>> = vec![None; total as usize];
            for p in &g.parts {
                let slot = (p.0 - 1) as usize;
                present[slot] = true;
                slot_text[slot] = Some(p.2.as_str());
            }

            // Build collapsed A2 body pieces (consecutive received text runs + consecutive gap ranges)
            // and clean joined_text in logical order 1..=total.
            let mut pieces: Vec<BodyPiece> = Vec::new();
            let mut joined_text = String::new();
            let mut run_text = String::new();
            let mut gap_start: Option<u8> = None;

            for i in 0..total as usize {
                let part_num = (i + 1) as u8;
                if let Some(txt) = slot_text[i] {
                    if let Some(from) = gap_start.take() {
                        pieces.push(BodyPiece::Gap {
                            from,
                            to: part_num - 1,
                        });
                    }
                    append_body(&mut run_text, txt);
                    append_body(&mut joined_text, txt);
                } else {
                    if !run_text.is_empty() {
                        pieces.push(BodyPiece::Text {
                            text: std::mem::take(&mut run_text),
                        });
                    }
                    if gap_start.is_none() {
                        gap_start = Some(part_num);
                    }
                }
            }
            if let Some(from) = gap_start {
                pieces.push(BodyPiece::Gap { from, to: total });
            }
            if !run_text.is_empty() {
                pieces.push(BodyPiece::Text { text: run_text });
            }

            let hidden_ids: Vec<String> = g
                .parts
                .iter()
                .filter(|p| p.1 != g.anchor_id)
                .map(|p| p.1.clone())
                .collect();

            let parts: Vec<AssembledPart> = g
                .parts
                .into_iter()
                .map(|(index, message_id, text, received_at_ms, arrival_order)| AssembledPart {
                    index,
                    message_id,
                    text,
                    received_at_ms,
                    arrival_order,
                })
                .collect();

            AssembledGroup {
                anchor_id: g.anchor_id,
                hidden_ids,
                total,
                received,
                group_id: g.group_id,
                status,
                remaining_ms,
                present,
                pieces,
                joined_text,
                parts,
                first_received_at_ms: g.first_received_at_ms,
                last_received_at_ms: g.last_received_at_ms,
            }
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn msg(id: &str, sender: &str, text: &str, received_at_ms: i64) -> MultipartInput {
        MultipartInput {
            id: id.to_string(),
            direction: "in".to_string(),
            sender: Some(sender.to_string()),
            text: text.to_string(),
            timestamp_sec: received_at_ms / 1000,
            received_at_ms,
        }
    }

    #[test]
    fn parses_invisible_marker_and_plain_suffix() {
        let m0 = group_marker(0);
        let m2 = group_marker(2);
        let p = parse_multipart_part(&format!("Привет мир{m0} (1/5)")).unwrap();
        assert_eq!(p.index, 1);
        assert_eq!(p.total, 5);
        assert_eq!(p.group_id, Some(0));
        assert_eq!(p.body, "Привет мир");

        // Leading invisible marker also works.
        let p2 = parse_multipart_part(&format!("{m2}Вторая часть (2/5)")).unwrap();
        assert_eq!(p2.index, 2);
        assert_eq!(p2.total, 5);
        assert_eq!(p2.group_id, Some(2));
        assert_eq!(p2.body, "Вторая часть");

        // Untagged third-party [3/5] and leading (1/3) also parse cleanly.
        let p3 = parse_multipart_part("Третья часть [3/5]").unwrap();
        assert_eq!(p3.index, 3);
        assert_eq!(p3.total, 5);
        assert_eq!(p3.group_id, None);
        assert_eq!(p3.body, "Третья часть");

        let p4 = parse_multipart_part("(1/3) Начало длинного текста").unwrap();
        assert_eq!(p4.index, 1);
        assert_eq!(p4.total, 3);
        assert_eq!(p4.body, "Начало длинного текста");

        // Regular messages and invalid fractions are ignored.
        assert!(parse_multipart_part("Обычное сообщение").is_none());
        assert!(parse_multipart_part("Встреча 1/12 в 18:00").is_none());
        assert!(parse_multipart_part("Оценка (5/4)").is_none());
        assert!(parse_multipart_part("Тест (1/1)").is_none());
    }

    #[test]
    fn reassembles_out_of_order_five_part_message() {
        let m = group_marker(1);
        let inputs = vec![
            msg("m1", "Wan7", &format!("Первая{m} (1/5)"), 1_000),
            msg("m2", "Wan7", &format!("вторая{m} (2/5)"), 4_000),
            msg("m4", "Wan7", &format!("четвёртая{m} (4/5)"), 8_000),
            msg("m5", "Wan7", &format!("пятая{m} (5/5)"), 11_000),
        ];

        // Before 3/5 arrives: Assembling with gap at 3.
        let partial = assemble_multipart(&inputs, 20_000, DEFAULT_TIMEOUT_MS);
        assert_eq!(partial.len(), 1);
        let g = &partial[0];
        assert_eq!(g.anchor_id, "m1");
        assert_eq!(g.status, AssemblyStatus::Assembling);
        assert_eq!(g.received, 4);
        assert_eq!(g.total, 5);
        assert_eq!(g.present, vec![true, true, false, true, true]);
        assert_eq!(
            g.pieces,
            vec![
                BodyPiece::Text {
                    text: "Первая вторая".to_string()
                },
                BodyPiece::Gap { from: 3, to: 3 },
                BodyPiece::Text {
                    text: "четвёртая пятая".to_string()
                },
            ]
        );

        // After timeout elapses without 3/5: Incomplete.
        let timed_out = assemble_multipart(&inputs, 80_000, DEFAULT_TIMEOUT_MS);
        assert_eq!(timed_out[0].status, AssemblyStatus::Incomplete);
        assert_eq!(timed_out[0].remaining_ms, 0);

        // Late arrival of 3/5 still slots into place and completes the message!
        let mut all = inputs;
        all.push(msg("m3", "Wan7", &format!("третья{m} (3/5)"), 95_000));
        let done = assemble_multipart(&all, 96_000, DEFAULT_TIMEOUT_MS);
        assert_eq!(done.len(), 1);
        assert_eq!(done[0].status, AssemblyStatus::Complete);
        assert_eq!(
            done[0].joined_text,
            "Первая вторая третья четвёртая пятая"
        );
        assert_eq!(done[0].parts[2].arrival_order, 5);
    }

    #[test]
    fn collapses_consecutive_missing_parts_into_single_gap_range() {
        let m = group_marker(0);
        let inputs = vec![msg("m1", "Wan7", &format!("Начало{m} (1/5)"), 1_000)];
        let groups = assemble_multipart(&inputs, 5_000, DEFAULT_TIMEOUT_MS);
        assert_eq!(
            groups[0].pieces,
            vec![
                BodyPiece::Text {
                    text: "Начало".to_string()
                },
                BodyPiece::Gap { from: 2, to: 5 },
            ]
        );
    }

    #[test]
    fn separates_interleaved_messages_from_same_sender_via_invisible_marker() {
        let a = group_marker(0);
        let b = group_marker(1);
        let inputs = vec![
            msg("a1", "Wan7", &format!("Первое A{a} (1/3)"), 1_000),
            msg("b1", "Wan7", &format!("Первое B{b} (1/3)"), 2_000),
            msg("a3", "Wan7", &format!("Третье A{a} (3/3)"), 3_000),
            msg("b2", "Wan7", &format!("Второе B{b} (2/3)"), 4_000),
            msg("b3", "Wan7", &format!("Третье B{b} (3/3)"), 5_000),
        ];

        let groups = assemble_multipart(&inputs, 10_000, DEFAULT_TIMEOUT_MS);
        assert_eq!(groups.len(), 2);

        // Group A: 2 of 3, missing part 2.
        assert_eq!(groups[0].anchor_id, "a1");
        assert_eq!(groups[0].status, AssemblyStatus::Assembling);
        assert_eq!(groups[0].group_id, Some(0));
        assert_eq!(groups[0].received, 2);

        // Group B: Complete!
        assert_eq!(groups[1].anchor_id, "b1");
        assert_eq!(groups[1].status, AssemblyStatus::Complete);
        assert_eq!(groups[1].group_id, Some(1));
        assert_eq!(groups[1].joined_text, "Первое B Второе B Третье B");
    }

    #[test]
    fn ignores_outgoing_messages() {
        let m = group_marker(0);
        let inputs = vec![MultipartInput {
            id: "out1".to_string(),
            direction: "out".to_string(),
            sender: None,
            text: format!("Моё{m} (1/2)"),
            timestamp_sec: 10,
            received_at_ms: 10_000,
        }];
        assert!(assemble_multipart(&inputs, 11_000, DEFAULT_TIMEOUT_MS).is_empty());
    }
}
