//! Routing UI state models and pure map overlay geometry computation.
//!
//! Computes coloured/dashed legs, hop numbers, draggable HOP/GAP handles, discovery pulse,
//! distance rings, and off-map tail labels so native UI shells only render the resulting
//! [`MapOverlay`].

use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashSet};

use super::codec::{
    contact_route, format_distance_ru, has_valid_position, name_of_hash, neighbour_rows,
    newest_way, passes_neighbour_filter, relay_of, same_relays, snr_quality, MeasuredLeg,
    NeighbourFilter, NeighbourInfo, NeighbourSort, PingWay, RoutingContact, SignalQuality,
};

// ---- Shared Routing State DTOs (produced by meshcore-session, consumed by UI) ----

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "camelCase")]
pub enum MeshRoutingTool {
    Route {
        key: String,
        #[serde(default)]
        draft: Option<Vec<String>>,
    },
    Span {
        from: String,
        #[serde(default)]
        to: Option<String>,
    },
    Neighbours {
        key: String,
        #[serde(default)]
        link: Option<String>,
        #[serde(default)]
        filter: NeighbourFilter,
    },
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PingRun {
    pub ok: bool,
    pub rtt_ms: Option<i64>,
    pub legs: Vec<MeasuredLeg>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RouteBefore {
    pub relays: Option<Vec<String>>,
    pub since: Option<i64>,
    pub by_hand: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SearchState {
    pub total: usize,
    #[serde(default)]
    pub tries: Vec<bool>,
    #[serde(default)]
    pub tried: Vec<Vec<String>>,
    #[serde(default)]
    pub trying: Option<Vec<String>>,
    #[serde(default)]
    pub back: Option<Vec<String>>,
    #[serde(default)]
    pub found: bool,
    #[serde(default)]
    pub before: Option<RouteBefore>,
    #[serde(default)]
    pub done: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum PingStage {
    Rounds,
    Locate,
    Search,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum QuickPingWhy {
    NoWay,
    NothingBetween,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PingBroken {
    pub chain: Vec<String>,
    pub at: usize,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PingState {
    pub key: String,
    #[serde(default)]
    pub chain: Vec<String>,
    #[serde(default)]
    pub target_in_chain: bool,
    #[serde(default)]
    pub via: Option<Vec<String>>,
    #[serde(default = "default_minus_one")]
    pub from: i32,
    #[serde(default)]
    pub runs: Vec<PingRun>,
    #[serde(default)]
    pub running: bool,
    #[serde(default)]
    pub stage: Option<PingStage>,
    #[serde(default)]
    pub broken: Option<PingBroken>,
    #[serde(default)]
    pub search: Option<SearchState>,
    #[serde(default)]
    pub error: Option<String>,
    pub at: i64,
    #[serde(default)]
    pub quick: bool,
    #[serde(default)]
    pub why: Option<QuickPingWhy>,
}

fn default_minus_one() -> i32 {
    -1
}

impl PingState {
    pub fn measured_legs(&self) -> &[MeasuredLeg] {
        self.runs
            .iter()
            .rev()
            .find(|r| r.ok)
            .map(|r| r.legs.as_slice())
            .unwrap_or(&[])
    }

    pub fn weakest_leg(&self) -> Option<(usize, f64)> {
        let mut worst: Option<(usize, f64)> = None;
        for (idx, leg) in self.measured_legs().iter().enumerate() {
            if (idx as i32) <= self.from {
                continue;
            }
            let snr = leg.worse_snr();
            if worst.map(|(_, w)| snr < w).unwrap_or(true) {
                worst = Some((idx, snr));
            }
        }
        worst
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscoveryState {
    pub key: String,
    #[serde(default)]
    pub running: bool,
    pub at: i64,
    #[serde(default)]
    pub out_relays: Vec<String>,
    #[serde(default)]
    pub back_relays: Vec<String>,
    #[serde(default)]
    pub changed: bool,
    #[serde(default)]
    pub kept: bool,
    #[serde(default)]
    pub before: Option<RouteBefore>,
    #[serde(default)]
    pub silent: bool,
    #[serde(default)]
    pub waited_s: u32,
    #[serde(default)]
    pub took_ms: Option<i64>,
    #[serde(default)]
    pub error: Option<String>,
    #[serde(default)]
    pub found: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MessagePingState {
    pub key: String,
    pub at: i64,
    #[serde(default)]
    pub running: bool,
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub ms: Option<i64>,
    #[serde(default)]
    pub error: Option<String>,
    #[serde(default)]
    pub try_no: u32,
    #[serde(default)]
    pub tries: u32,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NeighbourFetchState {
    pub key: String,
    #[serde(default)]
    pub running: bool,
    #[serde(default)]
    pub silent: bool,
    #[serde(default)]
    pub error: Option<String>,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RoutingUiSnapshot {
    #[serde(default)]
    pub pings: BTreeMap<String, PingState>,
    #[serde(default)]
    pub discoveries: BTreeMap<String, DiscoveryState>,
    #[serde(default)]
    pub message_pings: BTreeMap<String, MessagePingState>,
    #[serde(default)]
    pub ways: BTreeMap<String, PingWay>,
    #[serde(default)]
    pub neighbour_fetches: BTreeMap<String, NeighbourFetchState>,
    #[serde(default)]
    pub neighbour_sort: NeighbourSort,
    #[serde(default)]
    pub active_tool: Option<MeshRoutingTool>,
    #[serde(default)]
    pub has_previous_tool: bool,
}

pub fn span_key(from: &str, to: &str) -> String {
    format!("span:{}:{}", from.to_ascii_lowercase(), to.to_ascii_lowercase())
}

pub fn direct_key(key: &str) -> String {
    format!("direct:{}", key.to_ascii_lowercase())
}

pub fn span_ends(key: &str) -> Option<(String, String)> {
    let rest = key.strip_prefix("span:")?;
    let (a, b) = rest.split_once(':')?;
    if b.contains(':') {
        return None;
    }
    Some((a.to_string(), b.to_string()))
}

pub fn direct_of(key: &str) -> Option<&str> {
    key.strip_prefix("direct:")
}

// ---- Map Overlay Model ----

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LosEnd {
    pub name: String,
    pub lat: f64,
    pub lon: f64,
    pub key: String,
    pub default_height_m: f64,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum LineTone {
    Good,
    Fair,
    Weak,
    Fail,
    Flight,
    Plain,
    Unknown,
    Dest,
    Look,
    Found,
    Back,
    Was,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum LineMark {
    #[default]
    None,
    Stale,
    Dim,
    On,
    StaleDim,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OverlayLine {
    pub from: LosEnd,
    pub to: LosEnd,
    pub tone: LineTone,
    pub tappable: bool,
    #[serde(default)]
    pub label: Option<String>,
    #[serde(default)]
    pub note: Option<String>,
    #[serde(default)]
    pub mark: LineMark,
    #[serde(default)]
    pub measured: Option<MeasuredLeg>,
    #[serde(default)]
    pub neighbour_key: Option<String>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum HandleKind {
    Hop,
    Gap,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MapHandle {
    pub kind: HandleKind,
    pub index: usize,
    pub lat: f64,
    pub lon: f64,
    #[serde(default)]
    pub from: Option<LosEnd>,
    #[serde(default)]
    pub to: Option<LosEnd>,
    #[serde(default)]
    pub key: Option<String>,
    #[serde(default)]
    pub relays: Vec<String>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MapRing {
    pub lat: f64,
    pub lon: f64,
    pub km: f64,
    pub label: String,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MapTail {
    pub lat: f64,
    pub lon: f64,
    pub text: String,
}

#[derive(Clone, Copy, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LatLon {
    pub lat: f64,
    pub lon: f64,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MapOverlay {
    #[serde(default)]
    pub lines: Vec<OverlayLine>,
    #[serde(default)]
    pub numbers: BTreeMap<String, usize>,
    #[serde(default)]
    pub handles: Vec<MapHandle>,
    #[serde(default)]
    pub pulse: Option<LatLon>,
    #[serde(default)]
    pub rings: Vec<MapRing>,
    #[serde(default)]
    pub tail: Option<MapTail>,
}

#[derive(Clone, Debug)]
pub struct SelfEndInfo {
    pub name: String,
    pub lat: f64,
    pub lon: f64,
}

pub fn self_los_end(self_info: Option<&SelfEndInfo>, ru: bool) -> Option<LosEnd> {
    let s = self_info?;
    if !has_valid_position(s.lat, s.lon) {
        return None;
    }
    let name = if s.name.trim().is_empty() {
        if ru { "Вы" } else { "You" }.to_string()
    } else {
        s.name.clone()
    };
    Some(LosEnd {
        name,
        lat: s.lat,
        lon: s.lon,
        key: "self".to_string(),
        default_height_m: 1.5,
    })
}

pub fn contact_los_end(c: &RoutingContact) -> Option<LosEnd> {
    if !has_valid_position(c.lat, c.lon) {
        return None;
    }
    let h = if c.node_type == 2 || c.node_type == 3 {
        10.0
    } else {
        1.5
    };
    let name = if c.name.trim().is_empty() {
        c.public_key.chars().take(8).collect()
    } else {
        c.name.clone()
    };
    Some(LosEnd {
        name,
        lat: c.lat,
        lon: c.lon,
        key: c.public_key.to_ascii_lowercase(),
        default_height_m: h,
    })
}

pub fn quality_to_tone(q: SignalQuality) -> LineTone {
    match q {
        SignalQuality::Good => LineTone::Good,
        SignalQuality::Fair => LineTone::Fair,
        SignalQuality::Weak => LineTone::Weak,
    }
}

pub fn shown_relays(contact: &RoutingContact, ping: Option<&PingState>) -> Option<Vec<String>> {
    if let Some(p) = ping {
        let search_failed = p.search.as_ref().map(|s| !s.found).unwrap_or(false);
        if !p.chain.is_empty() && p.via.is_none() && !search_failed {
            return Some(if p.target_in_chain {
                p.chain[..p.chain.len().saturating_sub(1)].to_vec()
            } else {
                p.chain.clone()
            });
        }
    }
    contact_route(contact.out_path_len, &contact.out_path)
}

fn hop_display_name(hop: &str, contacts: &[RoutingContact], end_key: &str) -> String {
    if let Some(direct) = contacts
        .iter()
        .find(|c| c.public_key.eq_ignore_ascii_case(hop))
    {
        return if direct.name.trim().is_empty() {
            direct.public_key.chars().take(8).collect()
        } else {
            direct.name.clone()
        };
    }
    name_of_hash(hop, contacts, Some(end_key)).unwrap_or_else(|| hop.to_string())
}

fn end_of_hash(
    hash: &str,
    contacts: &[RoutingContact],
    exclude_key: Option<&str>,
) -> Option<LosEnd> {
    let r = relay_of(hash, contacts, exclude_key)?;
    contact_los_end(r)
}

fn along_ends(
    from: Option<LosEnd>,
    relays: &[String],
    to: Option<LosEnd>,
    contacts: &[RoutingContact],
    exclude_key: Option<&str>,
) -> Vec<Option<LosEnd>> {
    let mut out = Vec::with_capacity(relays.len() + 2);
    out.push(from);
    for h in relays {
        out.push(end_of_hash(h, contacts, exclude_key));
    }
    out.push(to);
    out
}

fn tone_severity(t: LineTone) -> usize {
    match t {
        LineTone::Fail => 0,
        LineTone::Weak => 1,
        LineTone::Fair => 2,
        LineTone::Good => 3,
        LineTone::Flight => 4,
        LineTone::Dest => 5,
        LineTone::Unknown => 6,
        LineTone::Plain => 7,
        _ => usize::MAX,
    }
}

fn worse_tone(a: LineTone, b: LineTone) -> LineTone {
    if tone_severity(a) <= tone_severity(b) {
        a
    } else {
        b
    }
}

#[allow(clippy::too_many_arguments)]
fn chain_overlay<FT, FM, FL>(
    nodes: &[Option<LosEnd>],
    relays: &[String],
    tone_of: FT,
    measured_of: FM,
    label_of: FL,
    include_handles: bool,
    names: Option<&[String]>,
    ru: bool,
) -> MapOverlay
where
    FT: Fn(usize) -> LineTone,
    FM: Fn(usize) -> Option<MeasuredLeg>,
    FL: Fn(&LosEnd, &LosEnd) -> Option<String>,
{
    let mut lines = Vec::new();
    let mut gaps = Vec::new();
    let mut from = nodes.first().cloned().flatten();
    let mut first = 0usize;

    for (i, slot) in nodes.iter().enumerate().skip(1) {
        let Some(to) = slot.as_ref() else {
            continue;
        };
        if let Some(ref f) = from {
            let mut tone = tone_of(first);
            for j in (first + 1)..i {
                tone = worse_tone(tone, tone_of(j));
            }
            let note = if let Some(ns) = names {
                if i - first > 1 {
                    let via_prefix = if ru { "через " } else { "via " };
                    Some(format!("{}{}", via_prefix, ns[first + 1..i].join(", ")))
                } else {
                    None
                }
            } else {
                None
            };
            lines.push(OverlayLine {
                from: f.clone(),
                to: to.clone(),
                tone,
                tappable: i - first == 1,
                label: label_of(f, to),
                note,
                mark: LineMark::None,
                measured: if i - first == 1 {
                    measured_of(first)
                } else {
                    None
                },
                neighbour_key: None,
            });
            gaps.push(MapHandle {
                kind: HandleKind::Gap,
                index: first,
                lat: (f.lat + to.lat) / 2.0,
                lon: (f.lon + to.lon) / 2.0,
                from: Some(f.clone()),
                to: Some(to.clone()),
                key: None,
                relays: relays.to_vec(),
            });
        }
        from = Some(to.clone());
        first = i;
    }

    let tail = if let (Some(ns), Some(ref f)) = (names, &from) {
        if first + 1 < nodes.len() {
            Some(MapTail {
                lat: f.lat,
                lon: f.lon,
                text: ns[first + 1..].join(" › "),
            })
        } else {
            None
        }
    } else {
        None
    };

    let drawn_neighbor = |idx: usize, step: isize| -> Option<LosEnd> {
        let mut j = idx as isize + step;
        while j >= 0 && (j as usize) < nodes.len() {
            if let Some(ref end) = nodes[j as usize] {
                return Some(end.clone());
            }
            j += step;
        }
        None
    };

    let mut handles = Vec::new();
    if include_handles {
        handles.extend(gaps);
        if nodes.len() > 2 {
            for (i, slot) in nodes.iter().enumerate().take(nodes.len() - 1).skip(1) {
                let Some(at) = slot.as_ref() else {
                    continue;
                };
                handles.push(MapHandle {
                    kind: HandleKind::Hop,
                    index: i - 1,
                    lat: at.lat,
                    lon: at.lon,
                    from: drawn_neighbor(i, -1),
                    to: drawn_neighbor(i, 1),
                    key: Some(at.key.clone()),
                    relays: relays.to_vec(),
                });
            }
        }
    }

    MapOverlay {
        lines,
        numbers: BTreeMap::new(),
        handles,
        pulse: None,
        rings: Vec::new(),
        tail,
    }
}

fn ping_tone_at(
    ping: Option<&PingState>,
    legs_count: usize,
    to_person: bool,
    from_idx: i32,
    i: usize,
) -> LineTone {
    if legs_count > 0 && i == legs_count - 1 && to_person {
        return LineTone::Dest;
    }
    if (i as i32) <= from_idx {
        return LineTone::Was;
    }
    if ping.map(|p| p.running).unwrap_or(false) {
        return LineTone::Flight;
    }
    if let Some(leg) = ping.and_then(|p| p.measured_legs().get(i)) {
        quality_to_tone(snr_quality(leg.worse_snr()))
    } else {
        LineTone::Plain
    }
}

fn check_trail_lines<F>(ping: Option<&PingState>, nodes_of: F, ru: bool) -> Vec<OverlayLine>
where
    F: Fn(&[String]) -> (Vec<Option<LosEnd>>, Vec<String>),
{
    let Some(p) = ping else {
        return Vec::new();
    };
    if p.via.is_some() {
        return Vec::new();
    }
    let break_label = if ru { "обрыв" } else { "break" };
    let mut out = Vec::new();
    let mut add_faint = |chain: &[String], tone: LineTone, break_at: Option<usize>| {
        let (nodes, relays) = nodes_of(chain);
        let a = break_at.and_then(|idx| nodes.get(idx).and_then(|o| o.as_ref()));
        let b = break_at.and_then(|idx| nodes.get(idx + 1).and_then(|o| o.as_ref()));
        let ov = chain_overlay(
            &nodes,
            &relays,
            |_| tone,
            |_| None,
            |x, y| {
                if let (Some(a), Some(b)) = (a, b) {
                    if x == a && y == b {
                        return Some(break_label.to_string());
                    }
                }
                None
            },
            false,
            None,
            ru,
        );
        for mut line in ov.lines {
            line.tappable = false;
            out.push(line);
        }
    };
    if let Some(ref s) = p.search {
        for tried in &s.tried {
            add_faint(tried, LineTone::Was, None);
        }
    }
    if let Some(ref broken) = p.broken {
        add_faint(&broken.chain, LineTone::Was, Some(broken.at));
    }
    if let Some(ref trying) = p.search.as_ref().and_then(|s| s.trying.as_ref()) {
        add_faint(trying, LineTone::Flight, None);
    }
    out
}

pub fn compute_route_overlay(
    key: &str,
    self_info: Option<&SelfEndInfo>,
    contacts: &[RoutingContact],
    ping: Option<&PingState>,
    ru: bool,
) -> MapOverlay {
    let k = key.to_ascii_lowercase();
    let Some(contact) = contacts
        .iter()
        .find(|c| c.public_key.eq_ignore_ascii_case(&k))
    else {
        return MapOverlay::default();
    };
    let target = contact_los_end(contact);
    let me = self_los_end(self_info, ru);
    let to_person = contact.node_type != 2;
    let measured = ping.filter(|p| p.via.is_none());

    let trail = check_trail_lines(
        measured,
        |chain| {
            let relays = if measured.map(|m| m.target_in_chain).unwrap_or(false) {
                chain[..chain.len().saturating_sub(1)].to_vec()
            } else {
                chain.to_vec()
            };
            let ends = along_ends(me.clone(), &relays, target.clone(), contacts, Some(&k));
            (ends, relays)
        },
        ru,
    );

    if measured
        .and_then(|m| m.search.as_ref())
        .map(|s| !s.found)
        .unwrap_or(false)
    {
        return MapOverlay {
            lines: trail,
            ..MapOverlay::default()
        };
    }

    let Some(relays) = shown_relays(contact, ping) else {
        return MapOverlay {
            lines: trail,
            ..MapOverlay::default()
        };
    };

    let nodes = along_ends(me.clone(), &relays, target.clone(), contacts, Some(&k));
    let mut names = Vec::with_capacity(relays.len() + 2);
    names.push(if ru { "Вы" } else { "You" }.to_string());
    for h in &relays {
        names.push(hop_display_name(h, contacts, &k));
    }
    names.push(if contact.name.trim().is_empty() {
        k.chars().take(8).collect()
    } else {
        contact.name.clone()
    });

    let legs = measured.map(|m| m.measured_legs()).unwrap_or(&[]);
    let legs_count = nodes.len().saturating_sub(1);
    let mut route = chain_overlay(
        &nodes,
        &relays,
        |i| ping_tone_at(measured, legs_count, to_person, -1, i),
        |i| legs.get(i).copied(),
        |_, _| None,
        !measured.map(|m| m.running).unwrap_or(false),
        Some(&names),
        ru,
    );

    let home = measured
        .and_then(|m| m.search.as_ref())
        .filter(|s| s.found)
        .and_then(|s| s.back.as_ref());
    let turn = if to_person {
        relays
            .last()
            .and_then(|h| end_of_hash(h, contacts, Some(&k)))
    } else {
        target
    };
    let mut combined = trail;
    if let (Some(home_relays), Some(turn_end)) = (home, turn) {
        let back_nodes = along_ends(Some(turn_end), home_relays, me, contacts, Some(&k));
        let back = chain_overlay(
            &back_nodes,
            home_relays,
            |_| LineTone::Back,
            |_| None,
            |_, _| None,
            false,
            None,
            ru,
        );
        for mut l in back.lines {
            l.tappable = false;
            combined.push(l);
        }
    }
    combined.extend(route.lines);
    route.lines = combined;
    route
}

pub fn compute_edit_overlay(
    key: &str,
    relays: &[String],
    self_info: Option<&SelfEndInfo>,
    contacts: &[RoutingContact],
    ping: Option<&PingState>,
    blocked_legs: &HashSet<String>,
    ru: bool,
) -> MapOverlay {
    let k = key.to_ascii_lowercase();
    let target = contacts
        .iter()
        .find(|c| c.public_key.eq_ignore_ascii_case(&k));
    let me = self_los_end(self_info, ru);

    let mut ends = Vec::with_capacity(relays.len() + 2);
    ends.push(me);
    for hop in relays {
        let c = contacts
            .iter()
            .find(|c| c.public_key.eq_ignore_ascii_case(hop))
            .or_else(|| relay_of(hop, contacts, Some(&k)));
        ends.push(c.and_then(contact_los_end));
    }
    ends.push(target.and_then(contact_los_end));

    let mut names = Vec::with_capacity(relays.len() + 2);
    names.push(if ru { "Вы" } else { "You" }.to_string());
    for hop in relays {
        names.push(hop_display_name(hop, contacts, &k));
    }
    names.push(
        target
            .filter(|c| !c.name.trim().is_empty())
            .map(|c| c.name.clone())
            .unwrap_or_else(|| k.chars().take(8).collect()),
    );

    let to_person = target.map(|t| t.node_type != 2).unwrap_or(true);
    let pinged = ping.filter(|p| {
        p.via
            .as_deref()
            .map(|v| same_relays(v, relays))
            .unwrap_or(false)
    });
    let legs = pinged.map(|p| p.measured_legs()).unwrap_or(&[]);
    let legs_count = ends.len().saturating_sub(1);
    let blocked_label = if ru { "закрыто" } else { "blocked" };

    let mut ov = chain_overlay(
        &ends,
        relays,
        |i| {
            if pinged.is_some() {
                ping_tone_at(pinged, legs_count, to_person, -1, i)
            } else if legs_count > 0 && i == legs_count - 1 && to_person {
                LineTone::Dest
            } else {
                LineTone::Unknown
            }
        },
        |i| legs.get(i).copied(),
        |a, b| {
            let id = format!("{},{}|{},{}", a.lat, a.lon, b.lat, b.lon);
            if blocked_legs.contains(&id) {
                Some(blocked_label.to_string())
            } else {
                None
            }
        },
        !pinged.map(|p| p.running).unwrap_or(false),
        Some(&names),
        ru,
    );

    let mut numbers = BTreeMap::new();
    for (idx, hop) in relays.iter().enumerate() {
        let resolved = contacts
            .iter()
            .find(|c| c.public_key.eq_ignore_ascii_case(hop))
            .or_else(|| relay_of(hop, contacts, Some(&k)));
        let num_key = resolved
            .map(|c| c.public_key.to_ascii_lowercase())
            .unwrap_or_else(|| hop.to_ascii_lowercase());
        numbers.insert(num_key, idx + 1);
    }
    for l in &mut ov.lines {
        l.tappable = true;
    }
    ov.numbers = numbers;
    ov
}

pub fn compute_direct_overlay(
    key: &str,
    self_info: Option<&SelfEndInfo>,
    contacts: &[RoutingContact],
    ping: Option<&PingState>,
    ru: bool,
) -> MapOverlay {
    let k = key.to_ascii_lowercase();
    let Some(me) = self_los_end(self_info, ru) else {
        return MapOverlay::default();
    };
    let Some(target) = contacts
        .iter()
        .find(|c| c.public_key.eq_ignore_ascii_case(&k))
        .and_then(contact_los_end)
    else {
        return MapOverlay::default();
    };
    let silent = ping
        .map(|p| !p.running && !p.runs.is_empty() && p.runs.iter().all(|r| !r.ok))
        .unwrap_or(false);
    let tone = if ping.is_none() {
        LineTone::Unknown
    } else if silent {
        LineTone::Fail
    } else {
        ping_tone_at(ping, 1, false, -1, 0)
    };
    MapOverlay {
        lines: vec![OverlayLine {
            from: me,
            to: target,
            tone,
            tappable: !ping.map(|p| p.running).unwrap_or(false),
            label: if silent {
                Some(if ru { "обрыв" } else { "break" }.to_string())
            } else {
                None
            },
            note: None,
            mark: LineMark::None,
            measured: ping.and_then(|p| p.measured_legs().first().copied()),
            neighbour_key: None,
        }],
        ..MapOverlay::default()
    }
}

pub fn compute_discovery_overlay(
    key: &str,
    self_info: Option<&SelfEndInfo>,
    contacts: &[RoutingContact],
    d: &DiscoveryState,
    ru: bool,
) -> MapOverlay {
    let k = key.to_ascii_lowercase();
    let Some(contact) = contacts
        .iter()
        .find(|c| c.public_key.eq_ignore_ascii_case(&k))
    else {
        return MapOverlay::default();
    };
    let me = self_los_end(self_info, ru);
    let target = contact_los_end(contact);
    if d.running {
        let mut held = compute_route_overlay(&k, self_info, contacts, None, ru);
        held.handles.clear();
        held.pulse = me.map(|m| LatLon {
            lat: m.lat,
            lon: m.lon,
        });
        return held;
    }
    if !d.found || target.is_none() {
        return compute_route_overlay(&k, self_info, contacts, None, ru);
    }
    let out_nodes = along_ends(me.clone(), &d.out_relays, target.clone(), contacts, Some(&k));
    let mut out = chain_overlay(
        &out_nodes,
        &d.out_relays,
        |_| LineTone::Found,
        |_| None,
        |_, _| None,
        true,
        None,
        ru,
    );
    let back_nodes = along_ends(target.clone(), &d.back_relays, me.clone(), contacts, Some(&k));
    let back = chain_overlay(
        &back_nodes,
        &d.back_relays,
        |_| LineTone::Back,
        |_| None,
        |_, _| None,
        false,
        None,
        ru,
    );
    let mut combined = Vec::new();
    if d.changed {
        if let Some(ref prev_relays) = d.before.as_ref().and_then(|b| b.relays.as_ref()) {
            let was_nodes = along_ends(me, prev_relays, target, contacts, Some(&k));
            let was = chain_overlay(
                &was_nodes,
                prev_relays,
                |_| LineTone::Was,
                |_| None,
                |_, _| None,
                false,
                None,
                ru,
            );
            for mut l in was.lines {
                l.tappable = false;
                combined.push(l);
            }
        }
    }
    for mut l in back.lines {
        l.tappable = false;
        combined.push(l);
    }
    combined.extend(out.lines);
    out.lines = combined;
    out
}

pub fn compute_span_overlay(
    from: &str,
    to: Option<&str>,
    self_info: Option<&SelfEndInfo>,
    contacts: &[RoutingContact],
    ping: Option<&PingState>,
    ru: bool,
) -> MapOverlay {
    let a = contacts
        .iter()
        .find(|c| c.public_key.eq_ignore_ascii_case(from))
        .and_then(contact_los_end);
    let b = to.and_then(|t| {
        contacts
            .iter()
            .find(|c| c.public_key.eq_ignore_ascii_case(t))
            .and_then(contact_los_end)
    });
    let (Some(a), Some(b)) = (a, b) else {
        return MapOverlay::default();
    };
    let me = self_los_end(self_info, ru);
    let nodes_of = |chain: &[String]| -> (Vec<Option<LosEnd>>, Vec<String>) {
        let mut nodes = Vec::with_capacity(chain.len() + 1);
        nodes.push(me.clone());
        for h in chain {
            nodes.push(end_of_hash(h, contacts, None));
        }
        (nodes, chain.to_vec())
    };
    let mut trail = check_trail_lines(ping, nodes_of, ru);
    let search_failed = ping
        .and_then(|p| p.search.as_ref())
        .map(|s| !s.found)
        .unwrap_or(false);
    if ping.map(|p| p.chain.is_empty()).unwrap_or(true) || search_failed {
        trail.push(OverlayLine {
            from: a,
            to: b,
            tone: LineTone::Unknown,
            tappable: false,
            label: None,
            note: None,
            mark: LineMark::None,
            measured: None,
            neighbour_key: None,
        });
        return MapOverlay {
            lines: trail,
            ..MapOverlay::default()
        };
    }
    let p = ping.unwrap();
    let (nodes, _) = nodes_of(&p.chain);
    let legs = p.measured_legs();
    let legs_count = nodes.len().saturating_sub(1);
    let mut way = chain_overlay(
        &nodes,
        &p.chain,
        |i| ping_tone_at(Some(p), legs_count, false, p.from, i),
        |i| legs.get(i).copied(),
        |_, _| None,
        false,
        None,
        ru,
    );
    for l in &mut way.lines {
        if l.tone == LineTone::Was {
            l.tappable = false;
        }
    }
    trail.extend(way.lines);
    way.lines = trail;
    way
}

pub fn compute_neighbours_overlay(
    hub_key: &str,
    selected_link: Option<&str>,
    filter: &NeighbourFilter,
    contacts: &[RoutingContact],
    neighbours: &[NeighbourInfo],
    meta_at_ms: i64,
    checking: bool,
    now_ms: i64,
) -> MapOverlay {
    let Some(hub) = contacts
        .iter()
        .find(|c| c.public_key.eq_ignore_ascii_case(hub_key))
    else {
        return MapOverlay::default();
    };
    let Some(from) = contact_los_end(hub) else {
        return MapOverlay::default();
    };
    let mut lines = Vec::new();
    let mut open: Option<OverlayLine> = None;
    let rows = neighbour_rows(
        contacts,
        neighbours,
        hub_key,
        meta_at_ms,
        now_ms,
        NeighbourSort::Signal,
    );
    for n in &rows {
        let Some(ref nk) = n.contact_key else {
            continue;
        };
        let Some(c) = contacts
            .iter()
            .find(|c| c.public_key.eq_ignore_ascii_case(nk))
        else {
            continue;
        };
        let to = if n.placed { contact_los_end(c) } else { None };
        let Some(to) = to else {
            continue;
        };
        if !passes_neighbour_filter(n, Some(filter)) {
            continue;
        }
        if selected_link == Some(nk.as_str()) {
            open = Some(OverlayLine {
                from: from.clone(),
                to,
                tone: if checking {
                    LineTone::Flight
                } else {
                    quality_to_tone(snr_quality(n.snr))
                },
                tappable: true,
                label: None,
                note: None,
                mark: LineMark::On,
                measured: None,
                neighbour_key: Some(nk.clone()),
            });
        } else {
            let dim = selected_link.is_some();
            let mark = match (n.stale, dim) {
                (true, true) => LineMark::StaleDim,
                (true, false) => LineMark::Stale,
                (false, true) => LineMark::Dim,
                (false, false) => LineMark::None,
            };
            lines.push(OverlayLine {
                from: from.clone(),
                to,
                tone: quality_to_tone(snr_quality(n.snr)),
                tappable: true,
                label: None,
                note: None,
                mark,
                measured: None,
                neighbour_key: Some(nk.clone()),
            });
        }
    }
    if let Some(o) = open {
        lines.push(o);
    }
    let mut rings = Vec::new();
    if filter.from_km > 0.0 {
        rings.push(MapRing {
            lat: from.lat,
            lon: from.lon,
            km: filter.from_km,
            label: format_distance_ru(filter.from_km),
        });
    }
    if let Some(to_km) = filter.to_km {
        rings.push(MapRing {
            lat: from.lat,
            lon: from.lon,
            km: to_km,
            label: format_distance_ru(to_km),
        });
    }
    MapOverlay {
        lines,
        rings,
        ..MapOverlay::default()
    }
}

#[allow(clippy::too_many_arguments)]
pub fn compute_active_map_overlay(
    self_info: Option<&SelfEndInfo>,
    contacts: &[RoutingContact],
    neighbours: &BTreeMap<String, Vec<NeighbourInfo>>,
    neighbours_meta_at: &BTreeMap<String, i64>,
    state: &RoutingUiSnapshot,
    selected_profile_key: Option<&str>,
    now_ms: i64,
    ru: bool,
) -> MapOverlay {
    match state.active_tool.as_ref() {
        Some(MeshRoutingTool::Route { key, draft }) => {
            if let Some(relays) = draft {
                compute_edit_overlay(
                    key,
                    relays,
                    self_info,
                    contacts,
                    state.pings.get(key),
                    &HashSet::new(),
                    ru,
                )
            } else {
                let p = state.pings.get(key);
                let d = state.discoveries.get(key);
                let dp = state.pings.get(&direct_key(key));
                match newest_way(p.map(|x| x.at), dp.map(|x| x.at), d.map(|x| x.at), None) {
                    Some(PingWay::Flood) => {
                        if let Some(disc) = d {
                            compute_discovery_overlay(key, self_info, contacts, disc, ru)
                        } else {
                            compute_route_overlay(key, self_info, contacts, p, ru)
                        }
                    }
                    Some(PingWay::Direct) => {
                        compute_direct_overlay(key, self_info, contacts, dp, ru)
                    }
                    _ => compute_route_overlay(key, self_info, contacts, p, ru),
                }
            }
        }
        Some(MeshRoutingTool::Span { from, to }) => {
            let ping = to
                .as_deref()
                .and_then(|t| state.pings.get(&span_key(from, t)));
            compute_span_overlay(from, to.as_deref(), self_info, contacts, ping, ru)
        }
        Some(MeshRoutingTool::Neighbours { key, link, filter }) => {
            let checking = link
                .as_deref()
                .and_then(|l| state.pings.get(&span_key(key, l)))
                .map(|p| p.running)
                .unwrap_or(false);
            let k = key.to_ascii_lowercase();
            let list = neighbours.get(&k).map(|v| v.as_slice()).unwrap_or(&[]);
            let meta_at = neighbours_meta_at.get(&k).copied().unwrap_or(0);
            compute_neighbours_overlay(
                &k,
                link.as_deref(),
                filter,
                contacts,
                list,
                meta_at,
                checking,
                now_ms,
            )
        }
        None => {
            let Some(raw_key) = selected_profile_key else {
                return MapOverlay::default();
            };
            let key = raw_key.to_ascii_lowercase();
            let p = state.pings.get(&key);
            let d = state.discoveries.get(&key);
            let dp = state.pings.get(&direct_key(&key));
            match newest_way(p.map(|x| x.at), dp.map(|x| x.at), d.map(|x| x.at), None) {
                Some(PingWay::Flood) => {
                    if let Some(disc) = d {
                        compute_discovery_overlay(&key, self_info, contacts, disc, ru)
                    } else {
                        compute_route_overlay(&key, self_info, contacts, p, ru)
                    }
                }
                Some(PingWay::Direct) => compute_direct_overlay(&key, self_info, contacts, dp, ru),
                _ => compute_route_overlay(&key, self_info, contacts, p, ru),
            }
        }
    }
}
