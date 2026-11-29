//! Shared message text utilities matched 1-to-1 with `apps/web/src/lib/{composer,lookalikes,place,webLinks,textFormat,pastedKey}.ts`.

use serde::{Deserialize, Serialize};
use unicode_segmentation::UnicodeSegmentation;

/// Lookalike packing aggressiveness (matches 3-level setting in Web & Android).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum LookalikeLevel {
    Off,
    #[default]
    Exact,
    Near,
    Cursive,
}

/// A parsed geographic place embedded in a MeshCore message.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Place {
    pub lat: f64,
    pub lon: f64,
    pub accuracy_m: Option<f64>,
    pub rough: bool,
    pub label: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MentionQuery {
    pub start: usize,
    pub query: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FormatSpan {
    pub kind: FormatKind,
    pub text: String,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum FormatKind {
    Plain,
    Bold,
    Italic,
    Strike,
    Code,
    CodeBlock,
    Spoiler,
    Math,
    Mention,
    Link,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum PastedKey {
    Contact {
        public_key: String,
        name: Option<String>,
        kind: Option<u8>,
    },
    Channel {
        name: String,
        secret_hex: String,
    },
}

/// Swaps Cyrillic letters that visually match Latin twins to save UTF-8 bytes on the air,
/// preserving `@[Mentions]` and `$$math$$` blocks.
pub fn pack_lookalikes(text: &str, level: LookalikeLevel) -> String {
    if level == LookalikeLevel::Off {
        return text.to_string();
    }
    let near = matches!(level, LookalikeLevel::Near | LookalikeLevel::Cursive);
    let cursive = level == LookalikeLevel::Cursive;
    map_outside_protected(text, |chunk| {
        let mut out = String::with_capacity(chunk.len());
        for c in chunk.chars() {
            let mapped = match c {
                'а' => Some('a'),
                'е' => Some('e'),
                'о' => Some('o'),
                'р' => Some('p'),
                'с' => Some('c'),
                'х' => Some('x'),
                'і' => Some('i'),
                'А' => Some('A'),
                'В' => Some('B'),
                'Е' => Some('E'),
                'К' => Some('K'),
                'М' => Some('M'),
                'Н' => Some('H'),
                'О' => Some('O'),
                'Р' => Some('P'),
                'С' => Some('C'),
                'Т' => Some('T'),
                'Х' => Some('X'),
                'І' => Some('I'),
                'у' if near => Some('y'),
                'У' if near => Some('Y'),
                'ё' if near => Some('e'),
                'Ё' if near => Some('E'),
                'З' if near => Some('3'),
                'Ь' if near => Some('b'),
                'т' if cursive => Some('m'),
                'п' if cursive => Some('n'),
                'и' if cursive => Some('u'),
                _ => None,
            };
            out.push(mapped.unwrap_or(c));
        }
        out
    })
}

/// Reverses lookalike packing word-by-word when a word already contains Cyrillic characters
/// ("Read in Cyrillic" setting from `apps/web/src/lib/lookalikes.ts`).
pub fn decode_lookalikes(text: &str) -> String {
    map_outside_protected(text, |chunk| {
        let mut out = String::with_capacity(chunk.len());
        let mut word_start = 0;
        let bytes = chunk.as_bytes();
        let mut i = 0;
        while i < chunk.len() {
            let ch = chunk[i..].chars().next().unwrap();
            let clen = ch.len_utf8();
            if ch.is_alphanumeric() {
                i += clen;
            } else {
                if i > word_start {
                    decode_word(&chunk[word_start..i], &mut out);
                }
                out.push(ch);
                i += clen;
                word_start = i;
            }
        }
        if word_start < bytes.len() {
            decode_word(&chunk[word_start..], &mut out);
        }
        out
    })
}

fn decode_word(word: &str, out: &mut String) {
    let has_cyr = word.chars().any(is_cyrillic);
    if !has_cyr {
        out.push_str(word);
        return;
    }
    for c in word.chars() {
        let mapped = match c {
            'a' => 'а',
            'e' => 'е',
            'o' => 'о',
            'p' => 'р',
            'c' => 'с',
            'x' => 'х',
            'y' => 'у',
            'A' => 'А',
            'B' => 'В',
            'E' => 'Е',
            'K' => 'К',
            'M' => 'М',
            'H' => 'Н',
            'O' => 'О',
            'P' => 'Р',
            'C' => 'С',
            'T' => 'Т',
            'X' => 'Х',
            'Y' => 'У',
            _ => c,
        };
        out.push(mapped);
    }
}

pub fn has_cyrillic(text: &str) -> bool {
    text.chars().any(is_cyrillic)
}

fn is_cyrillic(c: char) -> bool {
    ('\u{0400}'..='\u{04FF}').contains(&c)
}

/// Readable Cyrillic -> Latin transliteration preserving `@[Mentions]` and `$$math$$`.
pub fn translit_ru(text: &str) -> String {
    map_outside_protected(text, |chunk| {
        let mut out = String::with_capacity(chunk.len());
        for c in chunk.chars() {
            let rep: Option<&str> = match c {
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
                'ц' => Some("ts"),
                'ч' => Some("ch"),
                'ш' => Some("sh"),
                'щ' => Some("sch"),
                'ъ' | 'ь' => Some(""),
                'ы' => Some("y"),
                'э' => Some("e"),
                'ю' => Some("yu"),
                'я' => Some("ya"),
                'А' => Some("A"),
                'Б' => Some("B"),
                'В' => Some("V"),
                'Г' => Some("G"),
                'Д' => Some("D"),
                'Е' => Some("E"),
                'Ё' => Some("Yo"),
                'Ж' => Some("Zh"),
                'З' => Some("Z"),
                'И' => Some("I"),
                'Й' => Some("Y"),
                'К' => Some("K"),
                'Л' => Some("L"),
                'М' => Some("M"),
                'Н' => Some("N"),
                'О' => Some("O"),
                'П' => Some("P"),
                'Р' => Some("R"),
                'С' => Some("S"),
                'Т' => Some("T"),
                'У' => Some("U"),
                'Ф' => Some("F"),
                'Х' => Some("H"),
                'Ц' => Some("Ts"),
                'Ч' => Some("Ch"),
                'Ш' => Some("Sh"),
                'Щ' => Some("Sch"),
                'Ъ' | 'Ь' => Some(""),
                'Ы' => Some("Y"),
                'Э' => Some("E"),
                'Ю' => Some("Yu"),
                'Я' => Some("Ya"),
                _ => None,
            };
            if let Some(s) = rep {
                out.push_str(s);
            } else {
                out.push(c);
            }
        }
        out
    })
}

/// Applies `f` only outside `@[Mention]` tokens and `$$formula$$` spans.
fn map_outside_protected(text: &str, f: impl Fn(&str) -> String) -> String {
    let mut out = String::with_capacity(text.len());
    let mut rest = text;
    while !rest.is_empty() {
        let next_mention = rest.find("@[");
        let next_math = rest.find("$$");
        let next = match (next_mention, next_math) {
            (Some(a), Some(b)) => Some((a.min(b), a <= b)),
            (Some(a), None) => Some((a, true)),
            (None, Some(b)) => Some((b, false)),
            (None, None) => None,
        };
        let Some((idx, is_mention)) = next else {
            out.push_str(&f(rest));
            break;
        };
        out.push_str(&f(&rest[..idx]));
        let after = &rest[idx..];
        if is_mention {
            if let Some(close) = after[2..].find(']') {
                if !after[2..2 + close].contains('\n') && close <= 32 {
                    let end = 2 + close + 1;
                    out.push_str(&after[..end]);
                    rest = &after[end..];
                    continue;
                }
            }
            out.push_str(&f(&after[..2]));
            rest = &after[2..];
        } else {
            if let Some(close) = after[2..].find("$$") {
                if close > 0 && !after[2..].starts_with('$') {
                    let end = 2 + close + 2;
                    out.push_str(&after[..end]);
                    rest = &after[end..];
                    continue;
                }
            }
            out.push_str(&f(&after[..2]));
            rest = &after[2..];
        }
    }
    out
}

/// Splits an oversized message into `(1/N)` .. `(N/N)` chunks fitting within `budget` UTF-8 bytes.
pub fn split_parts(text: &str, budget: usize) -> Vec<String> {
    let trimmed = text.trim();
    if trimmed.is_empty() || trimmed.len() <= budget || budget < 16 {
        return vec![trimmed.to_string()];
    }
    for n in 2..=15usize {
        let mut parts: Vec<String> = Vec::new();
        let mut current = String::new();
        let mut i = 0;
        let bytes = trimmed.as_bytes();
        while i < bytes.len() {
            let start = i;
            let is_ws = trimmed[i..].chars().next().is_some_and(char::is_whitespace);
            while i < bytes.len() {
                let ch = trimmed[i..].chars().next().unwrap();
                if ch.is_whitespace() != is_ws {
                    break;
                }
                i += ch.len_utf8();
            }
            let token = &trimmed[start..i];
            let suffix_len = format!(" ({}/{n})", parts.len() + 1).len();
            let room = budget.saturating_sub(suffix_len).max(8);

            if current.len() + token.len() <= room {
                current.push_str(token);
                continue;
            }
            if !current.trim().is_empty() {
                parts.push(current.trim().to_string());
                current.clear();
            }
            if !token.trim().is_empty() {
                current.push_str(token);
            }
            while {
                let s_len = format!(" ({}/{n})", parts.len() + 1).len();
                let r = budget.saturating_sub(s_len).max(8);
                current.len() > r
            } {
                let s_len = format!(" ({}/{n})", parts.len() + 1).len();
                let r = budget.saturating_sub(s_len).max(8);
                let mut cut = 0;
                for (bidx, ch) in current.char_indices() {
                    if bidx + ch.len_utf8() > r {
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
                .map(|(idx, p)| format!("{p} ({}/{total})", idx + 1))
                .collect();
        }
    }
    vec![trimmed.to_string()]
}

/// Detects an active `@query` mention token ending at UTF-8 byte index `caret` (clamped to text end).
pub fn mention_query(text: &str, caret_byte: usize) -> Option<MentionQuery> {
    let mut safe = caret_byte.min(text.len());
    while safe > 0 && !text.is_char_boundary(safe) {
        safe -= 1;
    }
    let before = &text[..safe];
    let at = before.rfind('@')?;
    if at > 0 {
        let prev = before[..at].chars().next_back()?;
        if !prev.is_whitespace() {
            return None;
        }
    }
    let query = &before[at + 1..];
    if query.chars().count() > 24
        || query
            .chars()
            .any(|c| c.is_whitespace() || c == '@' || c == '[' || c == ']')
    {
        return None;
    }
    Some(MentionQuery {
        start: at,
        query: query.to_string(),
    })
}

/// Parses MeshCore place payloads (`geo:`, `m:`, `[WAY]`, `[LOC]`).
pub fn parse_place(text: &str) -> Option<Place> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return None;
    }
    let mut lines = trimmed.lines();
    let first = lines.next()?.trim();
    let extra_label: String = lines.collect::<Vec<_>>().join(" ").trim().to_string();

    if let Some(rest) = first
        .strip_prefix("geo:")
        .or_else(|| first.strip_prefix("GEO:"))
    {
        let (coords_part, rest_after_q) = match rest.split_once('?') {
            Some((c, q)) => (c, Some(q)),
            None => (rest, None),
        };
        let mut params = coords_part.split(';');
        let latlon = params.next()?;
        let (lat_s, lon_s) = latlon.split_once(',')?;
        let lat: f64 = lat_s.trim().parse().ok()?;
        let lon: f64 = lon_s.trim().parse().ok()?;
        if !valid_lat_lon(lat, lon) {
            return None;
        }
        let mut accuracy_m = None;
        for p in params {
            if let Some(u) = p.strip_prefix("u=") {
                accuracy_m = u.trim().parse::<f64>().ok().filter(|v| v.is_finite());
            }
        }
        let mut label = extra_label;
        if let Some(q) = rest_after_q {
            if label.is_empty() {
                if let Some(open) = q.find('(') {
                    if let Some(close) = q[open + 1..].find(')') {
                        label = q[open + 1..open + 1 + close].to_string();
                    }
                }
            }
        }
        let rough = accuracy_m.is_some_and(|u| u >= 100.0) || low_precision(lat_s, lon_s);
        return Some(Place {
            lat,
            lon,
            accuracy_m,
            rough,
            label,
        });
    }

    if let Some(rest) = first.strip_prefix("m:") {
        let mut parts = rest.split('|');
        let latlon = parts.next()?;
        let (lat_s, lon_s) = latlon.split_once(',')?;
        let lat: f64 = lat_s.trim().parse().ok()?;
        let lon: f64 = lon_s.trim().parse().ok()?;
        if !valid_lat_lon(lat, lon) {
            return None;
        }
        let label = parts
            .next()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string)
            .unwrap_or(extra_label);
        return Some(Place {
            lat,
            lon,
            accuracy_m: None,
            rough: low_precision(lat_s, lon_s),
            label,
        });
    }

    for prefix in ["[WAY]", "[LOC]"] {
        if let Some(rest) = first.strip_prefix(prefix) {
            let rest = rest.trim();
            let (coords_tok, tail) = match rest.split_once(char::is_whitespace) {
                Some((c, t)) => (c, t.trim()),
                None => (rest, ""),
            };
            let (lat_s, lon_s) = coords_tok.split_once(',')?;
            let lat: f64 = lat_s.trim().parse().ok()?;
            let lon: f64 = lon_s.trim().parse().ok()?;
            if !valid_lat_lon(lat, lon) {
                return None;
            }
            let label = if !tail.is_empty() {
                tail.to_string()
            } else {
                extra_label
            };
            return Some(Place {
                lat,
                lon,
                accuracy_m: None,
                rough: low_precision(lat_s, lon_s),
                label,
            });
        }
    }

    // Also detect embedded `geo:lat,lon...` anywhere inside the message text
    // (matches `apps/web/src/lib/place.ts` `PLACE_SOURCE`).
    for needle in ["geo:", "GEO:"] {
        if let Some(pos) = trimmed.find(needle) {
            let after = &trimmed[pos + needle.len()..];
            let token = after.split_whitespace().next().unwrap_or("");
            let (coords_part, rest_after_q) = match token.split_once('?') {
                Some((c, q)) => (c, Some(q)),
                None => (token, None),
            };
            let mut params = coords_part.split(';');
            if let Some(latlon) = params.next() {
                if let Some((lat_s, lon_s)) = latlon.split_once(',') {
                    if let (Ok(lat), Ok(lon)) = (
                        lat_s.trim().parse::<f64>(),
                        lon_s.trim().trim_end_matches(|c: char| !c.is_ascii_digit()).parse::<f64>(),
                    ) {
                        if valid_lat_lon(lat, lon) {
                            let mut accuracy_m = None;
                            for p in params {
                                if let Some(u) = p.strip_prefix("u=").or_else(|| p.strip_prefix("U=")) {
                                    let clean_u = u.trim().trim_end_matches(|c: char| !c.is_ascii_digit() && c != '.');
                                    accuracy_m = clean_u.parse::<f64>().ok().filter(|v| v.is_finite());
                                }
                            }
                            let before = trimmed[..pos].trim();
                            let after_tok = after[token.len()..].trim();
                            let mut label = if let Some(q) = rest_after_q {
                                if let Some(open) = q.find('(') {
                                    if let Some(close) = q[open + 1..].find(')') {
                                        q[open + 1..open + 1 + close].to_string()
                                    } else {
                                        String::new()
                                    }
                                } else {
                                    String::new()
                                }
                            } else {
                                String::new()
                            };
                            if label.is_empty() {
                                label = [before, after_tok]
                                    .into_iter()
                                    .filter(|s| !s.is_empty())
                                    .collect::<Vec<_>>()
                                    .join(" ");
                            }
                            let rough = accuracy_m.is_some_and(|u| u >= 500.0) || low_precision(lat_s, lon_s);
                            return Some(Place {
                                lat,
                                lon,
                                accuracy_m,
                                rough,
                                label,
                            });
                        }
                    }
                }
            }
        }
    }

    None
}

fn valid_lat_lon(lat: f64, lon: f64) -> bool {
    lat.is_finite()
        && lon.is_finite()
        && (-90.0..=90.0).contains(&lat)
        && (-180.0..=180.0).contains(&lon)
        && !(lat.abs() < 1e-6 && lon.abs() < 1e-6)
}

fn low_precision(lat_s: &str, lon_s: &str) -> bool {
    let dec = |s: &str| {
        s.trim()
            .split_once('.')
            .map(|(_, f)| f.trim_end_matches('0').len())
            .unwrap_or(0)
    };
    dec(lat_s) <= 2 && dec(lon_s) <= 2
}

/// Extracts all `http://` and `https://` URLs from text, stripping trailing punctuation.
pub fn extract_web_links(text: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut idx = 0;
    while idx < text.len() {
        let rest = &text[idx..];
        let next = rest
            .find("https://")
            .into_iter()
            .chain(rest.find("http://"))
            .min();
        let Some(rel) = next else { break };
        let start = idx + rel;
        let tail = &text[start..];
        let end_rel = tail
            .find(|c: char| c.is_whitespace() || matches!(c, '<' | '>' | '"' | '\'' | ']'))
            .unwrap_or(tail.len());
        let candidate = &tail[..end_rel];
        let trimmed = candidate.trim_end_matches(|c: char| {
            matches!(c, '.' | ',' | ';' | ':' | '!' | '?' | ')' | '}')
        });
        if trimmed.len() > "https://a.b".len() && trimmed.contains('.') {
            if !out.iter().any(|existing| existing == trimmed) {
                out.push(trimmed.to_string());
            }
        }
        idx = start + end_rel.max(1);
    }
    out
}

/// Returns the longest URL in `text` (at least 12 chars) eligible for shortening.
pub fn longest_link(text: &str) -> Option<String> {
    extract_web_links(text)
        .into_iter()
        .filter(|u| u.len() >= 12)
        .max_by_key(|u| u.len())
}

/// Parses inline message formatting: `**bold**`, `*italic*`, `~~strike~~`, `` `code` ``,
/// ```` ```code``` ````, `||spoiler||`, `$$math$$`, `@[Mention]`, and `https://...` links.
pub fn parse_format_spans(text: &str) -> Vec<FormatSpan> {
    let mut out = Vec::new();
    let mut rest = text;
    let mut plain = String::new();

    let flush = |plain: &mut String, out: &mut Vec<FormatSpan>| {
        if !plain.is_empty() {
            out.push(FormatSpan {
                kind: FormatKind::Plain,
                text: std::mem::take(plain),
            });
        }
    };

    while !rest.is_empty() {
        if rest.starts_with("```") {
            if let Some(end) = rest[3..].find("```") {
                if end > 0 {
                    flush(&mut plain, &mut out);
                    out.push(FormatSpan {
                        kind: FormatKind::CodeBlock,
                        text: rest[3..3 + end].trim().to_string(),
                    });
                    rest = &rest[3 + end + 3..];
                    continue;
                }
            }
        }
        if rest.starts_with("$$") && !rest[2..].starts_with('$') {
            if let Some(end) = rest[2..].find("$$") {
                if end > 0 {
                    flush(&mut plain, &mut out);
                    out.push(FormatSpan {
                        kind: FormatKind::Math,
                        text: rest[2..2 + end].trim().to_string(),
                    });
                    rest = &rest[2 + end + 2..];
                    continue;
                }
            }
        }
        if rest.starts_with("@[") {
            if let Some(end) = rest[2..].find(']') {
                let inner = &rest[2..2 + end];
                if !inner.is_empty() && inner.chars().count() <= 32 && !inner.contains('\n') {
                    flush(&mut plain, &mut out);
                    out.push(FormatSpan {
                        kind: FormatKind::Mention,
                        text: inner.to_string(),
                    });
                    rest = &rest[2 + end + 1..];
                    continue;
                }
            }
        }
        if rest.starts_with("https://") || rest.starts_with("http://") {
            let end_rel = rest
                .find(|c: char| c.is_whitespace() || matches!(c, '<' | '>' | '"' | '\'' | ']'))
                .unwrap_or(rest.len());
            let raw = &rest[..end_rel];
            let trimmed = raw.trim_end_matches(|c: char| {
                matches!(c, '.' | ',' | ';' | ':' | '!' | '?' | ')' | '}')
            });
            if trimmed.len() > "https://a.b".len() && trimmed.contains('.') {
                flush(&mut plain, &mut out);
                out.push(FormatSpan {
                    kind: FormatKind::Link,
                    text: trimmed.to_string(),
                });
                rest = &rest[trimmed.len()..];
                continue;
            }
        }
        if let Some((delim, kind)) = [
            ("||", FormatKind::Spoiler),
            ("**", FormatKind::Bold),
            ("~~", FormatKind::Strike),
            ("`", FormatKind::Code),
            ("*", FormatKind::Italic),
        ]
        .into_iter()
        .find(|(d, _)| rest.starts_with(d))
        {
            let dlen = delim.len();
            if let Some(end) = rest[dlen..].find(delim) {
                let inner = &rest[dlen..dlen + end];
                if !inner.is_empty()
                    && !inner.starts_with(' ')
                    && !inner.ends_with(' ')
                    && !inner.contains('\n')
                {
                    flush(&mut plain, &mut out);
                    out.push(FormatSpan {
                        kind,
                        text: inner.to_string(),
                    });
                    rest = &rest[dlen + end + dlen..];
                    continue;
                }
            }
        }
        let ch = rest.chars().next().unwrap();
        plain.push(ch);
        rest = &rest[ch.len_utf8()..];
    }
    flush(&mut plain, &mut out);
    out
}

/// Strips inline formatting markers for compact chat list previews, replacing `||spoiler||` with `•••`.
pub fn plain_preview(text: &str) -> String {
    let mut out = String::new();
    for span in parse_format_spans(text) {
        match span.kind {
            FormatKind::Spoiler => out.push_str("•••"),
            FormatKind::Mention => {
                out.push('@');
                out.push_str(&span.text);
            }
            _ => out.push_str(&span.text),
        }
    }
    out
}

/// Returns `Some(1..=3)` when `text` consists exclusively of 1 to 3 emoji graphemes (and spaces).
pub fn emoji_only_count(text: &str) -> Option<usize> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return None;
    }
    let mut count = 0usize;
    for g in trimmed.graphemes(true) {
        if g.chars().all(char::is_whitespace) {
            continue;
        }
        if !is_emoji_grapheme(g) {
            return None;
        }
        count += 1;
        if count > 3 {
            return None;
        }
    }
    if (1..=3).contains(&count) {
        Some(count)
    } else {
        None
    }
}

/// Returns the first emoji grapheme in `name` (handles ZWJ, variation selectors, and flags).
pub fn first_emoji_grapheme(name: &str) -> Option<String> {
    name.graphemes(true)
        .find(|g| is_emoji_grapheme(g))
        .map(str::to_string)
}

fn is_emoji_grapheme(g: &str) -> bool {
    let mut has_emoji_cp = false;
    for c in g.chars() {
        let u = c as u32;
        if matches!(u, 0x200D | 0xFE0F | 0x20E3 | 0x1F3FB..=0x1F3FF) {
            has_emoji_cp = true;
            continue;
        }
        if matches!(
            u,
            0x231A..=0x23FF
                | 0x2600..=0x27BF
                | 0x2B05..=0x2B55
                | 0x1F000..=0x1FAFF
        ) {
            has_emoji_cp = true;
            continue;
        }
        if c.is_ascii_alphanumeric() && g.contains('\u{20E3}') {
            continue;
        }
        return false;
    }
    has_emoji_cp
}

/// Parses a pasted 64-hex public key or `meshcore://...` contact/channel URI.
pub fn parse_pasted_key(raw: &str) -> Option<PastedKey> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Some(body) = trimmed
        .strip_prefix("meshcore://")
        .or_else(|| trimmed.strip_prefix("MESHCORE://"))
    {
        let (head, query) = body.split_once('?').unwrap_or((body, ""));
        let head_clean = head.trim().trim_matches('/');
        if head_clean.eq_ignore_ascii_case("channel") {
            let mut name = String::new();
            let mut secret = String::new();
            for pair in query.split('&') {
                if let Some((k, v)) = pair.split_once('=') {
                    match k {
                        "name" | "n" => name = url_decode(v),
                        "secret" | "psk" | "key" | "s" => secret = v.trim().to_ascii_lowercase(),
                        _ => {}
                    }
                }
            }
            if secret.len() == 32 && secret.bytes().all(|b| b.is_ascii_hexdigit()) {
                return Some(PastedKey::Channel {
                    name: if name.is_empty() {
                        "Channel".into()
                    } else {
                        name
                    },
                    secret_hex: secret,
                });
            }
        }
        let mut key = String::new();
        let mut name = None;
        let mut kind = None;
        if head_clean.len() == 64 && head_clean.bytes().all(|b| b.is_ascii_hexdigit()) {
            key = head_clean.to_ascii_lowercase();
        }
        for pair in query.split('&') {
            if let Some((k, v)) = pair.split_once('=') {
                match k {
                    "key" | "pk" | "pub" | "k" => {
                        let cand = v.trim();
                        if cand.len() == 64 && cand.bytes().all(|b| b.is_ascii_hexdigit()) {
                            key = cand.to_ascii_lowercase();
                        }
                    }
                    "name" | "n" => {
                        let dec = url_decode(v);
                        if !dec.is_empty() {
                            name = Some(dec);
                        }
                    }
                    "type" | "t" => {
                        kind = v.trim().parse::<u8>().ok();
                    }
                    _ => {}
                }
            }
        }
        if key.len() == 64 {
            return Some(PastedKey::Contact {
                public_key: key,
                name,
                kind,
            });
        }
    }

    let hex_only: String = trimmed
        .chars()
        .filter(|c| c.is_ascii_hexdigit())
        .collect();
    if hex_only.len() == 64 {
        return Some(PastedKey::Contact {
            public_key: hex_only.to_ascii_lowercase(),
            name: None,
            kind: None,
        });
    }
    None
}

fn url_decode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'+' {
            out.push(b' ');
            i += 1;
        } else if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let Ok(hex) = std::str::from_utf8(&bytes[i + 1..i + 3]) {
                if let Ok(val) = u8::from_str_radix(hex, 16) {
                    out.push(val);
                    i += 3;
                    continue;
                }
            }
            out.push(bytes[i]);
            i += 1;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
    }
    String::from_utf8_lossy(&out).into_owned()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn three_level_lookalikes_and_decode_preserve_mentions_and_math() {
        let input = "Привет @[Ольга] $$a+b$$ тут";
        let exact = pack_lookalikes(input, LookalikeLevel::Exact);
        assert!(exact.contains("@[Ольга]"));
        assert!(exact.contains("$$a+b$$"));
        assert!(exact.len() < input.len());

        let cursive = pack_lookalikes(input, LookalikeLevel::Cursive);
        assert!(cursive.len() <= exact.len());

        let decoded = decode_lookalikes(&exact);
        assert!(decoded.contains("Привет"));
    }

    #[test]
    fn parse_format_handles_mentions_links_spoilers_and_math() {
        let spans = parse_format_spans("Hi @[Alex] check **https://ommesh.ru** and ||secret|| $$x^2$$");
        assert!(spans.iter().any(|s| s.kind == FormatKind::Mention && s.text == "Alex"));
        assert!(spans.iter().any(|s| s.kind == FormatKind::Spoiler && s.text == "secret"));
        assert!(spans.iter().any(|s| s.kind == FormatKind::Math && s.text == "x^2"));
    }

    #[test]
    fn emoji_and_flag_graphemes_work() {
        assert_eq!(emoji_only_count("👍❤️"), Some(2));
        assert_eq!(emoji_only_count("🇷🇺"), Some(1));
        assert_eq!(emoji_only_count("hi 👍"), None);
        assert_eq!(first_emoji_grapheme("🌲 Тайга"), Some("🌲".into()));
    }

    #[test]
    fn pasted_key_parses_hex_and_meshcore_uri() {
        let key = "a".repeat(64);
        assert_eq!(
            parse_pasted_key(&format!("meshcore://{key}?name=Omsk+Tower&type=2")),
            Some(PastedKey::Contact {
                public_key: key.clone(),
                name: Some("Omsk Tower".into()),
                kind: Some(2),
            })
        );
        assert_eq!(
            parse_pasted_key(&key),
            Some(PastedKey::Contact {
                public_key: key,
                name: None,
                kind: None,
            })
        );
    }
}
