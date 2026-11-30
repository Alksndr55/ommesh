//! Rich inline text formatting shared across Web (WASM), Android/iOS (UniFFI), and Desktop.
//!
//! Matches `apps/web/src/lib/textFormat.ts` 1-to-1:
//! `**bold**`, `__italic__`, `~~struck~~`, `` `mono` ``, `||hidden||`, ```` ```block``` ````,
//! and `$$formula$$`.
//!
//! Only doubled markers count. A pair needs text right inside it, no space on either inner edge,
//! and its partner; a block and a formula may start and end with spaces. Mentions, places and web
//! addresses come first: a marker inside one is part of it. Nothing is formatted inside mono text,
//! a block or a formula, and `$$$` is no marker.

use serde::{Deserialize, Serialize};

/// What a hidden stretch reads as where it cannot be opened: a chat's row, a notice, a quote.
pub const HIDDEN: &str = "▒▒▒";

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum RichFormatKind {
    Bold,
    Italic,
    Strike,
    Code,
    Block,
    Spoiler,
    Math,
}

impl RichFormatKind {
    fn is_literal(self) -> bool {
        matches!(self, Self::Code | Self::Block | Self::Math)
    }

    fn is_loose(self) -> bool {
        matches!(self, Self::Block | Self::Math)
    }
}

/// Tree node returned by [`parse_format`], matching TS `FormatNode` JSON shape directly.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum FormatNode {
    Text { text: String },
    Bold { children: Vec<FormatNode> },
    Italic { children: Vec<FormatNode> },
    Strike { children: Vec<FormatNode> },
    Code { children: Vec<FormatNode> },
    Block { children: Vec<FormatNode> },
    Spoiler { children: Vec<FormatNode> },
    Math { children: Vec<FormatNode> },
}

impl FormatNode {
    fn styled(kind: RichFormatKind, children: Vec<FormatNode>) -> Self {
        match kind {
            RichFormatKind::Bold => Self::Bold { children },
            RichFormatKind::Italic => Self::Italic { children },
            RichFormatKind::Strike => Self::Strike { children },
            RichFormatKind::Code => Self::Code { children },
            RichFormatKind::Block => Self::Block { children },
            RichFormatKind::Spoiler => Self::Spoiler { children },
            RichFormatKind::Math => Self::Math { children },
        }
    }
}

/// A stretch of typed text as the layer under the field marks it: a marker, or text and what marks it.
/// Offsets `start` and `end` are UTF-16 code units (native to JS and Kotlin/JVM `String`).
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FormatRun {
    pub start: usize,
    pub end: usize,
    pub marker: bool,
    pub kinds: Vec<RichFormatKind>,
}

/// What the composer's menu and keys put round a selection; `Code` becomes a block over several lines.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum FormatChoice {
    Bold,
    Italic,
    Strike,
    Code,
    Spoiler,
}

impl FormatChoice {
    fn inline_mark(self) -> &'static str {
        match self {
            Self::Bold => "**",
            Self::Italic => "__",
            Self::Strike => "~~",
            Self::Code => "`",
            Self::Spoiler => "||",
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ToggleFormatResult {
    pub text: String,
    pub start: usize,
    pub end: usize,
}

/// The markers, longest first where one starts another: a block's ``` before mono's `.
const MARKS: [(&str, RichFormatKind); 7] = [
    ("```", RichFormatKind::Block),
    ("`", RichFormatKind::Code),
    ("**", RichFormatKind::Bold),
    ("__", RichFormatKind::Italic),
    ("~~", RichFormatKind::Strike),
    ("||", RichFormatKind::Spoiler),
    ("$$", RichFormatKind::Math),
];

/// Where a pair of markers stands in char indices: the opening one at `start`, the text between `inner` and `close`.
struct Span {
    start: usize,
    inner: usize,
    close: usize,
    end: usize,
    kind: RichFormatKind,
}

fn has_any_mark(text: &str) -> bool {
    ["**", "__", "~~", "||", "`", "$$"]
        .iter()
        .any(|m| text.contains(m))
}

/// The text as runs of plain text and of formatting, the markers left out. Plain text gives one text node.
pub fn parse_format(text: &str) -> Vec<FormatNode> {
    if !has_any_mark(text) {
        return vec![FormatNode::Text {
            text: text.to_string(),
        }];
    }
    let chars: Vec<char> = text.chars().collect();
    let guarded = protected_ranges(&chars);
    parse_range(&chars, 0, chars.len(), &guarded)
}

fn parse_range(t: &[char], from: usize, to: usize, guarded: &[(usize, usize)]) -> Vec<FormatNode> {
    let mut out = Vec::new();
    let mut at = from;
    while at < to {
        let Some(span) = first_span(t, at, to, guarded) else {
            out.push(FormatNode::Text {
                text: t[at..to].iter().collect(),
            });
            break;
        };
        if span.start > at {
            out.push(FormatNode::Text {
                text: t[at..span.start].iter().collect(),
            });
        }
        let children = if span.kind.is_literal() {
            vec![FormatNode::Text {
                text: t[span.inner..span.close].iter().collect(),
            }]
        } else {
            parse_range(t, span.inner, span.close, guarded)
        };
        out.push(FormatNode::styled(span.kind, children));
        at = span.end;
    }
    out
}

/// The text without its markers, a hidden stretch as `▒▒▒`: for the chat list, a notice and a reply's quote.
pub fn plain_text(text: &str) -> String {
    if !has_any_mark(text) {
        return text.to_string();
    }
    let chars: Vec<char> = text.chars().collect();
    let guarded = protected_ranges(&chars);
    plain_range(&chars, 0, chars.len(), &guarded)
}

fn plain_range(t: &[char], from: usize, to: usize, guarded: &[(usize, usize)]) -> String {
    let mut out = String::new();
    let mut at = from;
    while at < to {
        let Some(span) = first_span(t, at, to, guarded) else {
            out.extend(&t[at..to]);
            break;
        };
        out.extend(&t[at..span.start]);
        match span.kind {
            RichFormatKind::Spoiler => out.push_str(HIDDEN),
            RichFormatKind::Code => out.extend(&t[span.inner..span.close]),
            RichFormatKind::Math => {
                let inner: String = t[span.inner..span.close].iter().collect();
                out.push_str(inner.trim());
            }
            RichFormatKind::Block => {
                let inner: String = t[span.inner..span.close].iter().collect();
                let inner = inner.strip_prefix('\n').unwrap_or(&inner);
                out.push_str(inner.strip_suffix('\n').unwrap_or(inner));
            }
            _ => out.push_str(&plain_range(t, span.inner, span.close, guarded)),
        }
        at = span.end;
    }
    out
}

/// The typed text cut into runs of markers and of text with the formatting each is under, end to end.
/// `start` and `end` are UTF-16 code unit indices (matching JS `String` and Kotlin `String`).
pub fn format_runs_utf16(text: &str) -> Vec<FormatRun> {
    let mut out = Vec::new();
    if text.is_empty() {
        return out;
    }
    let utf16_len: usize = text.chars().map(char::len_utf16).sum();
    if !has_any_mark(text) {
        out.push(FormatRun {
            start: 0,
            end: utf16_len,
            marker: false,
            kinds: Vec::new(),
        });
        return out;
    }
    let chars: Vec<char> = text.chars().collect();
    let mut u16_off = Vec::with_capacity(chars.len() + 1);
    let mut acc = 0usize;
    u16_off.push(0);
    for &c in &chars {
        acc += c.len_utf16();
        u16_off.push(acc);
    }
    let guarded = protected_ranges(&chars);
    walk_runs(&chars, &u16_off, 0, chars.len(), &guarded, &[], &mut out);
    out
}

fn push_run(
    out: &mut Vec<FormatRun>,
    u16_off: &[usize],
    start: usize,
    end: usize,
    marker: bool,
    ks: &[RichFormatKind],
) {
    if end > start {
        out.push(FormatRun {
            start: u16_off[start],
            end: u16_off[end],
            marker,
            kinds: ks.to_vec(),
        });
    }
}

fn walk_runs(
    t: &[char],
    u16_off: &[usize],
    from: usize,
    to: usize,
    guarded: &[(usize, usize)],
    kinds: &[RichFormatKind],
    out: &mut Vec<FormatRun>,
) {
    let mut at = from;
    while at < to {
        let Some(span) = first_span(t, at, to, guarded) else {
            push_run(out, u16_off, at, to, false, kinds);
            return;
        };
        push_run(out, u16_off, at, span.start, false, kinds);
        let mut inside = kinds.to_vec();
        inside.push(span.kind);
        push_run(out, u16_off, span.start, span.inner, true, kinds);
        if span.kind.is_literal() {
            push_run(out, u16_off, span.inner, span.close, false, &inside);
        } else {
            walk_runs(t, u16_off, span.inner, span.close, guarded, &inside, out);
        }
        push_run(out, u16_off, span.close, span.end, true, kinds);
        at = span.end;
    }
}

/// Converts a UTF-16 code-unit index in `text` to a valid UTF-8 byte index, clamping to `text.len()`.
pub(crate) fn utf16_to_byte(text: &str, u16_idx: usize) -> usize {
    let mut u16_acc = 0usize;
    for (byte_idx, ch) in text.char_indices() {
        if u16_acc >= u16_idx {
            return byte_idx;
        }
        u16_acc += ch.len_utf16();
    }
    text.len()
}

pub(crate) fn byte_to_utf16(text: &str, byte_idx: usize) -> usize {
    let end = byte_idx.min(text.len());
    text[..end].chars().map(char::len_utf16).sum()
}

/// Wraps or unwraps the UTF-16 selection `[start, end)` with `choice`'s markers.
/// Returns `None` when nothing but whitespace is selected (or selection is empty).
pub fn toggle_format_utf16(
    text: &str,
    start: usize,
    end: usize,
    choice: FormatChoice,
) -> Option<ToggleFormatResult> {
    if start >= end {
        return None;
    }
    let start_b = utf16_to_byte(text, start);
    let end_b = utf16_to_byte(text, end);
    if start_b >= end_b {
        return None;
    }
    let start_u16 = byte_to_utf16(text, start_b);
    let end_u16 = byte_to_utf16(text, end_b);

    let before = &text[..start_b];
    let picked = &text[start_b..end_b];
    let after = &text[end_b..];

    let mark = match choice {
        FormatChoice::Code if picked.contains('\n') => "```",
        _ => choice.inline_mark(),
    };
    let n = mark.len(); // ASCII markers: byte len == utf-16 len

    if before.ends_with(mark) && after.starts_with(mark) {
        let mut out = String::with_capacity(text.len() - 2 * n);
        out.push_str(&before[..before.len() - n]);
        out.push_str(picked);
        out.push_str(&after[n..]);
        return Some(ToggleFormatResult {
            text: out,
            start: start_u16 - n,
            end: end_u16 - n,
        });
    }

    if picked.len() > 2 * n && picked.starts_with(mark) && picked.ends_with(mark) {
        let mut out = String::with_capacity(text.len() - 2 * n);
        out.push_str(before);
        out.push_str(&picked[n..picked.len() - n]);
        out.push_str(after);
        return Some(ToggleFormatResult {
            text: out,
            start: start_u16,
            end: end_u16 - 2 * n,
        });
    }

    let lead_b = picked
        .char_indices()
        .find(|(_, c)| !c.is_whitespace())
        .map(|(i, _)| i)
        .unwrap_or(picked.len());
    if lead_b >= picked.len() {
        return None;
    }
    let trail_start_b = picked
        .char_indices()
        .rev()
        .find(|(_, c)| !c.is_whitespace())
        .map(|(i, c)| i + c.len_utf8())
        .unwrap_or(lead_b);
    let core = &picked[lead_b..trail_start_b];
    if core.is_empty() {
        return None;
    }

    let open = if mark == "```" { "```\n" } else { mark };
    let close = if mark == "```" { "\n```" } else { mark };
    let lead_str = &picked[..lead_b];
    let trail_str = &picked[trail_start_b..];

    let lead_u16: usize = lead_str.chars().map(char::len_utf16).sum();
    let core_u16: usize = core.chars().map(char::len_utf16).sum();
    let open_u16 = open.len(); // ASCII

    let mut out = String::with_capacity(text.len() + open.len() + close.len());
    out.push_str(before);
    out.push_str(lead_str);
    out.push_str(open);
    out.push_str(core);
    out.push_str(close);
    out.push_str(trail_str);
    out.push_str(after);

    let from = start_u16 + lead_u16 + open_u16;
    Some(ToggleFormatResult {
        text: out,
        start: from,
        end: from + core_u16,
    })
}

/// Whether the UTF-16 selection `[start, end)` is immediately wrapped by `choice`'s markers.
pub fn format_around_utf16(text: &str, start: usize, end: usize, choice: FormatChoice) -> bool {
    if start >= end {
        return false;
    }
    let start_b = utf16_to_byte(text, start);
    let end_b = utf16_to_byte(text, end);
    if start_b >= end_b {
        return false;
    }
    let before = &text[..start_b];
    let after = &text[end_b..];
    match choice {
        FormatChoice::Code => {
            (before.ends_with('`') && after.starts_with('`'))
                || (before.ends_with("```") && after.starts_with("```"))
        }
        other => {
            let mark = other.inline_mark();
            before.ends_with(mark) && after.starts_with(mark)
        }
    }
}

fn find(t: &[char], mark: &[char], from: usize) -> Option<usize> {
    let last = t.len().checked_sub(mark.len())?;
    (from..=last).find(|&i| t[i..i + mark.len()] == *mark)
}

fn is_space(ch: Option<&char>) -> bool {
    ch.is_none_or(|c| c.is_whitespace())
}

/// The pair that opens first in `t` between `from` and `to`.
fn first_span(t: &[char], from: usize, to: usize, guarded: &[(usize, usize)]) -> Option<Span> {
    let clear = |at: usize, n: usize| !guarded.iter().any(|&(a, b)| a < at + n && at < b);
    let in_run = |kind: RichFormatKind, i: usize, n: usize| {
        let around =
            |ch: char| i.checked_sub(1).map(|k| t[k]) == Some(ch) || t.get(i + n) == Some(&ch);
        (kind == RichFormatKind::Code && around('`'))
            || (kind == RichFormatKind::Math && around('$'))
    };
    let mut best: Option<Span> = None;
    for (mark, kind) in MARKS {
        let mark: Vec<char> = mark.chars().collect();
        let n = mark.len();
        let mut next = find(t, &mark, from);
        while let Some(i) = next {
            if i + n > to || best.as_ref().is_some_and(|b| i >= b.start) {
                break;
            }
            next = find(t, &mark, i + 1);
            if in_run(kind, i, n) || !clear(i, n) {
                continue;
            }
            let inner = i + n;
            if !kind.is_loose() && is_space(t.get(inner)) {
                continue;
            }
            let mut close = None;
            let mut after = find(t, &mark, inner + 1);
            while let Some(j) = after {
                if j + n > to {
                    break;
                }
                after = find(t, &mark, j + 1);
                if in_run(kind, j, n) || !clear(j, n) {
                    continue;
                }
                if !kind.is_loose() && is_space(t.get(j - 1)) {
                    continue;
                }
                close = Some(j);
                break;
            }
            let Some(close) = close else { continue };
            if kind == RichFormatKind::Code && t[inner..close].contains(&'\n') {
                continue;
            }
            if kind.is_loose() && t[inner..close].iter().all(|c| c.is_whitespace()) {
                continue;
            }
            best = Some(Span {
                start: i,
                inner,
                close,
                end: close + n,
                kind,
            });
            break;
        }
    }
    best
}

/// The stretches no marker may fall into: mentions (`@[name]`), places (`geo:`, `m:`, `[WAY]`,
/// `[LOC]`) and web addresses, found from the left as the page's one pattern finds them.
fn protected_ranges(t: &[char]) -> Vec<(usize, usize)> {
    let mut out = Vec::new();
    let mut i = 0;
    while i < t.len() {
        if let Some(end) = mention(t, i).or_else(|| place(t, i)) {
            out.push((i, end));
            i = end;
        } else if let Some(end) = link(t, i) {
            out.push((i, i + bare_link(&t[i..end])));
            i = end;
        } else {
            i += 1;
        }
    }
    out
}

fn word_at(t: &[char], at: usize, word: &str) -> bool {
    let mut k = at;
    for w in word.chars() {
        match t.get(k) {
            Some(c) if c.eq_ignore_ascii_case(&w) => k += 1,
            _ => return false,
        }
    }
    true
}

fn mention(t: &[char], at: usize) -> Option<usize> {
    if !word_at(t, at, "@[") {
        return None;
    }
    let name = at + 2;
    let stop = (name..t.len()).find(|&k| t[k] == ']' || t[k] == '\n')?;
    (t[stop] == ']' && (1..=32).contains(&(stop - name))).then_some(stop + 1)
}

fn number(t: &[char], at: usize) -> Option<usize> {
    let mut k = at + usize::from(t.get(at) == Some(&'-'));
    let digits = t[k.min(t.len())..]
        .iter()
        .take(3)
        .take_while(|c| c.is_ascii_digit())
        .count();
    if digits == 0 {
        return None;
    }
    k += digits;
    if t.get(k) == Some(&'.') && t.get(k + 1).is_some_and(char::is_ascii_digit) {
        k += 1;
        while t.get(k).is_some_and(char::is_ascii_digit) {
            k += 1;
        }
    }
    Some(k)
}

fn pair(t: &[char], at: usize) -> Option<usize> {
    let k = number(t, at)?;
    (t.get(k) == Some(&',')).then_some(())?;
    number(t, k + 1)
}

fn whole(t: &[char], at: usize) -> bool {
    let next = t.get(at);
    !(next.is_some_and(char::is_ascii_digit)
        || next == Some(&'…')
        || (next == Some(&'.')
            && t.get(at + 1)
                .is_some_and(|c| c.is_ascii_digit() || *c == '.')))
}

fn place(t: &[char], at: usize) -> Option<usize> {
    if word_at(t, at, "geo:") {
        let mut k = pair(t, at + 4)?;
        if !whole(t, k) {
            return None;
        }
        while t.get(k) == Some(&';') {
            let key = t[k + 1..]
                .iter()
                .take_while(|c| c.is_ascii_alphabetic() || **c == '-')
                .count();
            if key == 0 || t.get(k + 1 + key) != Some(&'=') {
                break;
            }
            k += 2 + key;
            while t.get(k).is_some_and(|c| *c != ';' && !c.is_whitespace()) {
                k += 1;
            }
        }
        return Some(k);
    }
    let word = |c: &char| c.is_ascii_alphanumeric() || *c == '_';
    if word_at(t, at, "m:") && !at.checked_sub(1).is_some_and(|k| word(&t[k])) {
        let k = pair(t, at + 2)?;
        (t.get(k) == Some(&'|')).then_some(())?;
        let stop = (k + 1..t.len()).find(|&j| t[j] == '|' || t[j] == '\n')?;
        (t[stop] == '|').then_some(())?;
        let kind = t[stop + 1..]
            .iter()
            .take_while(|c| c.is_ascii_alphabetic())
            .count();
        return (kind > 0).then_some(stop + 1 + kind);
    }
    if word_at(t, at, "[WAY]") || word_at(t, at, "[LOC]") {
        let k = pair(t, at + 5)?;
        return whole(t, k).then_some(k);
    }
    None
}

fn link(t: &[char], at: usize) -> Option<usize> {
    let start = ["https://", "http://", "www."]
        .iter()
        .find(|w| word_at(t, at, w))?
        .chars()
        .count();
    let rest = t[at + start..]
        .iter()
        .take_while(|c| !c.is_whitespace() && !"<>\"«»".contains(**c))
        .count();
    (rest > 0).then_some(at + start + rest)
}

fn bare_link(matched: &[char]) -> usize {
    let mut text = matched.len();
    loop {
        let mut next = link_text(&matched[..text]).unwrap_or(text);
        while let Some(mark) = ["**", "__", "~~", "||", "`"]
            .iter()
            .find(|m| ends_with(&matched[..next], m))
        {
            next -= mark.len();
        }
        if next == text {
            return text;
        }
        text = next;
    }
}

fn ends_with(t: &[char], mark: &str) -> bool {
    let n = mark.len();
    t.len() >= n && t[t.len() - n..].iter().copied().eq(mark.chars())
}

fn link_text(t: &[char]) -> Option<usize> {
    let mut len = t.len();
    while let Some(&last) = t[..len].last() {
        let open = match last {
            ')' => Some('('),
            ']' => Some('['),
            '}' => Some('{'),
            _ => None,
        };
        let count = |ch: char| t[..len].iter().filter(|&&c| c == ch).count();
        if ".,;:!?'…".contains(last) || open.is_some_and(|o| count(o) < count(last)) {
            len -= 1;
        } else {
            break;
        }
    }
    let shown: String = t[..len].iter().collect();
    let scheme = (shown.starts_with('H') || shown.starts_with('h'))
        && (shown[1..].starts_with("ttp://") || shown[1..].starts_with("ttps://"));
    let least = if scheme {
        shown.find("//").unwrap_or(0) + 2
    } else {
        4
    };
    (len > least).then_some(len)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn shape(nodes: &[FormatNode]) -> String {
        nodes
            .iter()
            .map(|n| match n {
                FormatNode::Text { text } => text.clone(),
                FormatNode::Bold { children } => format!("bold({})", shape(children)),
                FormatNode::Italic { children } => format!("italic({})", shape(children)),
                FormatNode::Strike { children } => format!("strike({})", shape(children)),
                FormatNode::Code { children } => format!("code({})", shape(children)),
                FormatNode::Block { children } => format!("block({})", shape(children)),
                FormatNode::Spoiler { children } => format!("spoiler({})", shape(children)),
                FormatNode::Math { children } => format!("math({})", shape(children)),
            })
            .collect()
    }

    #[test]
    fn parses_nested_and_literal_blocks() {
        assert_eq!(shape(&parse_format("**жирный __и курсив__**")), "bold(жирный italic(и курсив))");
        assert_eq!(shape(&parse_format("`**как есть**`")), "code(**как есть**)");
        assert_eq!(shape(&parse_format("Энергия $$E=mc^2$$, ясно")), "Энергия math(E=mc^2), ясно");
        assert_eq!(shape(&parse_format("**$$x$$**")), "bold(math(x))");
        assert_eq!(shape(&parse_format("и **https://meshcore.io**, пароль")), "и bold(https://meshcore.io), пароль");
    }

    #[test]
    fn plain_text_hides_spoilers_and_preserves_math_and_links() {
        assert_eq!(plain_text("Пароль: ||сосна42||"), "Пароль: ▒▒▒");
        assert_eq!(plain_text("Так:\n```\nset tx 22\n```"), "Так:\nset tx 22");
        assert_eq!(plain_text("Энергия $$ E=mc^2 $$"), "Энергия E=mc^2");
        assert_eq!(plain_text("m:55.75,37.61||WAY и ||тайна||"), "m:55.75,37.61||WAY и ▒▒▒");
    }

    #[test]
    fn format_runs_and_toggle_utf16_match_web() {
        let text = "x **b `c`**";
        let runs = format_runs_utf16(text);
        let joined: String = runs
            .iter()
            .map(|r| {
                let s = utf16_to_byte(text, r.start);
                let e = utf16_to_byte(text, r.end);
                &text[s..e]
            })
            .collect();
        assert_eq!(joined, text);
        assert_eq!(runs.len(), 7);
        assert_eq!(runs[4].kinds, vec![RichFormatKind::Bold, RichFormatKind::Code]);

        let sample = "Встречаемся у вышки в 18:00";
        let start = byte_to_utf16(sample, sample.find("в 18").unwrap());
        let len_u16 = byte_to_utf16(sample, sample.len());
        let on = toggle_format_utf16(sample, start, len_u16, FormatChoice::Bold).unwrap();
        assert_eq!(on.text, "Встречаемся у вышки **в 18:00**");
        assert!(format_around_utf16(&on.text, on.start, on.end, FormatChoice::Bold));
        let off = toggle_format_utf16(&on.text, on.start, on.end, FormatChoice::Bold).unwrap();
        assert_eq!(off.text, sample);
        assert_eq!(off.start, start);
        assert_eq!(off.end, len_u16);

        let block = toggle_format_utf16("set tx 22\nset af 2", 0, 18, FormatChoice::Code).unwrap();
        assert_eq!(block.text, "```\nset tx 22\nset af 2\n```");
        assert_eq!((block.start, block.end), (4, 22));
    }
}
