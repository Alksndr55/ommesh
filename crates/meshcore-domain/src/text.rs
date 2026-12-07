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

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum PastedKey {
    Contact {
        public_key: String,
        name: Option<String>,
        kind: Option<u8>,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        lat: Option<f64>,
        #[serde(default, skip_serializing_if = "Option::is_none")]
        lon: Option<f64>,
    },
    Channel {
        name: String,
        secret_hex: String,
    },
    PrivateKey {
        #[serde(rename = "isPrivateKey", alias = "is_private_key")]
        is_private_key: bool,
    },
}

/// Swaps Cyrillic letters that visually match Latin twins to save UTF-8 bytes on the air,
/// preserving `@[Mentions]` and `$$math$$` blocks.
pub fn pack_lookalikes(text: &str, level: LookalikeLevel) -> String {
    match level {
        LookalikeLevel::Off => text.to_string(),
        LookalikeLevel::Exact => pack_lookalikes_flags(text, true, false, false),
        LookalikeLevel::Near => pack_lookalikes_flags(text, true, true, false),
        LookalikeLevel::Cursive => pack_lookalikes_flags(text, true, true, true),
    }
}

/// Lookalike packing with independent `on`, `near`, and `cursive` toggles matching Web's `LookalikePrefs`.
pub fn pack_lookalikes_flags(text: &str, on: bool, near: bool, cursive: bool) -> String {
    if !on {
        return text.to_string();
    }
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

/// Whether a letter belongs to the NEAR or CURSIVE lookalike sets (looks visibly different when packed).
pub fn looks_different(ch: char) -> bool {
    matches!(ch, 'у' | 'У' | 'ё' | 'Ё' | 'З' | 'Ь' | 'т' | 'п' | 'и')
}

/// Parsed reply head at the start of a MeshCore message (`apps/web/src/lib/replySource.ts`).
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReplyHead {
    pub name: Option<String>,
    pub gap: String,
    pub quote: Option<String>,
    pub body: String,
}

/// Parses `@[Name] >quote\nbody`, `@[Name]\n>quote\nbody`, `@[Name]: body`, `@[Name] body`,
/// or DM `>quote\nbody`.
pub fn parse_reply_head(text: &str) -> Option<ReplyHead> {
    if text.is_empty() {
        return None;
    }
    if let Some(after_at) = text.strip_prefix("@[") {
        let close = after_at.find(']')?;
        let name = &after_at[..close];
        let name_chars = name.chars().count();
        if !(1..=32).contains(&name_chars) || name.contains('\n') {
            return None;
        }
        let rest = &after_at[close + 1..];
        // Quoted form: `@[Name] >quote\nbody` or `@[Name]\n>quote\nbody`
        if let Some(first) = rest.chars().next() {
            if first == ' ' || first == '\n' {
                let after_gap = &rest[first.len_utf8()..];
                if let Some(after_gt) = after_gap.strip_prefix('>') {
                    if let Some(nl) = after_gt.find('\n') {
                        let quote = &after_gt[..nl];
                        if !quote.is_empty() {
                            return Some(ReplyHead {
                                name: Some(name.to_string()),
                                gap: first.to_string(),
                                quote: Some(quote.to_string()),
                                body: after_gt[nl + 1..].to_string(),
                            });
                        }
                    }
                }
            }
        }
        // Mention-only form: `@[Name]: body`, `@[Name] body`, `@[Name]body` (followed by non-whitespace)
        let (gap, body) = if let Some(b) = rest.strip_prefix(": ") {
            (": ", b)
        } else if let Some(b) = rest.strip_prefix(':') {
            (":", b)
        } else if let Some(b) = rest.strip_prefix(' ') {
            (" ", b)
        } else {
            ("", rest)
        };
        if body.chars().next().is_some_and(|c| !c.is_whitespace()) {
            return Some(ReplyHead {
                name: Some(name.to_string()),
                gap: gap.to_string(),
                quote: None,
                body: body.to_string(),
            });
        }
        return None;
    }
    // DM quote-only form: `>quote\nbody`
    if let Some(after_gt) = text.strip_prefix('>') {
        let nl = after_gt.find('\n')?;
        let quote = &after_gt[..nl];
        if !quote.is_empty() {
            return Some(ReplyHead {
                name: None,
                gap: String::new(),
                quote: Some(quote.to_string()),
                body: after_gt[nl + 1..].to_string(),
            });
        }
    }
    None
}

/// Reverses lookalike packing back into Cyrillic, 1-to-1 with `asCyrillic()` in
/// `apps/web/src/lib/lookalikes.ts`.
///
/// Decodes all three sets (`EXACT`, `NEAR` including `3→З` / `b→Ь`, and `CURSIVE`
/// `m→т`, `n→п`, `u→и`), handles runs of Latin-only twin words next to Cyrillic words
/// (e.g. `"чepeз mpu дня"` -> `"через три дня"`, `"ну u лaдушкu"` -> `"ну и ладушки"`),
/// and preserves `@[Mentions]`, URLs (`https://...`, `www....`), `$$math$$`, and English words.
pub fn decode_lookalikes(text: &str) -> String {
    let mut has_cyr = false;
    let mut has_twin = false;
    for ch in text.chars() {
        if is_ascii_latin(ch) || ch == '3' {
            has_twin = true;
        } else if is_cyrillic_extended(ch) {
            has_cyr = true;
        }
        if has_cyr && has_twin {
            break;
        }
    }
    if !has_cyr || !has_twin {
        return text.to_string();
    }

    struct Word {
        start: usize,
        end: usize,
        back: Option<String>,
        cyrillic: bool,
    }

    let keep_ranges = find_keep_ranges(text);
    let mut words: Vec<Option<Word>> = Vec::new();
    let mut at = 0usize;

    let push_chunk = |chunk_start: usize, chunk_end: usize, words: &mut Vec<Option<Word>>| {
        let slice = &text[chunk_start..chunk_end];
        let mut word_start: Option<usize> = None;
        for (idx, ch) in slice.char_indices() {
            if ch.is_alphanumeric() {
                if word_start.is_none() {
                    word_start = Some(idx);
                }
            } else if let Some(ws) = word_start.take() {
                let s = chunk_start + ws;
                let e = chunk_start + idx;
                let w = &text[s..e];
                let cyr = is_russian_word(w);
                let has_w_twin = w.chars().any(|c| is_ascii_latin(c) || c == '3');
                let back = if has_w_twin {
                    read_back_word(w, cyr, is_opening_pos(text, s))
                } else {
                    Some(w.to_string())
                };
                words.push(Some(Word {
                    start: s,
                    end: e,
                    back,
                    cyrillic: cyr,
                }));
            }
        }
        if let Some(ws) = word_start {
            let s = chunk_start + ws;
            let e = chunk_end;
            let w = &text[s..e];
            let cyr = is_russian_word(w);
            let has_w_twin = w.chars().any(|c| is_ascii_latin(c) || c == '3');
            let back = if has_w_twin {
                read_back_word(w, cyr, is_opening_pos(text, s))
            } else {
                Some(w.to_string())
            };
            words.push(Some(Word {
                start: s,
                end: e,
                back,
                cyrillic: cyr,
            }));
        }
    };

    for (ks, ke) in keep_ranges {
        if ks > at {
            push_chunk(at, ks, &mut words);
        }
        words.push(None);
        at = ke;
    }
    if at < text.len() {
        push_chunk(at, text.len(), &mut words);
    }

    let is_latin_only = |slot: Option<&Option<Word>>| -> bool {
        match slot {
            Some(Some(w)) => {
                !w.cyrillic
                    && w.back
                        .as_deref()
                        .is_some_and(|b| b != &text[w.start..w.end])
            }
            _ => false,
        }
    };

    let mut apply_indices: Vec<usize> = Vec::new();
    let mut i = 0usize;
    while i < words.len() {
        let Some(w) = &words[i] else {
            i += 1;
            continue;
        };
        let Some(b) = w.back.as_deref() else {
            i += 1;
            continue;
        };
        if b == &text[w.start..w.end] {
            i += 1;
            continue;
        }
        if w.cyrillic {
            apply_indices.push(i);
            i += 1;
            continue;
        }
        let mut end = i;
        while is_latin_only(words.get(end + 1)) {
            end += 1;
        }
        let prev_cyr = i > 0 && words[i - 1].as_ref().is_some_and(|p| p.cyrillic);
        let next_cyr = words
            .get(end + 1)
            .and_then(|n| n.as_ref())
            .is_some_and(|n| n.cyrillic);
        if prev_cyr || next_cyr {
            for k in i..=end {
                apply_indices.push(k);
            }
        }
        i = end + 1;
    }

    if apply_indices.is_empty() {
        return text.to_string();
    }

    let mut out = String::with_capacity(text.len() + apply_indices.len() * 4);
    let mut from = 0usize;
    for idx in apply_indices {
        if let Some(w) = &words[idx] {
            if let Some(b) = &w.back {
                out.push_str(&text[from..w.start]);
                out.push_str(b);
                from = w.end;
            }
        }
    }
    out.push_str(&text[from..]);
    out
}

fn find_keep_ranges(text: &str) -> Vec<(usize, usize)> {
    let mut ranges = Vec::new();
    let bytes = text.as_bytes();
    let len = bytes.len();
    let mut i = 0usize;
    while i < len {
        // @[Mention] (1..=32 non-']' non-'\n' chars)
        if bytes[i] == b'@' && i + 1 < len && bytes[i + 1] == b'[' {
            if let Some(rel) = text[i + 2..].find(']') {
                let inner = &text[i + 2..i + 2 + rel];
                let count = inner.chars().count();
                if (1..=32).contains(&count) && !inner.contains('\n') {
                    let end = i + 2 + rel + 1;
                    ranges.push((i, end));
                    i = end;
                    continue;
                }
            }
        }
        // $$math$$ (not $$$)
        if bytes[i] == b'$'
            && i + 1 < len
            && bytes[i + 1] == b'$'
            && !(i + 2 < len && bytes[i + 2] == b'$')
        {
            if let Some(rel) = text[i + 2..].find("$$") {
                if rel > 0 {
                    let end = i + 2 + rel + 2;
                    ranges.push((i, end));
                    i = end;
                    continue;
                }
            }
        }
        // http://, https://, www.
        if bytes[i] == b'h' || bytes[i] == b'H' || bytes[i] == b'w' || bytes[i] == b'W' {
            let rest = &text[i..];
            let rb = rest.as_bytes();
            let is_url = (rb.len() > 7 && rb[..7].eq_ignore_ascii_case(b"http://"))
                || (rb.len() > 8 && rb[..8].eq_ignore_ascii_case(b"https://"))
                || (rb.len() > 4 && rb[..4].eq_ignore_ascii_case(b"www."));
            if is_url {
                let end = rest
                    .find(|c: char| c.is_whitespace())
                    .map(|off| i + off)
                    .unwrap_or(len);
                ranges.push((i, end));
                i = end;
                continue;
            }
        }
        let ch = text[i..].chars().next().unwrap();
        i += ch.len_utf8();
    }
    ranges
}

fn is_ascii_latin(c: char) -> bool {
    c.is_ascii_alphabetic()
}

fn is_cyrillic_extended(c: char) -> bool {
    let code = c as u32;
    (0x0400..=0x052F).contains(&code)
        || (0x1C80..=0x1C8F).contains(&code)
        || (0x2DE0..=0x2DFF).contains(&code)
        || (0xA640..=0xA69F).contains(&code)
}

fn is_exact_cyrillic(c: char) -> bool {
    matches!(
        c,
        'а' | 'е'
            | 'о'
            | 'р'
            | 'с'
            | 'х'
            | 'і'
            | 'А'
            | 'В'
            | 'Е'
            | 'К'
            | 'М'
            | 'Н'
            | 'О'
            | 'Р'
            | 'С'
            | 'Т'
            | 'Х'
            | 'І'
    )
}

fn is_russian_word(word: &str) -> bool {
    word.chars()
        .any(|c| is_cyrillic_extended(c) && !is_exact_cyrillic(c))
}

fn is_opening_pos(text: &str, start: usize) -> bool {
    for ch in text[..start].chars().rev() {
        if ch == ' ' || ch == '\t' {
            continue;
        }
        return matches!(ch, '.' | '!' | '?' | '…' | '\n' | '>' | '«' | '"' | '(');
    }
    true
}

fn is_vowel_any(c: char) -> bool {
    matches!(
        c,
        'а' | 'е'
            | 'ё'
            | 'и'
            | 'о'
            | 'у'
            | 'ы'
            | 'э'
            | 'ю'
            | 'я'
            | 'і'
            | 'a'
            | 'e'
            | 'i'
            | 'o'
            | 'u'
            | 'y'
            | 'А'
            | 'Е'
            | 'Ё'
            | 'И'
            | 'О'
            | 'У'
            | 'Ы'
            | 'Э'
            | 'Ю'
            | 'Я'
            | 'І'
            | 'A'
            | 'E'
            | 'I'
            | 'O'
            | 'U'
            | 'Y'
    )
}

fn back_latin_to_cyr(c: char) -> Option<char> {
    Some(match c {
        'a' => 'а',
        'e' => 'е',
        'o' => 'о',
        'p' => 'р',
        'c' => 'с',
        'x' => 'х',
        'i' => 'і',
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
        'I' => 'І',
        'y' => 'у',
        'Y' => 'У',
        'b' => 'Ь',
        'm' => 'т',
        'n' => 'п',
        'u' => 'и',
        _ => return None,
    })
}

fn three_is_ze(chars: &[char], at: usize, capitals: bool, opening: bool) -> bool {
    if chars.iter().any(|&c| c.is_ascii_digit() && c != '3') {
        return false;
    }
    let rest_count = chars.iter().filter(|&&c| c != '3').count();
    let has_vowel = chars.iter().any(|&c| c != '3' && is_vowel_any(c));
    if !has_vowel {
        return false;
    }
    if capitals {
        return rest_count >= 3;
    }
    let Some(&next) = chars.get(at + 1) else {
        return false;
    };
    let next_is_lower = next.is_lowercase();
    at == 0 && next_is_lower && (is_vowel_any(next) || opening)
}

fn read_back_word(word: &str, cyrillic: bool, opening: bool) -> Option<String> {
    let chars: Vec<char> = word.chars().collect();
    let mut has_digit = false;
    let mut has_three = false;
    let mut has_b = false;
    let mut has_i = false;
    let mut has_mnu = false;
    let mut has_non_b_letter = false;
    let mut all_capitals = true;
    let mut letter_count = 0usize;

    for &c in &chars {
        if c.is_ascii_digit() {
            has_digit = true;
            if c == '3' {
                has_three = true;
            }
            continue;
        }
        letter_count += 1;
        if c == 'b' {
            has_b = true;
        } else {
            has_non_b_letter = true;
            if all_capitals && !c.is_uppercase() {
                all_capitals = false;
            }
            if c == 'i' {
                has_i = true;
            } else if matches!(c, 'm' | 'n' | 'u') {
                has_mnu = true;
            }
        }
    }

    let capitals = has_non_b_letter && all_capitals;
    if !cyrillic {
        if letter_count == 0 {
            return None;
        }
        if has_digit {
            for (i, &c) in chars.iter().enumerate() {
                if c.is_ascii_digit()
                    && (i > 0 || !has_three || !three_is_ze(&chars, 0, capitals, opening))
                {
                    return None;
                }
            }
        }
        if has_i && has_mnu {
            return None;
        }
    }

    let mut out = String::with_capacity(word.len() * 2);
    for (i, &c) in chars.iter().enumerate() {
        if c == '3' {
            out.push(if three_is_ze(&chars, i, capitals, opening) {
                'З'
            } else {
                '3'
            });
        } else if !is_ascii_latin(c) {
            out.push(c);
        } else {
            if has_b && c == 'b' && !capitals {
                return None;
            }
            let mapped = back_latin_to_cyr(c)?;
            out.push(mapped);
        }
    }
    Some(out)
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

/// Parses a pasted 64-hex public key, 32-hex channel secret, 128-hex private key,
/// or `meshcore://...` contact/channel/advert URI — 1-to-1 with `apps/web/src/lib/pastedKey.ts`.
pub fn parse_pasted_key(raw: &str) -> Option<PastedKey> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    if trimmed.len() >= 11 && trimmed[..11].eq_ignore_ascii_case("meshcore://") {
        let body = &trimmed[11..];
        let rest: String = body.chars().filter(|c| !c.is_whitespace()).collect();
        if !rest.is_empty() && rest.len() % 2 == 0 && rest.bytes().all(|b| b.is_ascii_hexdigit()) {
            let bytes = meshcore_protocol::bytes::from_hex(&rest).ok()?;
            let packet = meshcore_protocol::packet::parse_raw_packet(&bytes)?;
            if packet.payload_type != meshcore_protocol::packet::PAYLOAD_TYPE_ADVERT {
                return None;
            }
            let advert = meshcore_protocol::packet::parse_advert(&packet.payload)?;
            let adv_kind = if (1..=4).contains(&advert.kind) {
                advert.kind
            } else {
                1
            };
            return Some(PastedKey::Contact {
                public_key: advert.key,
                name: if advert.name.is_empty() {
                    None
                } else {
                    Some(advert.name)
                },
                kind: Some(adv_kind),
                lat: advert.lat,
                lon: advert.lon,
            });
        }

        let (head, query) = body.split_once('?').unwrap_or((body, ""));
        let head_clean: String = head
            .trim()
            .trim_matches('/')
            .chars()
            .filter(|c| !c.is_whitespace())
            .collect();

        let mut key_param = String::new();
        let mut secret_param = String::new();
        let mut name_param: Option<String> = None;
        let mut kind_param: Option<u8> = None;
        let mut lat_param: Option<f64> = None;
        let mut lon_param: Option<f64> = None;

        if head_clean.len() == 64 && head_clean.bytes().all(|b| b.is_ascii_hexdigit()) {
            key_param = head_clean.to_ascii_lowercase();
        }

        for pair in query.split('&') {
            if let Some((k, v)) = pair.split_once('=') {
                let k_trim = k.trim();
                match k_trim {
                    "public_key" | "pubkey" | "key" | "pk" | "pub" | "k" => {
                        let cand: String = v
                            .chars()
                            .filter(|c| !c.is_whitespace())
                            .collect::<String>()
                            .to_ascii_lowercase();
                        if !cand.is_empty() && key_param.is_empty() {
                            key_param = cand;
                        }
                    }
                    "secret" | "psk" | "s" => {
                        let cand: String = v
                            .chars()
                            .filter(|c| !c.is_whitespace())
                            .collect::<String>()
                            .to_ascii_lowercase();
                        if !cand.is_empty() && secret_param.is_empty() {
                            secret_param = cand;
                        }
                    }
                    "name" | "n" => {
                        let dec = url_decode(v);
                        if !dec.is_empty() {
                            name_param = Some(dec);
                        }
                    }
                    "type" | "t" => {
                        let parsed = v.trim().parse::<u8>().ok();
                        kind_param = Some(match parsed {
                            Some(n) if (1..=4).contains(&n) => n,
                            _ => 1,
                        });
                    }
                    "lat" => {
                        if let Ok(n) = v.trim().parse::<f64>() {
                            if n.is_finite() && (-90.0..=90.0).contains(&n) {
                                lat_param = Some(n);
                            }
                        }
                    }
                    "lon" | "lng" => {
                        if let Ok(n) = v.trim().parse::<f64>() {
                            if n.is_finite() && (-180.0..=180.0).contains(&n) {
                                lon_param = Some(n);
                            }
                        }
                    }
                    _ => {}
                }
            }
        }

        if key_param.len() == 64 && key_param.bytes().all(|b| b.is_ascii_hexdigit()) {
            return Some(PastedKey::Contact {
                public_key: key_param,
                name: name_param,
                kind: kind_param,
                lat: lat_param,
                lon: lon_param,
            });
        }

        let secret = if !secret_param.is_empty() {
            secret_param
        } else {
            key_param
        };
        if secret.len() == 32 && secret.bytes().all(|b| b.is_ascii_hexdigit()) {
            return Some(PastedKey::Channel {
                name: name_param.unwrap_or_default(),
                secret_hex: secret,
            });
        }
        return None;
    }

    let hex: String = trimmed
        .chars()
        .filter(|c| !c.is_whitespace() && *c != ':' && *c != '-')
        .collect::<String>()
        .to_ascii_lowercase();
    if hex.is_empty() || !hex.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    match hex.len() {
        64 => Some(PastedKey::Contact {
            public_key: hex,
            name: None,
            kind: None,
            lat: None,
            lon: None,
        }),
        32 => Some(PastedKey::Channel {
            name: String::new(),
            secret_hex: hex,
        }),
        128 => Some(PastedKey::PrivateKey {
            is_private_key: true,
        }),
        _ => None,
    }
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
        let key = "4523c9e1a07b5f2d8e61b0c4a9d3f7e21c8b6a5d0e9f4c3b2a1d7e6f5c4b3a29".to_string();
        let secret = "8f3a51c20d9e7b44a610e2f59c38d07b".to_string();

        // Bare keys & formatting (spaces, dashes, colons, empty, short, private key, non-hex)
        assert_eq!(parse_pasted_key("  "), None);
        assert_eq!(
            parse_pasted_key(&key),
            Some(PastedKey::Contact {
                public_key: key.clone(),
                name: None,
                kind: None,
                lat: None,
                lon: None,
            })
        );
        let spaced = format!(
            " {} \n",
            key.to_ascii_uppercase()
                .as_bytes()
                .chunks(4)
                .map(|c| std::str::from_utf8(c).unwrap())
                .collect::<Vec<_>>()
                .join(" ")
        );
        assert_eq!(parse_pasted_key(&spaced), parse_pasted_key(&key));

        let dashed_secret = secret
            .as_bytes()
            .chunks(8)
            .map(|c| std::str::from_utf8(c).unwrap())
            .collect::<Vec<_>>()
            .join("-");
        assert_eq!(
            parse_pasted_key(&dashed_secret),
            Some(PastedKey::Channel {
                name: String::new(),
                secret_hex: secret.clone(),
            })
        );
        assert_eq!(
            parse_pasted_key(&format!("{key}{key}")),
            Some(PastedKey::PrivateKey {
                is_private_key: true,
            })
        );
        assert_eq!(parse_pasted_key(&key[..40]), None);
        assert_eq!(parse_pasted_key("Sokol"), None);

        // Contact & channel URIs (including channel/add and contact/add)
        assert_eq!(
            parse_pasted_key(&format!("meshcore://{key}?name=Omsk+Tower&type=2")),
            Some(PastedKey::Contact {
                public_key: key.clone(),
                name: Some("Omsk Tower".into()),
                kind: Some(2),
                lat: None,
                lon: None,
            })
        );
        assert_eq!(
            parse_pasted_key(&format!(
                "meshcore://contact/add?name=Hill%20top&public_key={key}&type=2"
            )),
            Some(PastedKey::Contact {
                public_key: key.clone(),
                name: Some("Hill top".into()),
                kind: Some(2),
                lat: None,
                lon: None,
            })
        );
        assert_eq!(
            parse_pasted_key(&format!(
                "meshcore://contact/add?name=Sokol&public_key={key}&type=9"
            )),
            Some(PastedKey::Contact {
                public_key: key.clone(),
                name: Some("Sokol".into()),
                kind: Some(1),
                lat: None,
                lon: None,
            })
        );
        assert_eq!(
            parse_pasted_key(&format!("meshcore://channel/add?name=Dacha&secret={secret}")),
            Some(PastedKey::Channel {
                name: "Dacha".into(),
                secret_hex: secret.clone(),
            })
        );
        assert_eq!(
            parse_pasted_key(&format!("meshcore://channel?name=Ops&secret={secret}")),
            Some(PastedKey::Channel {
                name: "Ops".into(),
                secret_hex: secret,
            })
        );
        assert_eq!(parse_pasted_key("meshcore://contact/add?name=Sokol"), None);

        // Raw advert packet card link (`meshcore://<advert-packet-hex>`)
        let mut payload = meshcore_protocol::bytes::ByteWriter::new();
        payload
            .bytes(&meshcore_protocol::bytes::from_hex(&key).unwrap())
            .u32(1_762_900_000)
            .zeros(64)
            .u8(0x93) // name(0x80) | lat/lon(0x10) | kind=3 (Room)
            .i32(55_751_244)
            .i32(37_618_423)
            .string("Club");
        let mut raw_pkt = meshcore_protocol::bytes::ByteWriter::new();
        raw_pkt.u8(0x11).u8(0).bytes(&payload.into_bytes());
        let card = format!(
            "meshcore://{}",
            meshcore_protocol::bytes::to_hex(&raw_pkt.into_bytes())
        );
        assert_eq!(
            parse_pasted_key(&card),
            Some(PastedKey::Contact {
                public_key: key,
                name: Some("Club".into()),
                kind: Some(3),
                lat: Some(55.751244),
                lon: Some(37.618423),
            })
        );
        assert_eq!(
            parse_pasted_key(&format!("meshcore://1100{}", "00".repeat(20))),
            None
        );

        // JSON shape check: PrivateKey exposes isPrivateKey: true, Contact includes lat/lon when present
        let priv_json = serde_json::to_string(&PastedKey::PrivateKey {
            is_private_key: true,
        })
        .unwrap();
        assert!(priv_json.contains("\"isPrivateKey\":true"), "{priv_json}");
    }

    #[test]
    fn decode_lookalikes_matches_web_as_cyrillic_suite() {
        assert_eq!(
            decode_lookalikes("3uмa блuзкo, нa nepeвaлe мuнyc дecяmь"),
            "Зима близко, на перевале минус десять"
        );
        let text = "Пробовал антенну на крыше, слышу три ретранслятора, четвёртый пропал после дождя. Завтра поставлю повыше";
        assert_eq!(
            decode_lookalikes(&pack_lookalikes(text, LookalikeLevel::Cursive)),
            text.replace('ё', "е")
        );
        assert_eq!(
            decode_lookalikes(&pack_lookalikes(
                "ВСЕМ ПРИВЕТ, ДРУЗЬЯ! ЗВЕЗДА и мы",
                LookalikeLevel::Cursive
            )),
            "ВСЕМ ПРИВЕТ, ДРУЗЬЯ! ЗВЕЗДА и мы"
        );
        // Latin-only twin words next to Cyrillic words
        assert_eq!(decode_lookalikes("чepeз mpu дня"), "через три дня");
        assert_eq!(decode_lookalikes("мы u no cemu"), "мы и по сети");
        assert_eq!(decode_lookalikes("mpu cemu"), "mpu cemu");
        assert_eq!(decode_lookalikes("Tesla, nRF и OK"), "Tesla, nRF и ОК");
        assert_eq!(decode_lookalikes("прошивка companion"), "прошивка companion");

        // Digit 3 -> З rules
        assert_eq!(decode_lookalikes("3дecь xoлoднo"), "Здесь холодно");
        assert_eq!(decode_lookalikes("Ждите, 3aвmpa"), "Ждите, Завтра");
        assert_eq!(
            decode_lookalikes("дo нeгo 3км, чepeз 3чaca"),
            "до него 3км, через 3часа"
        );
        assert_eq!(decode_lookalikes("3км дo нeгo"), "3км до него");
        assert_eq!(decode_lookalikes("ток 3A, a 3ГБ"), "ток 3A, а 3ГБ");
        assert_eq!(decode_lookalikes("3BE3ДA"), "ЗВЕЗДА");

        // Mentions, URLs, formulas stay untouched
        assert_eq!(
            decode_lookalikes("@[Kocтя] cмompu https://example.com/nomom"),
            "@[Kocтя] смотри https://example.com/nomom"
        );
        assert_eq!(
            decode_lookalikes("Энергия $$E=mc^2$$ и $$x_{1,2}$$"),
            "Энергия $$E=mc^2$$ и $$x_{1,2}$$"
        );

        // Real-world MeshCore messages
        assert_eq!(decode_lookalikes("peбуmнул"), "ребутнул");
        assert_eq!(decode_lookalikes("menepь будem вaфля )"), "теперь будет вафля )");
        assert_eq!(decode_lookalikes("ну u лaдушкu."), "ну и ладушки.");
        assert_eq!(
            decode_lookalikes("noшёл nopaбomaю кponaль.\nдa нaдo будem cкopo uз дoму выдвuгamьcя."),
            "пошёл поработаю кропаль.\nда надо будет скоро из дому выдвигаться."
        );
        assert_eq!(
            decode_lookalikes("@[SNK🔋] >noшёл nopaбomaю...\nMaвp cдeлaл дeлo, Maвp мoжeт уxoдить"),
            "@[SNK🔋] >пошёл поработаю...\nМавр сделал дело, Мавр может уходить"
        );
        // UTF-8 boundary safety when 'h'/'H'/'w'/'W' is followed by multi-byte Cyrillic!
        assert_eq!(decode_lookalikes("Hовый тест wпривет"), "Новый тест wпривет");
        assert_eq!(decode_lookalikes("Hннннн Hовый"), "Нннннн Новый");
        assert_eq!(decode_lookalikes("Wннн тест"), "Wннн тест");
    }

    #[test]
    fn parse_reply_head_handles_all_client_forms() {
        assert_eq!(
            parse_reply_head("@[Bob (bike)] >Поднял антенну...\nКакая высота?"),
            Some(ReplyHead {
                name: Some("Bob (bike)".into()),
                gap: " ".into(),
                quote: Some("Поднял антенну...".into()),
                body: "Какая высота?".into(),
            })
        );
        assert_eq!(
            parse_reply_head("@[Bob]\n>Поднял ант..\nКакая высота?"),
            Some(ReplyHead {
                name: Some("Bob".into()),
                gap: "\n".into(),
                quote: Some("Поднял ант..".into()),
                body: "Какая высота?".into(),
            })
        );
        assert_eq!(
            parse_reply_head("@[Bob]: ok"),
            Some(ReplyHead {
                name: Some("Bob".into()),
                gap: ": ".into(),
                quote: None,
                body: "ok".into(),
            })
        );
        assert_eq!(
            parse_reply_head(">цитата\nответ"),
            Some(ReplyHead {
                name: None,
                gap: String::new(),
                quote: Some("цитата".into()),
                body: "ответ".into(),
            })
        );
        assert_eq!(parse_reply_head("Привет @[Bob]"), None);
        assert_eq!(parse_reply_head("@[Bob]"), None);
    }
}
