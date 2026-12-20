//! Shared message composer math, segmenting, quoting, splitting, and transliteration.
//!
//! Matched 1-to-1 with `apps/web/src/lib/composer.ts` so Web (WASM), Android/iOS (UniFFI),
//! and Desktop compute identical byte budgets, AES-16 block counts, LoRa airtime, reply quotes,
//! and multi-part splits.

use meshcore_protocol::airtime::{lora_airtime_ms, AirtimeRadio};
use meshcore_protocol::codes::{DIRECT_TEXT_LEN, ROOM_TEXT_LEN};
use meshcore_protocol::group::CHANNEL_TEXT_LEN;
use serde::{Deserialize, Serialize};

use crate::format::{byte_to_utf16, utf16_to_byte, FormatRun, RichFormatKind};
use crate::place::text_with_places;
use crate::text::{looks_different, pack_lookalikes_flags, MentionQuery};

/// The cipher's block size: past each boundary the packet grows by another 16 bytes of air.
pub const BLOCK: usize = 16;

/// Time (4 B) and flags (1 B) before the text.
pub const STAMP: usize = 5;

/// How much of a message a reply quotes by default (in Unicode scalar values).
const QUOTE_CHARS: usize = 15;

/// Max UTF-8 bytes a reply quote may expand to when disambiguating later messages.
const QUOTE_BYTES: usize = 30;

/// Ellipsis suffix used for truncated reply quotes (MCO Advanced compatible).
pub const QUOTE_CUT: &str = "...";

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RadioShape {
    pub spreading_factor: u8,
    pub bandwidth_hz: u32,
    /// Coding rate denominator: 5..=8 (4/5 .. 4/8).
    pub coding_rate: u8,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum HeaderKind {
    Direct,
    Channel,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ComposerTarget {
    Direct,
    Room,
    Channel,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Cost {
    /// UTF-8 bytes as typed.
    pub typed: usize,
    /// UTF-8 bytes as sent (after lookalike packing).
    pub used: usize,
    /// Prefix bytes before the text (channel `name: `, reply mention, etc.).
    pub prefix: usize,
    /// Remaining text byte budget (`ceiling - prefix`, may be negative).
    pub budget: i64,
    /// Bytes over budget (`0` when it fits).
    pub over: usize,
    /// Plaintext bytes fed to AES (`STAMP + prefix + used`).
    pub plain: usize,
    /// 16-byte AES blocks (`ceil(plain / 16)`).
    pub blocks: usize,
    /// Full LoRa packet payload bytes (`header + blocks * 16`).
    pub packet: usize,
    /// Time on air in ms, or `None` when radio parameters are unknown.
    pub air_ms: Option<f64>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Segment {
    pub text: String,
    pub mention: bool,
    pub over: bool,
    pub swapped: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FormattedSegment {
    pub text: String,
    pub mention: bool,
    pub over: bool,
    pub swapped: bool,
    pub marker: bool,
    pub kinds: Vec<RichFormatKind>,
}

/// Semtech time on air for `size` bytes with MeshCore's preamble length.
pub fn airtime_ms(size: usize, radio: RadioShape) -> f64 {
    lora_airtime_ms(
        size,
        AirtimeRadio {
            bandwidth_hz: radio.bandwidth_hz as f64,
            spreading_factor: radio.spreading_factor,
            coding_rate: radio.coding_rate,
        },
    )
}

/// Packet overhead bytes outside the ciphertext.
pub fn header_bytes(kind: HeaderKind, path_bytes: usize) -> usize {
    match kind {
        HeaderKind::Channel => 1 + 1 + 1 + 2,
        HeaderKind::Direct => 1 + 1 + path_bytes + 1 + 1 + 2,
    }
}

/// Byte length of a contact's encoded route in a packet.
pub fn path_bytes(out_path_len: u8) -> usize {
    if out_path_len == 0xff {
        0
    } else {
        (out_path_len as usize & 63) * ((out_path_len as usize >> 6) + 1)
    }
}

/// Maximum prefix + text bytes for a destination kind.
pub fn ceiling_of(kind: ComposerTarget) -> usize {
    match kind {
        ComposerTarget::Channel => CHANNEL_TEXT_LEN,
        ComposerTarget::Room => ROOM_TEXT_LEN,
        ComposerTarget::Direct => DIRECT_TEXT_LEN,
    }
}

/// Byte thresholds where another 16-byte AES block begins (meter ticks).
pub fn block_edges(ceiling: usize) -> Vec<usize> {
    let mut edges = Vec::new();
    let mut at = BLOCK - STAMP;
    while at < ceiling {
        edges.push(at);
        at += BLOCK;
    }
    edges
}

/// Computes message byte cost, AES blocks, packet size, and optional LoRa airtime.
pub fn cost_of(
    text: &str,
    pack_on: bool,
    pack_near: bool,
    pack_cursive: bool,
    prefix: &str,
    ceiling: usize,
    header: usize,
    radio: Option<RadioShape>,
) -> Cost {
    let typed = text.len();
    let packed = pack_lookalikes_flags(text, pack_on, pack_near, pack_cursive);
    let used = packed.len();
    let prefix_len = prefix.len();
    let budget = ceiling as i64 - prefix_len as i64;
    let over = (used as i64 - budget).max(0) as usize;
    let plain = STAMP + prefix_len + used;
    let blocks = plain.div_ceil(BLOCK);
    let packet = header + blocks * BLOCK;
    let air_ms = radio.map(|r| airtime_ms(packet, r));
    Cost {
        typed,
        used,
        prefix: prefix_len,
        budget,
        over,
        plain,
        blocks,
        packet,
        air_ms,
    }
}

/// Finds `@[name]` mention spans as UTF-8 byte ranges.
fn mention_byte_ranges(text: &str) -> Vec<(usize, usize)> {
    let mut out = Vec::new();
    let mut at = 0;
    while at < text.len() {
        let Some(rel) = text[at..].find("@[") else {
            break;
        };
        let start = at + rel;
        let inner = start + 2;
        if let Some(stop_rel) = text[inner..].find([']', '\n']) {
            let stop = inner + stop_rel;
            if text.as_bytes()[stop] == b']' {
                let char_count = text[inner..stop].chars().count();
                if (1..=32).contains(&char_count) {
                    out.push((start, stop + 1));
                    at = stop + 1;
                    continue;
                }
            }
        }
        at = inner;
    }
    out
}

/// Cuts typed text into merged runs marking mentions, overflow past `budget`, and swapped lookalikes.
pub fn segments(
    text: &str,
    pack_on: bool,
    pack_near: bool,
    pack_cursive: bool,
    budget: i64,
    mark_swapped: bool,
) -> Vec<Segment> {
    let mentions = mention_byte_ranges(text);
    let mut out: Vec<Segment> = Vec::new();
    let mut used: i64 = 0;

    for (byte_idx, c) in text.char_indices() {
        let in_mention = mentions
            .iter()
            .any(|&(a, b)| byte_idx >= a && byte_idx < b);
        if in_mention {
            used += c.len_utf8() as i64;
        } else {
            let mut buf = [0u8; 4];
            let s = c.encode_utf8(&mut buf);
            let packed = pack_lookalikes_flags(s, pack_on, pack_near, pack_cursive);
            used += packed.len() as i64;
        }
        let over = used > budget;
        let swapped = !in_mention && !over && mark_swapped && looks_different(c);
        if let Some(last) = out.last_mut() {
            if last.mention == in_mention && last.over == over && last.swapped == swapped {
                last.text.push(c);
                continue;
            }
        }
        out.push(Segment {
            text: c.to_string(),
            mention: in_mention,
            over,
            swapped,
        });
    }
    out
}

/// Splits composer [`Segment`]s along UTF-16 [`FormatRun`] boundaries.
pub fn with_format(segs: &[Segment], runs: &[FormatRun]) -> Vec<FormattedSegment> {
    let mut out = Vec::new();
    let mut at_u16 = 0usize;
    let mut r = 0usize;
    for seg in segs {
        let seg_u16_len = byte_to_utf16(&seg.text, seg.text.len());
        let end_u16 = at_u16 + seg_u16_len;
        let mut from_u16 = at_u16;
        while from_u16 < end_u16 {
            while r < runs.len() && runs[r].end <= from_u16 {
                r += 1;
            }
            let run = runs.get(r);
            let to_u16 = run.map(|rn| end_u16.min(rn.end)).unwrap_or(end_u16);
            let slice_start = utf16_to_byte(&seg.text, from_u16 - at_u16);
            let slice_end = utf16_to_byte(&seg.text, to_u16 - at_u16);
            out.push(FormattedSegment {
                text: seg.text[slice_start..slice_end].to_string(),
                mention: seg.mention,
                over: seg.over,
                swapped: seg.swapped,
                marker: run.map(|rn| rn.marker).unwrap_or(false),
                kinds: run.map(|rn| rn.kinds.clone()).unwrap_or_default(),
            });
            from_u16 = to_u16;
        }
        at_u16 = end_u16;
    }
    out
}

/// Active `@query` mention before UTF-16 `caret`, returning `start` in UTF-16 code units.
pub fn mention_query_utf16(value: &str, caret_utf16: usize) -> Option<MentionQuery> {
    let caret_b = utf16_to_byte(value, caret_utf16);
    let before = &value[..caret_b];
    let at_b = before.rfind('@')?;
    if at_b > 0 {
        let prev = before[..at_b].chars().next_back()?;
        if !prev.is_whitespace() {
            return None;
        }
    }
    let query = &before[at_b + 1..];
    if query.chars().count() > 24
        || query
            .chars()
            .any(|c| c.is_whitespace() || matches!(c, '@' | '[' | ']'))
    {
        return None;
    }
    Some(MentionQuery {
        start: byte_to_utf16(value, at_b),
        query: query.to_string(),
    })
}

pub fn mention_of(name: &str) -> String {
    format!("@[{name}] ")
}

/// Byte length of a leading reply quote head `^(?:@\[[^\]\n]{1,32}\][ \n])?>[^\n]*\n`.
fn quote_head_bytes(text: &str) -> usize {
    let mut pos = 0;
    if let Some(after_at) = text.strip_prefix("@[") {
        if let Some(stop_rel) = after_at.find([']', '\n']) {
            if after_at.as_bytes()[stop_rel] == b']' {
                let inner = &after_at[..stop_rel];
                let count = inner.chars().count();
                if (1..=32).contains(&count) {
                    let after_bracket = 2 + stop_rel + 1;
                    if let Some(next_ch) = text[after_bracket..].chars().next() {
                        if next_ch == ' ' || next_ch == '\n' {
                            let cand = after_bracket + next_ch.len_utf8();
                            if text[cand..].starts_with('>') {
                                pos = cand;
                            }
                        }
                    }
                }
            }
        }
    }
    if !text[pos..].starts_with('>') {
        return 0;
    }
    let Some(nl) = text[pos + 1..].find('\n') else {
        return 0;
    };
    pos + 1 + nl + 1
}

/// UTF-16 length of a reply head at the start of `text` (`0` if none).
pub fn quote_head_length_utf16(text: &str) -> usize {
    let b = quote_head_bytes(text);
    byte_to_utf16(text, b)
}

/// Strips leading reply quote head and leading `@[name] ` mentions, replaces places with words,
/// and collapses whitespace.
pub fn quote_source(text: &str, place_fallback: &str) -> String {
    let head = quote_head_bytes(text);
    let mut rest = &text[head..];
    // Strip `^(?:@\[[^\]\n]{1,32}\] ?)+`
    loop {
        let Some(after_at) = rest.strip_prefix("@[") else {
            break;
        };
        let Some(stop_rel) = after_at.find([']', '\n']) else {
            break;
        };
        if after_at.as_bytes()[stop_rel] != b']' {
            break;
        }
        let count = after_at[..stop_rel].chars().count();
        if !(1..=32).contains(&count) {
            break;
        }
        rest = &after_at[stop_rel + 1..];
        if let Some(after_sp) = rest.strip_prefix(' ') {
            rest = after_sp;
        }
    }
    let with_places = text_with_places(rest, place_fallback);
    with_places
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn shared_start(a: &[char], b: &[char]) -> usize {
    a.iter().zip(b.iter()).take_while(|(x, y)| x == y).count()
}

/// Builds the reply quote snippet for `text`, extending up to `QUOTE_BYTES` when needed
/// to distinguish from `later` messages by the same sender.
pub fn quote_of(text: &str, later: &[String], place_fallback: &str) -> String {
    let said = quote_source(text, place_fallback);
    let chars: Vec<char> = said.chars().collect();
    let mut need = 0usize;
    for other in later {
        let other_chars: Vec<char> = quote_source(other, place_fallback).chars().collect();
        need = need.max(shared_start(&chars, &other_chars) + 1);
    }
    let fits = |n: usize| -> bool {
        let byte_len: usize = chars[..n].iter().map(|c| c.len_utf8()).sum();
        byte_len <= QUOTE_BYTES
    };
    let reach = need.min(chars.len());
    let n = if need > QUOTE_CHARS && fits(reach) {
        let mut n = reach;
        let mut end = n;
        while end < chars.len() && chars[end] != ' ' {
            end += 1;
        }
        if fits(end) {
            n = end;
        }
        if n >= chars.len() {
            return said;
        }
        n
    } else {
        let floor = if need <= QUOTE_CHARS { need } else { 0 };
        if chars.len() <= QUOTE_CHARS {
            return said;
        }
        let mut n = QUOTE_CHARS;
        let space = chars[..n].iter().rposition(|&c| c == ' ');
        if chars.get(n) != Some(&' ') {
            if let Some(sp) = space {
                if sp >= floor.max(8) {
                    n = sp;
                }
            }
        }
        n
    };
    let prefix: String = chars[..n].iter().collect();
    let trimmed = prefix.trim_end_matches(|c: char| {
        c.is_whitespace() || matches!(c, '.' | ',' | ';' | ':' | '!' | '?' | '-')
    });
    format!("{trimmed}{QUOTE_CUT}")
}

/// Splits an oversized text between words into parts that each fit `budget` UTF-8 bytes
/// with their ` (i/N)` suffix. Matches `apps/web/src/lib/composer.ts` `splitParts`.
pub fn split_parts(text: &str, budget: usize) -> Vec<String> {
    split_parts_with_group(text, budget, None)
}

/// Splits an oversized text into parts fitting `budget` UTF-8 bytes, optionally attaching a
/// 3-byte invisible group marker right before ` (i/N)` so interleaved split messages from the
/// same sender stay separate when reassembled (#128).
pub fn split_parts_with_group(text: &str, budget: usize, group_id: Option<u8>) -> Vec<String> {
    let marker = group_id.map(crate::multipart::group_marker);
    let marker_str = marker.map(|c| c.to_string()).unwrap_or_default();
    for n in 2..16usize {
        let mut parts: Vec<String> = Vec::new();
        let mut current = String::new();
        let room = |parts_len: usize| -> i64 {
            budget as i64 - format!("{marker_str} ({}/{n})", parts_len + 1).len() as i64
        };

        // Tokenize like `text.split(/(\s+)/)`
        let mut i = 0;
        let bytes = text.as_bytes();
        while i < bytes.len() {
            let start = i;
            let is_ws = text[i..].chars().next().is_some_and(char::is_whitespace);
            while i < bytes.len() {
                let ch = text[i..].chars().next().unwrap();
                if ch.is_whitespace() != is_ws {
                    break;
                }
                i += ch.len_utf8();
            }
            let word = &text[start..i];
            if (current.len() + word.len()) as i64 <= room(parts.len()) {
                current.push_str(word);
                continue;
            }
            if !current.trim().is_empty() {
                parts.push(current.trim().to_string());
            }
            current = if !word.trim().is_empty() {
                word.to_string()
            } else {
                String::new()
            };
            while current.len() as i64 > room(parts.len()) {
                let r = room(parts.len());
                if r <= 0 {
                    break;
                }
                let mut cut = 0;
                for (bidx, ch) in current.char_indices() {
                    if (bidx + ch.len_utf8()) as i64 > r {
                        break;
                    }
                    cut = bidx + ch.len_utf8();
                }
                if cut == 0 {
                    break;
                }
                parts.push(current[..cut].to_string());
                current = current[cut..].to_string();
            }
        }
        if !current.trim().is_empty() {
            parts.push(current.trim().to_string());
        }
        if parts.len() <= n {
            let total = parts.len();
            return parts
                .into_iter()
                .enumerate()
                .map(|(idx, p)| format!("{p}{marker_str} ({}/{total})", idx + 1))
                .collect();
        }
    }
    vec![text.to_string()]
}

/// Russian -> compact Latin transliteration matched 1-to-1 with `apps/web/src/lib/composer.ts`.
pub fn translit(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for c in text.chars() {
        let lower = c.to_lowercase().next().unwrap_or(c);
        let latin = match lower {
            'а' => Some("a"),
            'б' => Some("b"),
            'в' => Some("v"),
            'г' => Some("g"),
            'д' => Some("d"),
            'е' => Some("e"),
            'ё' => Some("yo"),
            'ж' => Some("zh"),
            'з' => Some("z"),
            'и' => Some("i"),
            'й' => Some("y"),
            'к' => Some("k"),
            'л' => Some("l"),
            'м' => Some("m"),
            'н' => Some("n"),
            'о' => Some("o"),
            'п' => Some("p"),
            'р' => Some("r"),
            'с' => Some("s"),
            'т' => Some("t"),
            'у' => Some("u"),
            'ф' => Some("f"),
            'х' => Some("h"),
            'ц' => Some("c"),
            'ч' => Some("ch"),
            'ш' => Some("sh"),
            'щ' => Some("sch"),
            'ъ' => Some(""),
            'ы' => Some("y"),
            'ь' => Some(""),
            'э' => Some("e"),
            'ю' => Some("yu"),
            'я' => Some("ya"),
            _ => None,
        };
        match latin {
            None => out.push(c),
            Some(l) => {
                if c != lower && !l.is_empty() {
                    let mut chars = l.chars();
                    if let Some(first) = chars.next() {
                        for up in first.to_uppercase() {
                            out.push(up);
                        }
                        out.push_str(chars.as_str());
                    }
                } else {
                    out.push_str(l);
                }
            }
        }
    }
    out
}

/// True when `text` contains any Unicode Cyrillic block character (`U+0400..=U+04FF`).
pub fn has_cyrillic(text: &str) -> bool {
    text.chars().any(|c| ('\u{0400}'..='\u{04FF}').contains(&c))
}

#[cfg(test)]
mod tests {
    use super::*;

    const PKIO: RadioShape = RadioShape {
        spreading_factor: 7,
        bandwidth_hz: 62_500,
        coding_rate: 7,
    };

    #[test]
    fn cost_and_block_edges_match_web() {
        let cost = cost_of(
            "Буду в 10:15 у входа, возьму запасной аккумулятор для T-Echo",
            true,
            false,
            false,
            "",
            ceiling_of(ComposerTarget::Direct),
            header_bytes(HeaderKind::Direct, 2),
            Some(PKIO),
        );
        assert_eq!(cost.typed, 99);
        assert_eq!(cost.used, 88);
        assert_eq!(cost.budget, 158);
        assert_eq!(cost.over, 0);
        assert_eq!(cost.plain, 93);
        assert_eq!(cost.blocks, 6);
        assert_eq!(cost.packet, 8 + 96);
        assert_eq!(format!("{:.0}", cost.air_ms.unwrap()), "535");

        assert_eq!(
            block_edges(ceiling_of(ComposerTarget::Direct)),
            vec![11, 27, 43, 59, 75, 91, 107, 123, 139, 155]
        );
    }

    #[test]
    fn segments_and_quotes_match_web() {
        let runs = segments("@[Петя] три", true, true, true, 30, true);
        let pairs: Vec<(&str, bool)> = runs.iter().map(|r| (r.text.as_str(), r.swapped)).collect();
        assert_eq!(
            pairs,
            vec![("@[Петя]", false), (" ", false), ("т", true), ("р", false), ("и", true)]
        );

        assert_eq!(quote_of("А с моста кто-нибудь пробовал?", &[], "Place"), "А с моста...");
        assert_eq!(
            quote_of(
                "Поднял антенну на мачту, теперь бьёт до самого города",
                &["Поднял антенну ещё на метр".to_string()],
                "Place"
            ),
            "Поднял антенну н..."
        );
        assert_eq!(quote_of("geo:55.75,37.62;u=1000", &[], "Place"), "📍 Place");
        assert_eq!(translit("Щука съела Ёжика"), "Schuka sela Yozhika");
    }
}
