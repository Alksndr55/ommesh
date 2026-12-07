//! Sans-IO routing diagnostics, detour search, discovery, message ping, and paginated
//! neighbours state machine living inside [`crate::MeshSession`].
//!
//! All timers flow through `MeshSession`'s standard `SetTimer` / `CancelTimer` / `on_timeout`
//! mechanism, so zero platform threads or coroutines are needed.

use std::collections::{BTreeMap, HashMap, HashSet};

use meshcore_domain::routing::{
    compute_active_map_overlay, contact_hash_bytes, contact_route, direct_key, direct_of,
    encode_route, hashes_of_nodes, is_flood_pinned, is_route_set_by_hand, link_id, neighbour_rows,
    plan_way, relay_choices, same_relays, span_ends, span_key, span_path, trace_legs, way_links,
    DiscoveryState, LinkBook, LinkGraph, MapOverlay, MeasuredLeg, MeshRoutingTool,
    MessagePingState, NeighbourFetchState, NeighbourFilter, NeighbourInfo, NeighbourRow,
    NeighbourSort, PingBroken, PingRun, PingStage, PingState, PingWay, QuickPingWhy, RelayChoices,
    Resolver, RouteBefore, RoutingContact, RoutingPolicyConfig, RoutingPolicyEntry,
    RoutingUiSnapshot, SearchState, SelfEndInfo, SELF_NODE,
};

use crate::session::{
    AdvertPathRecord, AirPacketRecord, ContactRecord, MessageStatus, NeighbourRecord,
    NodeNeighboursMeta, PathDiscoveryRecord, RoutingConfigRecord, SelfInfoRecord, SessionStatus,
    TraceRecord,
};

pub const ROUNDS: usize = 5;
pub const TRIES: usize = 4;
pub const QUICK_KEPT: usize = 5;
pub const NEIGHBOURS_PAGE: u8 = 10;

const GAP_MS: u64 = 300;
const TRACE_TIMEOUT_BASE_MS: u64 = 3_800;
const TRACE_PER_HOP_MS: u64 = 900;
const ADVERT_PATH_TIMEOUT_MS: u64 = 3_000;
const DISCOVERY_TIMEOUT_MS: u64 = 12_000;
const NEIGHBOUR_PAGE_TIMEOUT_MS: u64 = 8_000;
const NEIGHBOUR_PAGE_GAP_MS: u64 = 200;
const MESSAGE_PING_TIMEOUT_MS: u64 = 15 * 60_000;
const LINK_BOOK_SAVE_INTERVAL_MS: i64 = 30_000;

/// Read-only view of [`crate::MeshSession`] passed into [`RoutingEngine`] transitions.
pub struct RoutingCtx<'a> {
    pub status: SessionStatus,
    pub self_info: Option<&'a SelfInfoRecord>,
    pub path_hash_mode: Option<u8>,
    pub contacts: &'a BTreeMap<String, ContactRecord>,
    pub routing: &'a RoutingConfigRecord,
    pub node_neighbours: &'a BTreeMap<String, Vec<NeighbourRecord>>,
    pub node_neighbours_meta: &'a BTreeMap<String, NodeNeighboursMeta>,
    pub advert_paths: &'a BTreeMap<String, AdvertPathRecord>,
}

/// Commands emitted by [`RoutingEngine`] for [`crate::MeshSession`] to execute.
#[derive(Clone, Debug)]
pub enum RoutingCmd {
    SendTrace {
        tag: u32,
        path_bytes: Vec<u8>,
        flags: u8,
    },
    SendPathDiscovery {
        key: String,
    },
    GetAdvertPath {
        key: String,
    },
    SendNeighboursReq {
        key: String,
        count: u8,
        offset: u16,
    },
    SendDirectMessage {
        key: String,
        text: String,
    },
    SetContactRoute {
        key: String,
        out_path_len: u8,
        out_path_hex: String,
        learned_at: Option<i64>,
    },
    ResetContactPath {
        key: String,
    },
    UseLearnedRoutes {
        key: String,
    },
    SetTimer {
        token: RoutingTimerToken,
        millis: u64,
    },
    CancelTimer {
        token: RoutingTimerToken,
    },
    EmitRoutingChanged,
    PersistLinkBook {
        radio_key: String,
    },
}

/// Identifies a timer owned by [`RoutingEngine`].
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub enum RoutingTimerToken {
    Ping(String),
    Discovery(String),
    MessagePing(String),
    Neighbour(String),
}

#[derive(Clone, Debug)]
struct LookState {
    heard: HashSet<String>,
    avoid: HashSet<String>,
    doubt: HashMap<String, f64>,
    tried: HashMap<String, usize>,
    round: usize,
}

impl LookState {
    fn new(heard: HashSet<String>) -> Self {
        Self {
            heard,
            avoid: HashSet::new(),
            doubt: HashMap::new(),
            tried: HashMap::new(),
            round: 1,
        }
    }
}

#[derive(Clone, Debug)]
enum PingJobPhase {
    WaitingAdvertPath {
        contact_key: String,
        quick: bool,
    },
    WaitingTrace {
        expected_tag: u32,
        started_ms: i64,
        all_hops: Vec<String>,
        chain: Vec<String>,
        back: Option<Vec<String>>,
        caller: TraceCaller,
    },
    WaitingGap {
        next: GapNext,
    },
}

#[derive(Clone, Debug)]
enum TraceCaller {
    Quick,
    Round {
        round_idx: usize,
    },
    Locate {
        lo: usize,
        hi: usize,
        mid: usize,
        attempt: u8,
    },
    Detour {
        out_hashes: Vec<String>,
        back_hashes: Option<Vec<String>>,
        plan_from: i32,
        relays_itself: bool,
        size_bytes: usize,
        loop_nodes: Vec<String>,
    },
}

#[derive(Clone, Debug)]
enum GapNext {
    Round {
        round_idx: usize,
    },
    Locate {
        lo: usize,
        hi: usize,
        mid: usize,
        attempt: u8,
    },
    DetourNext,
}

#[derive(Clone, Debug)]
struct ActivePingJob {
    key: String,
    via: Option<Vec<String>>,
    heard: HashSet<String>,
    phase: PingJobPhase,
    guard: usize,
}

#[derive(Clone, Debug)]
struct ActiveDiscoveryJob {
    started_ms: i64,
}

#[derive(Clone, Debug)]
struct ActiveMessagePingJob {
    key: String,
    started_ms: i64,
    msg_id: Option<String>,
}

#[derive(Clone, Debug)]
struct ActiveNeighbourFetchJob {
    offset: usize,
    waiting_gap: bool,
}

#[derive(Clone, Debug, Default, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RoutingStats {
    pub link_book_entries: usize,
    pub link_book_heap_bytes: usize,
    pub active_pings: usize,
    pub active_discoveries: usize,
    pub active_message_pings: usize,
    pub active_neighbour_fetches: usize,
}

#[derive(Clone, Debug)]
pub struct RoutingEngine {
    pub state: RoutingUiSnapshot,
    pub link_book: LinkBook,
    pub radio_key: Option<String>,
    tool_stack: Vec<MeshRoutingTool>,
    looks: HashMap<String, LookState>,
    ping_jobs: HashMap<String, ActivePingJob>,
    discovery_jobs: HashMap<String, ActiveDiscoveryJob>,
    message_ping_jobs: HashMap<String, ActiveMessagePingJob>,
    neighbour_jobs: HashMap<String, ActiveNeighbourFetchJob>,
    tag_gen: u32,
}

impl Default for RoutingEngine {
    fn default() -> Self {
        Self::new()
    }
}

impl RoutingEngine {
    pub fn new() -> Self {
        Self {
            state: RoutingUiSnapshot::default(),
            link_book: LinkBook::new(),
            radio_key: None,
            tool_stack: Vec::new(),
            looks: HashMap::new(),
            ping_jobs: HashMap::new(),
            discovery_jobs: HashMap::new(),
            message_ping_jobs: HashMap::new(),
            neighbour_jobs: HashMap::new(),
            tag_gen: 100,
        }
    }

    pub fn stats(&self) -> RoutingStats {
        RoutingStats {
            link_book_entries: self.link_book.len(),
            link_book_heap_bytes: self.link_book.approx_heap_bytes(),
            active_pings: self.ping_jobs.len(),
            active_discoveries: self.discovery_jobs.len(),
            active_message_pings: self.message_ping_jobs.len(),
            active_neighbour_fetches: self.neighbour_jobs.len(),
        }
    }

    pub fn load_link_book(&mut self, radio_key: String, raw_json: &str, now_ms: i64) {
        let mut book = LinkBook::from_json(raw_json);
        if now_ms > 0 {
            book.prune(now_ms);
        }
        book.dirty = false;
        book.last_save_ms = now_ms;
        self.radio_key = Some(radio_key);
        self.link_book = book;
    }

    pub fn export_link_book(&mut self, now_ms: i64) -> Option<(String, String)> {
        let rk = self.radio_key.clone()?;
        if now_ms > 0 {
            self.link_book.prune(now_ms);
            self.link_book.last_save_ms = now_ms;
        }
        self.link_book.dirty = false;
        Some((rk, self.link_book.to_json()))
    }

    pub fn on_self_key(&mut self, self_key: &str) -> Option<String> {
        let norm = self_key.trim().to_ascii_lowercase();
        if norm.is_empty() {
            return None;
        }
        if self.radio_key.as_deref() == Some(norm.as_str()) {
            return None;
        }
        self.radio_key = Some(norm.clone());
        Some(norm)
    }

    fn next_tag(&mut self, now_ms: i64) -> u32 {
        self.tag_gen = self.tag_gen.wrapping_add(1);
        let mixed = (self.tag_gen ^ ((now_ms as u32) & 0xFFFF)).max(1) & 0x7FFF_FFFF;
        mixed.max(1)
    }

    fn maybe_persist_book(&mut self, now_ms: i64, cmds: &mut Vec<RoutingCmd>) {
        if !self.link_book.dirty {
            return;
        }
        let Some(ref rk) = self.radio_key else {
            return;
        };
        if now_ms - self.link_book.last_save_ms >= LINK_BOOK_SAVE_INTERVAL_MS {
            self.link_book.last_save_ms = now_ms;
            cmds.push(RoutingCmd::PersistLinkBook {
                radio_key: rk.clone(),
            });
        }
    }

    // ---- Domain projections & queries ----

    fn project_contacts(ctx: &RoutingCtx<'_>) -> Vec<RoutingContact> {
        ctx.contacts
            .values()
            .map(|c| RoutingContact {
                public_key: c.public_key.clone(),
                name: c.name.clone(),
                node_type: c.kind,
                out_path_len: c.out_path_len as i32,
                out_path: c.out_path.clone(),
                path_since: c.path_since,
                lat: c.lat,
                lon: c.lon,
                last_advert: c.last_advert,
            })
            .collect()
    }

    fn project_policy(ctx: &RoutingCtx<'_>) -> RoutingPolicyConfig {
        RoutingPolicyConfig {
            reset_after_min: ctx.routing.reset_after_min,
            nodes_too: ctx.routing.nodes_too,
            contacts: ctx
                .routing
                .contacts
                .iter()
                .map(|(k, v)| {
                    (
                        k.to_ascii_lowercase(),
                        RoutingPolicyEntry {
                            manual: v.manual.clone(),
                            flood: v.flood,
                            reset_after_min: v.reset_after_min,
                        },
                    )
                })
                .collect(),
        }
    }

    fn project_neighbours(ctx: &RoutingCtx<'_>) -> (BTreeMap<String, Vec<NeighbourInfo>>, BTreeMap<String, i64>) {
        let mut neighs = BTreeMap::new();
        for (k, list) in ctx.node_neighbours {
            neighs.insert(
                k.to_ascii_lowercase(),
                list.iter()
                    .map(|n| NeighbourInfo {
                        prefix_hex: n.prefix_hex.clone(),
                        snr: n.snr,
                        heard_secs_ago: n.heard_secs_ago,
                    })
                    .collect(),
            );
        }
        let mut meta = BTreeMap::new();
        for (k, m) in ctx.node_neighbours_meta {
            meta.insert(k.to_ascii_lowercase(), m.at_ms);
        }
        (neighs, meta)
    }

    pub fn build_graph(&self, ctx: &RoutingCtx<'_>, now_ms: i64) -> LinkGraph {
        let contacts = Self::project_contacts(ctx);
        let (neighs, meta) = Self::project_neighbours(ctx);
        LinkGraph::build(&self.link_book, &contacts, &neighs, &meta, now_ms)
    }

    pub fn compute_overlay(
        &self,
        ctx: &RoutingCtx<'_>,
        selected_profile_key: Option<&str>,
        now_ms: i64,
        ru: bool,
    ) -> MapOverlay {
        let contacts = Self::project_contacts(ctx);
        let (neighs, meta) = Self::project_neighbours(ctx);
        let self_end = ctx.self_info.map(|s| SelfEndInfo {
            name: s.name.clone(),
            lat: s.lat,
            lon: s.lon,
        });
        compute_active_map_overlay(
            self_end.as_ref(),
            &contacts,
            &neighs,
            &meta,
            &self.state,
            selected_profile_key,
            now_ms,
            ru,
        )
    }

    pub fn compute_relay_choices(
        &self,
        ctx: &RoutingCtx<'_>,
        prev: &str,
        target: &str,
        taken: &[String],
        query: &str,
        size_bytes: usize,
        now_ms: i64,
    ) -> RelayChoices {
        let contacts = Self::project_contacts(ctx);
        let (neighs, meta) = Self::project_neighbours(ctx);
        let g = LinkGraph::build(&self.link_book, &contacts, &neighs, &meta, now_ms);
        relay_choices(&contacts, &g, prev, target, taken, query, size_bytes)
    }

    pub fn compute_neighbour_rows(
        &self,
        ctx: &RoutingCtx<'_>,
        hub_key: &str,
        now_ms: i64,
        order: NeighbourSort,
    ) -> Vec<NeighbourRow> {
        let k = hub_key.to_ascii_lowercase();
        let contacts = Self::project_contacts(ctx);
        let list: Vec<NeighbourInfo> = ctx
            .node_neighbours
            .get(&k)
            .map(|v| {
                v.iter()
                    .map(|n| NeighbourInfo {
                        prefix_hex: n.prefix_hex.clone(),
                        snr: n.snr,
                        heard_secs_ago: n.heard_secs_ago,
                    })
                    .collect()
            })
            .unwrap_or_default();
        let meta_at = ctx
            .node_neighbours_meta
            .get(&k)
            .map(|m| m.at_ms)
            .unwrap_or(0);
        neighbour_rows(&contacts, &list, &k, meta_at, now_ms, order)
    }

    // ---- Passive link-book ingestion ----

    pub fn on_air_packet(
        &mut self,
        pkt: &AirPacketRecord,
        self_key: Option<&str>,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        // PayloadType.Trace == 9; direct packets carry remaining hops, not travelled path.
        if !pkt.flood || pkt.payload_type == 9 {
            return;
        }
        if pkt.path_hashes.is_empty() && pkt.origin_key.as_deref().unwrap_or("").is_empty() {
            return;
        }
        let self_lower = self_key.map(|s| s.to_ascii_lowercase());
        let origin_owned = pkt.origin_key.as_ref().map(|o| {
            let ol = o.to_ascii_lowercase();
            if self_lower.as_deref() == Some(ol.as_str()) {
                SELF_NODE.to_string()
            } else {
                ol
            }
        });
        let lower_path: Vec<String> = pkt
            .path_hashes
            .iter()
            .map(|h| h.to_ascii_lowercase())
            .collect();
        self.link_book
            .note_flood(&lower_path, pkt.snr, origin_owned.as_deref(), pkt.at_ms);
        self.maybe_persist_book(pkt.at_ms, cmds);
    }

    pub fn on_discover_hit(
        &mut self,
        key_hex: &str,
        heard_us: f64,
        heard_them: f64,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        self.link_book
            .note_heard_us(key_hex, heard_us, heard_them, now_ms);
        self.maybe_persist_book(now_ms, cmds);
    }

    // ---- Tool UI management ----

    fn sync_tool_stack_flag(&mut self) {
        self.state.has_previous_tool = !self.tool_stack.is_empty();
    }

    fn stop_active_tool_ping(&mut self, cmds: &mut Vec<RoutingCmd>) {
        let key_to_stop = match self.state.active_tool.as_ref() {
            Some(MeshRoutingTool::Neighbours {
                key,
                link: Some(link),
                ..
            }) => Some(span_key(key, link)),
            Some(MeshRoutingTool::Span { from, to: Some(to) }) => Some(span_key(from, to)),
            _ => None,
        };
        if let Some(k) = key_to_stop {
            self.stop_ping(&k, cmds);
        }
    }

    pub fn open_route(&mut self, key: &str, draft: Option<Vec<String>>, cmds: &mut Vec<RoutingCmd>) {
        self.stop_active_tool_ping(cmds);
        self.tool_stack.clear();
        self.state.active_tool = Some(MeshRoutingTool::Route {
            key: key.to_ascii_lowercase(),
            draft,
        });
        self.sync_tool_stack_flag();
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn edit_route(&mut self, key: &str, draft: Vec<String>, cmds: &mut Vec<RoutingCmd>) {
        if !matches!(self.state.active_tool, Some(MeshRoutingTool::Route { .. })) {
            self.stop_active_tool_ping(cmds);
            self.tool_stack.clear();
        }
        self.state.active_tool = Some(MeshRoutingTool::Route {
            key: key.to_ascii_lowercase(),
            draft: Some(draft),
        });
        self.sync_tool_stack_flag();
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn cancel_route_edit(&mut self, cmds: &mut Vec<RoutingCmd>) {
        let key_to_clear = match self.state.active_tool.as_mut() {
            Some(MeshRoutingTool::Route { key, draft }) => {
                *draft = None;
                let k = key.clone();
                if self
                    .state
                    .pings
                    .get(&k)
                    .and_then(|p| p.via.as_ref())
                    .is_some()
                {
                    Some(k)
                } else {
                    None
                }
            }
            _ => return,
        };
        if let Some(k) = key_to_clear {
            self.clear_ping(&k, cmds);
        }
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn open_span(&mut self, from: &str, to: Option<String>, cmds: &mut Vec<RoutingCmd>) {
        let from_k = from.to_ascii_lowercase();
        let to_k = to.map(|s| s.to_ascii_lowercase());
        match self.state.active_tool.take() {
            Some(MeshRoutingTool::Route { key, .. }) => {
                self.tool_stack.push(MeshRoutingTool::Route {
                    key,
                    draft: None,
                });
            }
            Some(MeshRoutingTool::Span {
                from: prev_from,
                to: Some(prev_to),
            }) => {
                if prev_from != from_k || Some(prev_to.as_str()) != to_k.as_deref() {
                    self.stop_ping(&span_key(&prev_from, &prev_to), cmds);
                }
            }
            Some(MeshRoutingTool::Span { .. }) => {}
            Some(MeshRoutingTool::Neighbours {
                key,
                link: Some(old_link),
                ..
            }) => {
                self.stop_ping(&span_key(&key, &old_link), cmds);
                self.tool_stack.clear();
            }
            Some(MeshRoutingTool::Neighbours { .. }) | None => {
                self.tool_stack.clear();
            }
        }
        self.state.active_tool = Some(MeshRoutingTool::Span {
            from: from_k,
            to: to_k,
        });
        self.sync_tool_stack_flag();
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn open_neighbours(
        &mut self,
        ctx: &RoutingCtx<'_>,
        key: &str,
        link: Option<String>,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let k = key.to_ascii_lowercase();
        let next_link = link.map(|s| s.to_ascii_lowercase());
        let filter = match self.state.active_tool.take() {
            Some(MeshRoutingTool::Neighbours {
                key: prev_k,
                link: prev_link,
                filter,
            }) if prev_k == k => {
                if let Some(old_link) = prev_link {
                    if Some(old_link.as_str()) != next_link.as_deref() {
                        self.stop_ping(&span_key(&prev_k, &old_link), cmds);
                    }
                }
                filter
            }
            // Stepping into a neighbour's own neighbours from its link card keeps the
            // link card on the stack and carries the active filter across both lists.
            Some(MeshRoutingTool::Neighbours {
                key: prev_k,
                link: Some(prev_link),
                filter,
            }) => {
                self.stop_ping(&span_key(&prev_k, &prev_link), cmds);
                let carried = filter.clone();
                self.tool_stack.push(MeshRoutingTool::Neighbours {
                    key: prev_k,
                    link: Some(prev_link),
                    filter,
                });
                carried
            }
            Some(MeshRoutingTool::Route { key: route_key, .. }) => {
                self.tool_stack.push(MeshRoutingTool::Route {
                    key: route_key,
                    draft: None,
                });
                NeighbourFilter::default()
            }
            Some(MeshRoutingTool::Span { from, to }) => {
                if let Some(t) = to {
                    self.stop_ping(&span_key(&from, &t), cmds);
                }
                self.tool_stack.clear();
                NeighbourFilter::default()
            }
            Some(MeshRoutingTool::Neighbours { .. }) | None => {
                self.tool_stack.clear();
                NeighbourFilter::default()
            }
        };
        self.state.active_tool = Some(MeshRoutingTool::Neighbours {
            key: k.clone(),
            link: next_link,
            filter,
        });
        self.sync_tool_stack_flag();
        cmds.push(RoutingCmd::EmitRoutingChanged);

        let existing_len = ctx.node_neighbours.get(&k).map(|v| v.len()).unwrap_or(0);
        let meta = ctx.node_neighbours_meta.get(&k);
        let complete = meta
            .map(|m| m.at_ms > 0 && existing_len >= m.total as usize)
            .unwrap_or(false);
        if !complete && ctx.status == SessionStatus::Ready {
            self.fetch_all_neighbours(ctx, &k, false, now_ms, cmds);
        }
    }

    pub fn set_neighbour_link(&mut self, link: Option<String>, cmds: &mut Vec<RoutingCmd>) {
        let next = link.map(|s| s.to_ascii_lowercase());
        let old_span = match self.state.active_tool.as_ref() {
            Some(MeshRoutingTool::Neighbours {
                key,
                link: Some(old),
                ..
            }) if Some(old.as_str()) != next.as_deref() => Some(span_key(key, old)),
            _ => None,
        };
        if let Some(sk) = old_span {
            self.stop_ping(&sk, cmds);
        }
        if let Some(MeshRoutingTool::Neighbours {
            link: ref mut cur, ..
        }) = self.state.active_tool
        {
            *cur = next;
            cmds.push(RoutingCmd::EmitRoutingChanged);
        }
    }

    pub fn set_neighbour_filter(&mut self, filter: NeighbourFilter, cmds: &mut Vec<RoutingCmd>) {
        if let Some(MeshRoutingTool::Neighbours {
            filter: ref mut cur,
            ..
        }) = self.state.active_tool
        {
            *cur = filter;
            cmds.push(RoutingCmd::EmitRoutingChanged);
        }
    }

    pub fn set_neighbour_sort(&mut self, sort: NeighbourSort, cmds: &mut Vec<RoutingCmd>) {
        self.state.neighbour_sort = sort;
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn close_tool(&mut self, cmds: &mut Vec<RoutingCmd>) {
        match self.state.active_tool.take() {
            Some(MeshRoutingTool::Neighbours {
                key,
                link: Some(old_link),
                filter,
            }) => {
                self.stop_ping(&span_key(&key, &old_link), cmds);
                self.state.active_tool = Some(MeshRoutingTool::Neighbours {
                    key,
                    link: None,
                    filter,
                });
            }
            Some(MeshRoutingTool::Neighbours { filter, .. }) => {
                // Stepping back from a neighbour's neighbours preserves filter changes.
                self.state.active_tool = match self.tool_stack.pop() {
                    Some(MeshRoutingTool::Neighbours { key, link, .. }) => {
                        Some(MeshRoutingTool::Neighbours { key, link, filter })
                    }
                    prev => prev,
                };
            }
            Some(MeshRoutingTool::Span { from, to }) => {
                if let Some(t) = to {
                    self.stop_ping(&span_key(&from, &t), cmds);
                }
                self.state.active_tool = self.tool_stack.pop();
            }
            Some(MeshRoutingTool::Route { key, .. }) => {
                if self
                    .state
                    .pings
                    .get(&key)
                    .and_then(|p| p.via.as_ref())
                    .is_some()
                {
                    self.clear_ping(&key, cmds);
                }
                self.state.active_tool = self.tool_stack.pop();
            }
            None => {
                self.tool_stack.clear();
            }
        }
        self.sync_tool_stack_flag();
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn close_all_tools(&mut self, cmds: &mut Vec<RoutingCmd>) {
        self.stop_active_tool_ping(cmds);
        self.tool_stack.clear();
        self.state.active_tool = None;
        self.sync_tool_stack_flag();
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    // ---- Way selection & route actions ----

    pub fn set_way(&mut self, key: &str, way: PingWay, cmds: &mut Vec<RoutingCmd>) {
        let k = key.to_ascii_lowercase();
        if way == PingWay::Route {
            self.state.ways.remove(&k);
        } else {
            self.state.ways.insert(k, way);
        }
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn forget_way(&mut self, key: &str, cmds: &mut Vec<RoutingCmd>) {
        if self.state.ways.remove(&key.to_ascii_lowercase()).is_some() {
            cmds.push(RoutingCmd::EmitRoutingChanged);
        }
    }

    pub fn set_route(
        &mut self,
        ctx: &RoutingCtx<'_>,
        key: &str,
        hashes: &[String],
        learned_at: Option<i64>,
        cmds: &mut Vec<RoutingCmd>,
    ) -> bool {
        let k = key.to_ascii_lowercase();
        let Some(contact) = ctx.contacts.get(&k) else {
            return false;
        };
        let default_bytes = contact_hash_bytes(contact.out_path_len as i32, ctx.path_hash_mode);
        let Some(encoded) = encode_route(hashes, default_bytes) else {
            return false;
        };
        cmds.push(RoutingCmd::SetContactRoute {
            key: k.clone(),
            out_path_len: encoded.out_path_len,
            out_path_hex: encoded.out_path_hex,
            learned_at,
        });
        self.settle_ping(&k, hashes, cmds);
        true
    }

    pub fn forget_route(&mut self, key: &str, cmds: &mut Vec<RoutingCmd>) {
        let k = key.to_ascii_lowercase();
        self.clear_ping(&k, cmds);
        self.forget_discovery(&k, cmds);
        cmds.push(RoutingCmd::ResetContactPath { key: k });
    }

    pub fn stop_ping(&mut self, key: &str, cmds: &mut Vec<RoutingCmd>) {
        let k = key.to_ascii_lowercase();
        if self.ping_jobs.remove(&k).is_some() {
            cmds.push(RoutingCmd::CancelTimer {
                token: RoutingTimerToken::Ping(k.clone()),
            });
        }
        if let Some(p) = self.state.pings.get_mut(&k) {
            if p.running {
                p.running = false;
                p.stage = None;
                if let Some(s) = p.search.as_mut() {
                    s.trying = None;
                    s.done = true;
                }
                cmds.push(RoutingCmd::EmitRoutingChanged);
            }
        }
    }

    pub fn clear_ping(&mut self, key: &str, cmds: &mut Vec<RoutingCmd>) {
        let k = key.to_ascii_lowercase();
        self.stop_ping(&k, cmds);
        self.looks.remove(&k);
        if self.state.pings.remove(&k).is_some() {
            cmds.push(RoutingCmd::EmitRoutingChanged);
        }
    }

    pub fn settle_ping(&mut self, key: &str, relays: &[String], cmds: &mut Vec<RoutingCmd>) {
        let k = key.to_ascii_lowercase();
        let keep = self
            .state
            .pings
            .get(&k)
            .map(|p| {
                !p.running
                    && p.via
                        .as_deref()
                        .map(|v| same_relays(v, relays))
                        .unwrap_or(false)
            })
            .unwrap_or(false);
        if keep {
            if let Some(p) = self.state.pings.get_mut(&k) {
                p.via = None;
            }
            cmds.push(RoutingCmd::EmitRoutingChanged);
        } else {
            self.clear_ping(&k, cmds);
        }
    }

    pub fn settle_direct(&mut self, key: &str, cmds: &mut Vec<RoutingCmd>) {
        let k = key.to_ascii_lowercase();
        let dk = direct_key(&k);
        let dp = self
            .state
            .pings
            .get(&dk)
            .filter(|p| !p.running)
            .cloned();
        self.clear_ping(&k, cmds);
        if let Some(mut p) = dp {
            p.key = k.clone();
            self.state.pings.insert(k, p);
            cmds.push(RoutingCmd::EmitRoutingChanged);
        }
    }

    // ---- Quick Ping & Full Check State Machine ----

    pub fn ping_once(
        &mut self,
        ctx: &RoutingCtx<'_>,
        key: &str,
        direct: bool,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let k = key.to_ascii_lowercase();
        let id = if direct { direct_key(&k) } else { k.clone() };
        if self.state.pings.get(&id).map(|p| p.running).unwrap_or(false) {
            return;
        }
        self.stop_ping(&id, cmds);

        let prior = self.state.pings.get(&id).cloned();
        let mut p = PingState {
            key: id.clone(),
            chain: Vec::new(),
            target_in_chain: false,
            via: None,
            from: -1,
            runs: Vec::new(),
            running: true,
            stage: None,
            broken: None,
            search: None,
            error: None,
            at: now_ms,
            quick: true,
            why: None,
        };

        let Some(contact) = ctx.contacts.get(&k) else {
            p.running = false;
            p.error = Some("Этого контакта больше нет в радио.".to_string());
            self.state.pings.insert(id, p);
            cmds.push(RoutingCmd::EmitRoutingChanged);
            return;
        };

        if direct {
            if contact.kind != 2 {
                p.running = false;
                p.why = Some(QuickPingWhy::NoWay);
                self.state.pings.insert(id, p);
                cmds.push(RoutingCmd::EmitRoutingChanged);
                return;
            }
            let size = contact_hash_bytes(contact.out_path_len as i32, ctx.path_hash_mode);
            let target: String = k.chars().take(size * 2).collect();
            self.start_quick_on_path(p, prior.as_ref(), vec![target], true, now_ms, cmds);
            return;
        }

        // Check stored route first
        if let Some(relays) = contact_route(contact.out_path_len as i32, &contact.out_path) {
            let (chain, target_in_chain) = build_contact_chain(contact, relays, ctx.path_hash_mode);
            self.start_quick_on_path(p, prior.as_ref(), chain, target_in_chain, now_ms, cmds);
            return;
        }

        // Repeater without stored route -> ask radio for advert path first
        if contact.kind == 2 && ctx.status == SessionStatus::Ready {
            self.state.pings.insert(id.clone(), p);
            self.ping_jobs.insert(
                id.clone(),
                ActivePingJob {
                    key: id.clone(),
                    via: None,
                    heard: HashSet::new(),
                    phase: PingJobPhase::WaitingAdvertPath {
                        contact_key: k.clone(),
                        quick: true,
                    },
                    guard: 0,
                },
            );
            cmds.push(RoutingCmd::GetAdvertPath { key: k });
            cmds.push(RoutingCmd::SetTimer {
                token: RoutingTimerToken::Ping(id),
                millis: ADVERT_PATH_TIMEOUT_MS,
            });
            cmds.push(RoutingCmd::EmitRoutingChanged);
            return;
        }

        p.running = false;
        p.why = Some(QuickPingWhy::NoWay);
        self.state.pings.insert(id, p);
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    fn start_quick_on_path(
        &mut self,
        mut p: PingState,
        prior: Option<&PingState>,
        chain: Vec<String>,
        target_in_chain: bool,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let id = p.key.clone();
        p.chain = chain.clone();
        p.target_in_chain = target_in_chain;
        if chain.is_empty() {
            p.running = false;
            p.why = Some(QuickPingWhy::NothingBetween);
            self.state.pings.insert(id, p);
            cmds.push(RoutingCmd::EmitRoutingChanged);
            return;
        }
        if let Some(pr) = prior {
            if pr.quick && pr.error.is_none() && pr.why.is_none() && pr.chain == chain {
                let keep = QUICK_KEPT.saturating_sub(1);
                let start = pr.runs.len().saturating_sub(keep);
                p.runs = pr.runs[start..].to_vec();
            }
        }
        p.stage = Some(PingStage::Rounds);
        self.state.pings.insert(id.clone(), p);
        let mut job = ActivePingJob {
            key: id.clone(),
            via: None,
            heard: HashSet::new(),
            phase: PingJobPhase::WaitingGap {
                next: GapNext::Round { round_idx: 0 },
            },
            guard: 0,
        };
        self.send_trace_for_job(&mut job, chain, None, TraceCaller::Quick, now_ms, cmds);
        self.ping_jobs.insert(id, job);
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn ping(
        &mut self,
        ctx: &RoutingCtx<'_>,
        key: &str,
        via: Option<Vec<String>>,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let k = key.to_ascii_lowercase();
        self.stop_ping(&k, cmds);

        let mut p = PingState {
            key: k.clone(),
            chain: Vec::new(),
            target_in_chain: false,
            via: via.clone(),
            from: -1,
            runs: Vec::new(),
            running: true,
            stage: None,
            broken: None,
            search: None,
            error: None,
            at: now_ms,
            quick: false,
            why: None,
        };

        if let Some(direct_target) = direct_of(&k) {
            let direct_k = direct_target.to_string();
            let Some(c) = ctx.contacts.get(&direct_k).filter(|c| c.kind == 2) else {
                p.running = false;
                p.error = Some("Этого контакта больше нет в радио.".to_string());
                self.state.pings.insert(k, p);
                cmds.push(RoutingCmd::EmitRoutingChanged);
                return;
            };
            let size = contact_hash_bytes(c.out_path_len as i32, ctx.path_hash_mode);
            let target: String = direct_k.chars().take(size * 2).collect();
            self.start_full_rounds(p, vec![target], true, via, now_ms, cmds);
            return;
        }

        if let Some((from_k, to_k)) = span_ends(&k) {
            let contacts = Self::project_contacts(ctx);
            let g = self.build_graph(ctx, now_ms);
            let Some((chain, from_idx)) = span_path(
                &from_k,
                &to_k,
                &contacts,
                &g,
                ctx.path_hash_mode,
                &HashSet::new(),
                &HashMap::new(),
            ) else {
                p.running = false;
                p.error = Some(
                    "Из того, что слышит радио, их пока ничто не связывает. Кто кого слышит, радио узнаёт из пакетов, которые принимает.".to_string(),
                );
                self.state.pings.insert(k, p);
                cmds.push(RoutingCmd::EmitRoutingChanged);
                return;
            };
            p.from = from_idx as i32;
            self.start_full_rounds(p, chain, true, None, now_ms, cmds);
            return;
        }

        if let Some(ref draft) = via {
            let Some(c) = ctx.contacts.get(&k) else {
                p.running = false;
                p.error = Some("Этого контакта больше нет в радио.".to_string());
                self.state.pings.insert(k, p);
                cmds.push(RoutingCmd::EmitRoutingChanged);
                return;
            };
            let size = draft
                .first()
                .map(|s| s.len() / 2)
                .filter(|&n| (1..=4).contains(&n))
                .unwrap_or_else(|| contact_hash_bytes(c.out_path_len as i32, ctx.path_hash_mode));
            let mut chain: Vec<String> = draft.iter().map(|s| s.to_ascii_lowercase()).collect();
            let target_in_chain = c.kind == 2;
            if target_in_chain {
                chain.push(k.chars().take(size * 2).collect());
            }
            self.start_full_rounds(p, chain, target_in_chain, via, now_ms, cmds);
            return;
        }

        // Standard route check for contact
        let Some(c) = ctx.contacts.get(&k) else {
            // No contact -> try detour search (which will gracefully finish)
            self.state.pings.insert(k.clone(), p);
            let mut job = ActivePingJob {
                key: k.clone(),
                via: None,
                heard: HashSet::new(),
                phase: PingJobPhase::WaitingGap {
                    next: GapNext::DetourNext,
                },
                guard: 0,
            };
            self.start_detour_search(ctx, &mut job, None, now_ms, cmds);
            if self.state.pings.get(&k).map(|x| x.running).unwrap_or(false) {
                self.ping_jobs.insert(k, job);
            }
            cmds.push(RoutingCmd::EmitRoutingChanged);
            return;
        };

        if let Some(relays) = contact_route(c.out_path_len as i32, &c.out_path) {
            let (chain, target_in_chain) = build_contact_chain(c, relays, ctx.path_hash_mode);
            self.start_full_rounds(p, chain, target_in_chain, None, now_ms, cmds);
            return;
        }

        if c.kind == 2 && ctx.status == SessionStatus::Ready {
            self.state.pings.insert(k.clone(), p);
            self.ping_jobs.insert(
                k.clone(),
                ActivePingJob {
                    key: k.clone(),
                    via: None,
                    heard: HashSet::new(),
                    phase: PingJobPhase::WaitingAdvertPath {
                        contact_key: k.clone(),
                        quick: false,
                    },
                    guard: 0,
                },
            );
            cmds.push(RoutingCmd::GetAdvertPath { key: k.clone() });
            cmds.push(RoutingCmd::SetTimer {
                token: RoutingTimerToken::Ping(k),
                millis: ADVERT_PATH_TIMEOUT_MS,
            });
            cmds.push(RoutingCmd::EmitRoutingChanged);
            return;
        }

        // Unknown route -> straight to detour search
        self.state.pings.insert(k.clone(), p);
        let mut job = ActivePingJob {
            key: k.clone(),
            via: None,
            heard: HashSet::new(),
            phase: PingJobPhase::WaitingGap {
                next: GapNext::DetourNext,
            },
            guard: 0,
        };
        self.start_detour_search(ctx, &mut job, None, now_ms, cmds);
        if self.state.pings.get(&k).map(|x| x.running).unwrap_or(false) {
            self.ping_jobs.insert(k, job);
        }
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    fn start_full_rounds(
        &mut self,
        mut p: PingState,
        chain: Vec<String>,
        target_in_chain: bool,
        via: Option<Vec<String>>,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let k = p.key.clone();
        p.chain = chain.clone();
        p.target_in_chain = target_in_chain;
        if chain.is_empty() {
            p.running = false;
            p.error = Some("Слышно напрямую: между вами проверять некого.".to_string());
            self.state.pings.insert(k, p);
            cmds.push(RoutingCmd::EmitRoutingChanged);
            return;
        }
        p.stage = Some(PingStage::Rounds);
        self.state.pings.insert(k.clone(), p);
        let mut job = ActivePingJob {
            key: k.clone(),
            via,
            heard: HashSet::new(),
            phase: PingJobPhase::WaitingGap {
                next: GapNext::Round { round_idx: 0 },
            },
            guard: 0,
        };
        self.send_trace_for_job(
            &mut job,
            chain,
            None,
            TraceCaller::Round { round_idx: 0 },
            now_ms,
            cmds,
        );
        self.ping_jobs.insert(k, job);
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn find_way_round(
        &mut self,
        ctx: &RoutingCtx<'_>,
        key: &str,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let k = key.to_ascii_lowercase();
        let prior = self.state.pings.get(&k).cloned();
        if prior.as_ref().map(|p| p.running).unwrap_or(false) {
            return;
        }
        let Some(mut p) = prior else {
            self.ping(ctx, &k, None, now_ms, cmds);
            return;
        };
        if !p.quick {
            self.ping(ctx, &k, None, now_ms, cmds);
            return;
        }
        self.stop_ping(&k, cmds);
        p.quick = false;
        p.why = None;
        p.running = true;
        p.error = None;
        p.broken = None;
        p.search = None;
        p.at = now_ms;
        let has_chain = !p.chain.is_empty();
        self.state.pings.insert(k.clone(), p);

        let mut job = ActivePingJob {
            key: k.clone(),
            via: None,
            heard: HashSet::new(),
            phase: PingJobPhase::WaitingGap {
                next: GapNext::DetourNext,
            },
            guard: 0,
        };
        if has_chain {
            self.start_locate_break(ctx, &mut job, now_ms, cmds);
        } else {
            self.start_detour_search(ctx, &mut job, None, now_ms, cmds);
        }
        if self.state.pings.get(&k).map(|x| x.running).unwrap_or(false) {
            self.ping_jobs.insert(k, job);
        }
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn keep_looking(
        &mut self,
        ctx: &RoutingCtx<'_>,
        key: &str,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let k = key.to_ascii_lowercase();
        let can = self
            .state
            .pings
            .get(&k)
            .map(|p| !p.running && p.search.as_ref().map(|s| !s.found).unwrap_or(false))
            .unwrap_or(false);
        if !can || !self.looks.contains_key(&k) {
            return;
        }
        if let Some(look) = self.looks.get_mut(&k) {
            for v in look.doubt.values_mut() {
                *v = (*v * 2.5).min(1.0);
            }
            look.round += 1;
        }
        if let Some(p) = self.state.pings.get_mut(&k) {
            p.running = true;
            p.error = None;
            p.stage = Some(PingStage::Search);
            if let Some(s) = p.search.as_mut() {
                s.total = s.tries.len() + TRIES;
                s.done = false;
            }
        }
        let mut job = ActivePingJob {
            key: k.clone(),
            via: None,
            heard: self
                .looks
                .get(&k)
                .map(|l| l.heard.clone())
                .unwrap_or_default(),
            phase: PingJobPhase::WaitingGap {
                next: GapNext::DetourNext,
            },
            guard: 0,
        };
        self.advance_detour_search(ctx, &mut job, now_ms, cmds);
        if self.state.pings.get(&k).map(|x| x.running).unwrap_or(false) {
            self.ping_jobs.insert(k, job);
        }
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn undo_found(
        &mut self,
        ctx: &RoutingCtx<'_>,
        key: &str,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let k = key.to_ascii_lowercase();
        let Some(before) = self
            .state
            .pings
            .get(&k)
            .and_then(|p| p.search.as_ref())
            .and_then(|s| s.before.clone())
        else {
            return;
        };
        if let Some(ref relays) = before.relays {
            if before.by_hand {
                self.set_route(ctx, &k, relays, None, cmds);
            } else {
                self.set_route(ctx, &k, relays, before.since, cmds);
            }
        } else {
            cmds.push(RoutingCmd::ResetContactPath { key: k.clone() });
        }
        self.clear_ping(&k, cmds);
    }

    // ---- Trace dispatch & response handling ----

    fn send_trace_for_job(
        &mut self,
        job: &mut ActivePingJob,
        chain: Vec<String>,
        back: Option<Vec<String>>,
        caller: TraceCaller,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) -> bool {
        if chain.is_empty() {
            return false;
        }
        let home: Vec<String> = match back.as_ref() {
            Some(b) => b.clone(),
            None => chain[..chain.len().saturating_sub(1)]
                .iter()
                .rev()
                .cloned()
                .collect(),
        };
        let mut all_hops = Vec::with_capacity(chain.len() + home.len());
        all_hops.extend(chain.iter().cloned());
        all_hops.extend(home);

        let shortest_bytes = all_hops
            .iter()
            .map(|h| h.len() / 2)
            .min()
            .unwrap_or(1)
            .max(1);
        let size_bytes = if shortest_bytes >= 4 {
            4
        } else if shortest_bytes >= 2 {
            2
        } else {
            1
        };
        let flags: u8 = match size_bytes {
            4 => 2,
            2 => 1,
            _ => 0,
        };
        let hex_len = size_bytes * 2;
        let mut path_hex = String::with_capacity(all_hops.len() * hex_len);
        for h in &all_hops {
            let clean = h.to_ascii_lowercase();
            path_hex.push_str(&clean[..hex_len.min(clean.len())]);
        }
        let Some(path_bytes) = hex_to_bytes(&path_hex) else {
            return false;
        };

        let tag = self.next_tag(now_ms);
        let timeout_ms = TRACE_TIMEOUT_BASE_MS + (all_hops.len() as u64) * TRACE_PER_HOP_MS;
        job.phase = PingJobPhase::WaitingTrace {
            expected_tag: tag,
            started_ms: now_ms,
            all_hops,
            chain,
            back,
            caller,
        };
        cmds.push(RoutingCmd::SendTrace {
            tag,
            path_bytes,
            flags,
        });
        cmds.push(RoutingCmd::SetTimer {
            token: RoutingTimerToken::Ping(job.key.clone()),
            millis: timeout_ms,
        });
        true
    }

    pub fn on_advert_path(
        &mut self,
        ctx: &RoutingCtx<'_>,
        rec: &AdvertPathRecord,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let rec_key = rec.key.to_ascii_lowercase();
        let matching_job_key = self
            .ping_jobs
            .iter()
            .find_map(|(jk, j)| match &j.phase {
                PingJobPhase::WaitingAdvertPath { contact_key, .. } if contact_key == &rec_key => {
                    Some(jk.clone())
                }
                _ => None,
            });
        let Some(job_key) = matching_job_key else {
            return;
        };
        cmds.push(RoutingCmd::CancelTimer {
            token: RoutingTimerToken::Ping(job_key.clone()),
        });
        self.resolve_waiting_advert_path(ctx, &job_key, Some(rec), now_ms, cmds);
    }

    fn resolve_waiting_advert_path(
        &mut self,
        ctx: &RoutingCtx<'_>,
        job_key: &str,
        rec: Option<&AdvertPathRecord>,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let Some(job) = self.ping_jobs.remove(job_key) else {
            return;
        };
        let PingJobPhase::WaitingAdvertPath { contact_key, quick } = job.phase else {
            return;
        };
        let Some(contact) = ctx.contacts.get(&contact_key) else {
            self.finish_ping_with_error(job_key, "Этого контакта больше нет в радио.", cmds);
            return;
        };
        let adv = rec.or_else(|| ctx.advert_paths.get(&contact_key));
        let relays = adv
            .filter(|a| a.path_len != 0xFF)
            .and_then(|a| contact_route(a.path_len as i32, &a.path))
            .map(|mut v| {
                v.reverse();
                v
            });

        let Some(relays) = relays else {
            if quick {
                if let Some(p) = self.state.pings.get_mut(job_key) {
                    p.running = false;
                    p.why = Some(QuickPingWhy::NoWay);
                }
                cmds.push(RoutingCmd::EmitRoutingChanged);
            } else {
                let mut next_job = ActivePingJob {
                    key: job_key.to_string(),
                    via: None,
                    heard: HashSet::new(),
                    phase: PingJobPhase::WaitingGap {
                        next: GapNext::DetourNext,
                    },
                    guard: 0,
                };
                self.start_detour_search(ctx, &mut next_job, None, now_ms, cmds);
                if self
                    .state
                    .pings
                    .get(job_key)
                    .map(|x| x.running)
                    .unwrap_or(false)
                {
                    self.ping_jobs.insert(job_key.to_string(), next_job);
                }
                cmds.push(RoutingCmd::EmitRoutingChanged);
            }
            return;
        };

        let (chain, target_in_chain) = build_contact_chain(contact, relays, ctx.path_hash_mode);
        let Some(p) = self.state.pings.remove(job_key) else {
            return;
        };
        if quick {
            self.start_quick_on_path(p, None, chain, target_in_chain, now_ms, cmds);
        } else {
            self.start_full_rounds(p, chain, target_in_chain, None, now_ms, cmds);
        }
    }

    pub fn on_trace(
        &mut self,
        ctx: &RoutingCtx<'_>,
        rec: &TraceRecord,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let matching_key = self
            .ping_jobs
            .iter()
            .find_map(|(jk, j)| match &j.phase {
                PingJobPhase::WaitingTrace {
                    expected_tag,
                    started_ms,
                    ..
                } if *expected_tag == rec.tag && rec.at_ms >= started_ms - 500 => {
                    Some(jk.clone())
                }
                _ => None,
            });
        let Some(job_key) = matching_key else {
            return;
        };
        cmds.push(RoutingCmd::CancelTimer {
            token: RoutingTimerToken::Ping(job_key.clone()),
        });
        self.handle_trace_outcome(ctx, &job_key, Some(rec), now_ms, cmds);
    }

    fn handle_trace_outcome(
        &mut self,
        ctx: &RoutingCtx<'_>,
        job_key: &str,
        rec: Option<&TraceRecord>,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let Some(mut job) = self.ping_jobs.remove(job_key) else {
            return;
        };
        let PingJobPhase::WaitingTrace {
            started_ms,
            all_hops,
            chain,
            back,
            caller,
            ..
        } = job.phase.clone()
        else {
            return;
        };

        // Record successful trace legs into link book & heard set
        let reply = rec.map(|r| {
            let rtt_ms = r
                .rtt_ms
                .map(|v| v as i64)
                .unwrap_or_else(|| (now_ms - started_ms).max(1));
            self.link_book.note_trace(&all_hops, &r.snrs, now_ms);
            self.maybe_persist_book(now_ms, cmds);
            let contacts = Self::project_contacts(ctx);
            let mut resolver = Resolver::new(&contacts);
            for leg in meshcore_domain::routing::traced_legs(&all_hops, &r.snrs) {
                let a = resolver.resolve(&leg.from);
                let b = resolver.resolve(&leg.to);
                let id = link_id(&a, &b);
                job.heard.insert(id.clone());
                if let Some(look) = self.looks.get_mut(&job.key) {
                    look.heard.insert(id);
                }
            }
            (rtt_ms, r.snrs.clone())
        });

        match caller {
            TraceCaller::Quick => {
                let run = match reply {
                    Some((rtt_ms, snrs)) => PingRun {
                        ok: true,
                        rtt_ms: Some(rtt_ms),
                        legs: trace_legs(&snrs, chain.len()),
                    },
                    None => PingRun {
                        ok: false,
                        rtt_ms: None,
                        legs: Vec::new(),
                    },
                };
                if let Some(p) = self.state.pings.get_mut(&job.key) {
                    p.runs.push(run);
                    p.running = false;
                    p.stage = None;
                }
                cmds.push(RoutingCmd::EmitRoutingChanged);
            }
            TraceCaller::Round { round_idx } => {
                let run = match reply {
                    Some((rtt_ms, snrs)) => PingRun {
                        ok: true,
                        rtt_ms: Some(rtt_ms),
                        legs: trace_legs(&snrs, chain.len()),
                    },
                    None => PingRun {
                        ok: false,
                        rtt_ms: None,
                        legs: Vec::new(),
                    },
                };
                let (early_stop, any_ok) = {
                    let Some(p) = self.state.pings.get_mut(&job.key) else {
                        return;
                    };
                    p.runs.push(run);
                    let early = round_idx == 1 && !p.runs[0].ok && !p.runs[1].ok;
                    let any_ok = p.runs.iter().any(|r| r.ok);
                    (early, any_ok)
                };
                if !early_stop && round_idx + 1 < ROUNDS {
                    job.phase = PingJobPhase::WaitingGap {
                        next: GapNext::Round {
                            round_idx: round_idx + 1,
                        },
                    };
                    cmds.push(RoutingCmd::SetTimer {
                        token: RoutingTimerToken::Ping(job.key.clone()),
                        millis: GAP_MS,
                    });
                    self.ping_jobs.insert(job.key.clone(), job);
                    cmds.push(RoutingCmd::EmitRoutingChanged);
                    return;
                }
                if any_ok {
                    self.finish_ping(&job.key, cmds);
                    return;
                }
                // All failed -> binary search break location
                self.start_locate_break(ctx, &mut job, now_ms, cmds);
                if self
                    .state
                    .pings
                    .get(&job.key)
                    .map(|x| x.running)
                    .unwrap_or(false)
                {
                    self.ping_jobs.insert(job.key.clone(), job);
                }
                cmds.push(RoutingCmd::EmitRoutingChanged);
            }
            TraceCaller::Locate {
                mut lo,
                mut hi,
                mid,
                attempt,
            } => {
                let ok = reply.is_some();
                if !ok && attempt == 0 {
                    // Retry same mid once after GAP_MS
                    job.phase = PingJobPhase::WaitingGap {
                        next: GapNext::Locate {
                            lo,
                            hi,
                            mid,
                            attempt: 1,
                        },
                    };
                    cmds.push(RoutingCmd::SetTimer {
                        token: RoutingTimerToken::Ping(job.key.clone()),
                        millis: GAP_MS,
                    });
                    self.ping_jobs.insert(job.key.clone(), job);
                    return;
                }
                if ok {
                    lo = mid;
                } else {
                    hi = mid;
                }
                if hi - lo > 1 {
                    let next_mid = (lo + hi) / 2;
                    job.phase = PingJobPhase::WaitingGap {
                        next: GapNext::Locate {
                            lo,
                            hi,
                            mid: next_mid,
                            attempt: 0,
                        },
                    };
                    cmds.push(RoutingCmd::SetTimer {
                        token: RoutingTimerToken::Ping(job.key.clone()),
                        millis: GAP_MS,
                    });
                    self.ping_jobs.insert(job.key.clone(), job);
                    return;
                }
                // Break pinpointed at `lo`
                self.record_located_break(ctx, &mut job, lo, now_ms, cmds);
                if self
                    .state
                    .pings
                    .get(&job.key)
                    .map(|x| x.running)
                    .unwrap_or(false)
                {
                    self.ping_jobs.insert(job.key.clone(), job);
                }
                cmds.push(RoutingCmd::EmitRoutingChanged);
            }
            TraceCaller::Detour {
                out_hashes,
                back_hashes,
                plan_from,
                relays_itself,
                size_bytes,
                loop_nodes,
            } => {
                if let Some((rtt_ms, snrs)) = reply {
                    let legs = if back_hashes.is_none() {
                        trace_legs(&snrs, out_hashes.len())
                    } else {
                        out_hashes
                            .iter()
                            .enumerate()
                            .filter_map(|(j, _)| {
                                snrs.get(j).map(|&s| MeasuredLeg {
                                    out_snr: s,
                                    back_snr: None,
                                })
                            })
                            .collect()
                    };

                    let mut before: Option<RouteBefore> = None;
                    if span_ends(&job.key).is_none() {
                        let policy = Self::project_policy(ctx);
                        if let Some(c) = ctx.contacts.get(&job.key) {
                            let rc = RoutingContact {
                                public_key: c.public_key.clone(),
                                name: c.name.clone(),
                                node_type: c.kind,
                                out_path_len: c.out_path_len as i32,
                                out_path: c.out_path.clone(),
                                path_since: c.path_since,
                                lat: c.lat,
                                lon: c.lon,
                                last_advert: c.last_advert,
                            };
                            if !is_flood_pinned(&rc.public_key, &policy) {
                                let by_hand = is_route_set_by_hand(&rc, &policy);
                                before = Some(RouteBefore {
                                    relays: contact_route(rc.out_path_len, &rc.out_path),
                                    since: rc.path_since,
                                    by_hand,
                                });
                                if by_hand {
                                    cmds.push(RoutingCmd::UseLearnedRoutes {
                                        key: job.key.clone(),
                                    });
                                }
                                let new_relays = if relays_itself {
                                    &out_hashes[..out_hashes.len().saturating_sub(1)]
                                } else {
                                    &out_hashes[..]
                                };
                                if let Some(encoded) = encode_route(new_relays, size_bytes) {
                                    cmds.push(RoutingCmd::SetContactRoute {
                                        key: job.key.clone(),
                                        out_path_len: encoded.out_path_len,
                                        out_path_hex: encoded.out_path_hex,
                                        learned_at: Some(now_ms),
                                    });
                                }
                            }
                        }
                    }

                    if let Some(p) = self.state.pings.get_mut(&job.key) {
                        p.chain = out_hashes;
                        p.target_in_chain = relays_itself;
                        p.from = plan_from;
                        p.runs = vec![PingRun {
                            ok: true,
                            rtt_ms: Some(rtt_ms),
                            legs,
                        }];
                        if let Some(s) = p.search.as_mut() {
                            s.tries.push(true);
                            s.trying = None;
                            s.found = true;
                            s.back = back_hashes;
                            s.before = before;
                            s.done = true;
                        }
                        p.running = false;
                        p.stage = None;
                    }
                    cmds.push(RoutingCmd::EmitRoutingChanged);
                    return;
                }

                // Failed attempt
                if let Some(p) = self.state.pings.get_mut(&job.key) {
                    if let Some(s) = p.search.as_mut() {
                        s.tries.push(false);
                        s.trying = None;
                        if !s.tried.iter().any(|t| t == &out_hashes) {
                            s.tried.push(out_hashes);
                        }
                    }
                }
                if let Some(look) = self.looks.get_mut(&job.key) {
                    doubt_loop(look, &loop_nodes);
                }
                let _ = back;
                let (tries_len, total_tries) = self
                    .state
                    .pings
                    .get(&job.key)
                    .and_then(|p| p.search.as_ref())
                    .map(|s| (s.tries.len(), s.total))
                    .unwrap_or((0, 0));
                if tries_len >= total_tries || job.guard >= TRIES * 3 {
                    self.finish_ping(&job.key, cmds);
                } else {
                    job.phase = PingJobPhase::WaitingGap {
                        next: GapNext::DetourNext,
                    };
                    cmds.push(RoutingCmd::SetTimer {
                        token: RoutingTimerToken::Ping(job.key.clone()),
                        millis: GAP_MS,
                    });
                    self.ping_jobs.insert(job.key.clone(), job);
                    cmds.push(RoutingCmd::EmitRoutingChanged);
                }
            }
        }
    }

    fn start_locate_break(
        &mut self,
        ctx: &RoutingCtx<'_>,
        job: &mut ActivePingJob,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let chain_len = self
            .state
            .pings
            .get(&job.key)
            .map(|p| p.chain.len())
            .unwrap_or(0);
        if let Some(p) = self.state.pings.get_mut(&job.key) {
            p.stage = Some(PingStage::Locate);
        }
        if chain_len <= 1 {
            self.record_located_break(ctx, job, 0, now_ms, cmds);
            return;
        }
        let mid = chain_len / 2;
        job.phase = PingJobPhase::WaitingGap {
            next: GapNext::Locate {
                lo: 0,
                hi: chain_len,
                mid,
                attempt: 0,
            },
        };
        cmds.push(RoutingCmd::SetTimer {
            token: RoutingTimerToken::Ping(job.key.clone()),
            millis: GAP_MS,
        });
    }

    fn record_located_break(
        &mut self,
        ctx: &RoutingCtx<'_>,
        job: &mut ActivePingJob,
        at: usize,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let broken = {
            let Some(p) = self.state.pings.get_mut(&job.key) else {
                return;
            };
            let b = PingBroken {
                chain: p.chain.clone(),
                at,
            };
            p.broken = Some(b.clone());
            b
        };
        if let Some(target_hop) = broken.chain.get(at) {
            let from_node = if at == 0 {
                SELF_NODE.to_string()
            } else {
                broken.chain[at - 1].to_ascii_lowercase()
            };
            self.link_book
                .note_lost(&from_node, &target_hop.to_ascii_lowercase(), now_ms);
            self.maybe_persist_book(now_ms, cmds);
        }
        if job.via.is_some() || direct_of(&job.key).is_some() {
            self.finish_ping(&job.key, cmds);
            return;
        }
        self.start_detour_search(ctx, job, Some(&broken), now_ms, cmds);
    }

    fn start_detour_search(
        &mut self,
        ctx: &RoutingCtx<'_>,
        job: &mut ActivePingJob,
        broken: Option<&PingBroken>,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let contacts = Self::project_contacts(ctx);
        let mut resolver = Resolver::new(&contacts);
        let mut look = LookState::new(job.heard.clone());
        if let Some(b) = broken {
            if let Some(hop) = b.chain.get(b.at) {
                let a = if b.at == 0 {
                    SELF_NODE.to_string()
                } else {
                    resolver.resolve(&b.chain[b.at - 1])
                };
                let target = resolver.resolve(hop);
                look.avoid.insert(link_id(&a, &target));
                look.avoid.insert(link_id(&target, &a));
            }
        }
        self.looks.insert(job.key.clone(), look);
        if let Some(p) = self.state.pings.get_mut(&job.key) {
            p.stage = Some(PingStage::Search);
            p.search = Some(SearchState {
                total: TRIES,
                tries: Vec::new(),
                tried: Vec::new(),
                trying: None,
                back: None,
                found: false,
                before: None,
                done: false,
            });
        }
        job.guard = 0;
        self.advance_detour_search(ctx, job, now_ms, cmds);
    }

    fn advance_detour_search(
        &mut self,
        ctx: &RoutingCtx<'_>,
        job: &mut ActivePingJob,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let span = span_ends(&job.key);
        let contact = if span.is_none() {
            ctx.contacts.get(&job.key)
        } else {
            None
        };
        if span.is_none() && contact.is_none() {
            self.finish_ping(&job.key, cmds);
            return;
        }

        let relays_itself = span.is_some() || contact.map(|c| c.kind == 2).unwrap_or(false);
        let size_bytes = contact_hash_bytes(
            contact.map(|c| c.out_path_len as i32).unwrap_or(0xFF),
            ctx.path_hash_mode,
        );
        let contacts = Self::project_contacts(ctx);
        let mut resolver = Resolver::new(&contacts);
        let g = self.build_graph(ctx, now_ms);

        loop {
            let (tries_len, total_tries) = self
                .state
                .pings
                .get(&job.key)
                .and_then(|p| p.search.as_ref())
                .map(|s| (s.tries.len(), s.total))
                .unwrap_or((0, 0));
            if tries_len >= total_tries || job.guard >= TRIES * 3 {
                self.finish_ping(&job.key, cmds);
                return;
            }
            job.guard += 1;

            let Some(look) = self.looks.get_mut(&job.key) else {
                self.finish_ping(&job.key, cmds);
                return;
            };

            let mut plan_out: Option<Vec<String>> = None;
            let mut plan_back: Option<Vec<String>> = None;
            let mut out_hashes: Option<Vec<String>> = None;
            let mut plan_from: i32 = -1;

            if let Some((ref from_k, ref to_k)) = span {
                if let Some((found_hashes, from_idx)) = span_path(
                    from_k,
                    to_k,
                    &contacts,
                    &g,
                    ctx.path_hash_mode,
                    &look.avoid,
                    &look.doubt,
                ) {
                    let resolved_out: Vec<String> =
                        found_hashes.iter().map(|h| resolver.resolve(h)).collect();
                    out_hashes = Some(found_hashes);
                    plan_out = Some(resolved_out);
                    plan_from = from_idx as i32;
                }
            } else if let Some(planned) =
                plan_way(&g, &job.key, relays_itself, &look.avoid, &look.doubt)
            {
                out_hashes = hashes_of_nodes(&planned.out, size_bytes);
                plan_out = Some(planned.out);
                plan_back = planned.back;
            }

            let Some(plan_out_nodes) = plan_out else {
                self.finish_ping(&job.key, cmds);
                return;
            };

            let back_hashes = plan_back
                .as_deref()
                .and_then(|b| hashes_of_nodes(b, size_bytes));
            let mut loop_nodes = Vec::with_capacity(plan_out_nodes.len() * 2 + 2);
            loop_nodes.push(SELF_NODE.to_string());
            loop_nodes.extend(plan_out_nodes.iter().cloned());
            if let Some(ref b) = plan_back {
                loop_nodes.extend(b.iter().cloned());
            } else if plan_out_nodes.len() > 1 {
                loop_nodes.extend(
                    plan_out_nodes[..plan_out_nodes.len() - 1]
                        .iter()
                        .rev()
                        .cloned(),
                );
            }
            loop_nodes.push(SELF_NODE.to_string());

            let way_key = format!(
                "{}|{}",
                out_hashes
                    .as_deref()
                    .map(|v| v.join(" "))
                    .unwrap_or_default(),
                back_hashes
                    .as_deref()
                    .map(|v| v.join(" "))
                    .unwrap_or_default()
            );
            let already_tried = look.tried.get(&way_key).copied().unwrap_or(0);
            if out_hashes.is_none()
                || (plan_back.is_some() && back_hashes.is_none())
                || already_tried >= look.round
            {
                doubt_loop(look, &loop_nodes);
                continue;
            }
            let out_h = out_hashes.unwrap();
            let back_len = back_hashes
                .as_ref()
                .map(|b| b.len())
                .unwrap_or_else(|| out_h.len().saturating_sub(1));
            if out_h.len() + back_len > 63 {
                self.finish_ping(&job.key, cmds);
                return;
            }

            *look.tried.entry(way_key).or_insert(0) += 1;
            if let Some(p) = self.state.pings.get_mut(&job.key) {
                if let Some(s) = p.search.as_mut() {
                    s.trying = Some(out_h.clone());
                }
            }

            let caller = TraceCaller::Detour {
                out_hashes: out_h.clone(),
                back_hashes: back_hashes.clone(),
                plan_from,
                relays_itself,
                size_bytes,
                loop_nodes,
            };
            self.send_trace_for_job(job, out_h, back_hashes, caller, now_ms, cmds);
            return;
        }
    }

    fn finish_ping(&mut self, key: &str, cmds: &mut Vec<RoutingCmd>) {
        self.ping_jobs.remove(key);
        cmds.push(RoutingCmd::CancelTimer {
            token: RoutingTimerToken::Ping(key.to_string()),
        });
        if let Some(p) = self.state.pings.get_mut(key) {
            p.running = false;
            p.stage = None;
            if let Some(s) = p.search.as_mut() {
                s.trying = None;
                s.done = true;
            }
        }
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    fn finish_ping_with_error(&mut self, key: &str, msg: &str, cmds: &mut Vec<RoutingCmd>) {
        self.ping_jobs.remove(key);
        cmds.push(RoutingCmd::CancelTimer {
            token: RoutingTimerToken::Ping(key.to_string()),
        });
        if let Some(p) = self.state.pings.get_mut(key) {
            p.running = false;
            p.stage = None;
            p.error = Some(msg.to_string());
        }
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    // ---- Flood Path Discovery ----

    pub fn discover(
        &mut self,
        ctx: &RoutingCtx<'_>,
        key: &str,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let k = key.to_ascii_lowercase();
        if self
            .state
            .discoveries
            .get(&k)
            .map(|d| d.running)
            .unwrap_or(false)
        {
            return;
        }
        let policy = Self::project_policy(ctx);
        let before = ctx.contacts.get(&k).and_then(|c| {
            let held = contact_route(c.out_path_len as i32, &c.out_path)?;
            let rc = RoutingContact {
                public_key: c.public_key.clone(),
                name: c.name.clone(),
                node_type: c.kind,
                out_path_len: c.out_path_len as i32,
                out_path: c.out_path.clone(),
                path_since: c.path_since,
                lat: c.lat,
                lon: c.lon,
                last_advert: c.last_advert,
            };
            Some(RouteBefore {
                relays: Some(held),
                since: c.path_since,
                by_hand: is_route_set_by_hand(&rc, &policy),
            })
        });
        self.state.discoveries.insert(
            k.clone(),
            DiscoveryState {
                key: k.clone(),
                running: true,
                at: now_ms,
                out_relays: Vec::new(),
                back_relays: Vec::new(),
                changed: false,
                kept: false,
                before,
                silent: false,
                waited_s: 0,
                took_ms: None,
                error: None,
                found: false,
            },
        );
        self.discovery_jobs.insert(
            k.clone(),
            ActiveDiscoveryJob {
                started_ms: now_ms,
            },
        );
        cmds.push(RoutingCmd::SendPathDiscovery { key: k.clone() });
        cmds.push(RoutingCmd::SetTimer {
            token: RoutingTimerToken::Discovery(k),
            millis: DISCOVERY_TIMEOUT_MS,
        });
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn on_path_discovery(
        &mut self,
        rec: &PathDiscoveryRecord,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let k = rec.key.to_ascii_lowercase();
        let Some(job) = self.discovery_jobs.remove(&k) else {
            return;
        };
        cmds.push(RoutingCmd::CancelTimer {
            token: RoutingTimerToken::Discovery(k.clone()),
        });
        let out_relays = contact_route(rec.out_path_len as i32, &rec.out_path).unwrap_or_default();
        let back_relays = contact_route(rec.in_path_len as i32, &rec.in_path).unwrap_or_default();
        if rec.changed && rec.kept {
            self.clear_ping(&k, cmds);
        }
        if let Some(d) = self.state.discoveries.get_mut(&k) {
            d.running = false;
            d.found = true;
            d.out_relays = out_relays;
            d.back_relays = back_relays;
            d.changed = rec.changed;
            d.kept = rec.kept;
            d.took_ms = Some((now_ms - job.started_ms).max(1));
        }
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn undo_discovery(
        &mut self,
        ctx: &RoutingCtx<'_>,
        key: &str,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let k = key.to_ascii_lowercase();
        let Some(d) = self.state.discoveries.get(&k).cloned() else {
            return;
        };
        if !d.found || !d.kept {
            return;
        }
        if let Some(relays) = d.before.as_ref().and_then(|b| b.relays.as_ref()) {
            let since = d.before.as_ref().and_then(|b| b.since);
            self.set_route(ctx, &k, relays, since, cmds);
        } else {
            cmds.push(RoutingCmd::ResetContactPath { key: k.clone() });
        }
        self.forget_discovery(&k, cmds);
    }

    pub fn forget_discovery(&mut self, key: &str, cmds: &mut Vec<RoutingCmd>) {
        let k = key.to_ascii_lowercase();
        if self.discovery_jobs.remove(&k).is_some() {
            cmds.push(RoutingCmd::CancelTimer {
                token: RoutingTimerToken::Discovery(k.clone()),
            });
        }
        if self.state.discoveries.remove(&k).is_some() {
            cmds.push(RoutingCmd::EmitRoutingChanged);
        }
    }

    // ---- Ping by Message ----

    pub fn ping_by_message(&mut self, key: &str, now_ms: i64, cmds: &mut Vec<RoutingCmd>) {
        let k = key.to_ascii_lowercase();
        if self
            .state
            .message_pings
            .get(&k)
            .map(|m| m.running)
            .unwrap_or(false)
        {
            return;
        }
        self.state.message_pings.insert(
            k.clone(),
            MessagePingState {
                key: k.clone(),
                at: now_ms,
                running: true,
                ok: false,
                ms: None,
                error: None,
                try_no: 1,
                tries: 1,
            },
        );
        self.message_ping_jobs.insert(
            k.clone(),
            ActiveMessagePingJob {
                key: k.clone(),
                started_ms: now_ms,
                msg_id: None,
            },
        );
        cmds.push(RoutingCmd::SendDirectMessage {
            key: k.clone(),
            text: "Проверка связи".to_string(),
        });
        cmds.push(RoutingCmd::SetTimer {
            token: RoutingTimerToken::MessagePing(k),
            millis: MESSAGE_PING_TIMEOUT_MS,
        });
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn bind_message_ping_id(&mut self, key: &str, msg_id: String) {
        let k = key.to_ascii_lowercase();
        if let Some(job) = self.message_ping_jobs.get_mut(&k) {
            job.msg_id = Some(msg_id);
        }
    }

    pub fn on_message_retry_progress(
        &mut self,
        conversation: &str,
        msg_id: &str,
        try_no: u32,
        tries: u32,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let Some(k) = conversation.strip_prefix("c:") else {
            return;
        };
        let matches = self
            .message_ping_jobs
            .get(k)
            .map(|j| j.msg_id.as_deref() == Some(msg_id) || j.msg_id.is_none())
            .unwrap_or(false);
        if !matches {
            return;
        }
        if let Some(mp) = self.state.message_pings.get_mut(k) {
            if mp.running && (mp.try_no != try_no || mp.tries != tries) {
                mp.try_no = try_no;
                mp.tries = tries.max(try_no);
                cmds.push(RoutingCmd::EmitRoutingChanged);
            }
        }
    }

    pub fn on_message_status(
        &mut self,
        conversation: &str,
        msg_id: &str,
        status: MessageStatus,
        more_retries: bool,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let finished = match status {
            MessageStatus::Delivered => true,
            MessageStatus::Failed | MessageStatus::Unconfirmed | MessageStatus::Unheard => {
                !more_retries
            }
            _ => false,
        };
        if !finished {
            return;
        }
        let Some(k) = conversation.strip_prefix("c:") else {
            return;
        };
        let matches = self
            .message_ping_jobs
            .get(k)
            .map(|j| j.msg_id.as_deref() == Some(msg_id) || j.msg_id.is_none())
            .unwrap_or(false);
        if !matches {
            return;
        }
        let Some(job) = self.message_ping_jobs.remove(k) else {
            return;
        };
        cmds.push(RoutingCmd::CancelTimer {
            token: RoutingTimerToken::MessagePing(job.key.clone()),
        });
        let ok = status == MessageStatus::Delivered;
        let (prev_try_no, prev_tries) = self
            .state
            .message_pings
            .get(&job.key)
            .map(|m| (m.try_no, m.tries))
            .unwrap_or((1, 1));
        self.state.message_pings.insert(
            job.key.clone(),
            MessagePingState {
                key: job.key,
                at: job.started_ms,
                running: false,
                ok,
                ms: if ok {
                    Some((now_ms - job.started_ms).max(1))
                } else {
                    None
                },
                error: if ok {
                    None
                } else {
                    Some("Сообщением · не дошло".to_string())
                },
                try_no: prev_try_no,
                tries: prev_tries,
            },
        );
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    // ---- Paginated Neighbours Fetch ----

    pub fn fetch_all_neighbours(
        &mut self,
        ctx: &RoutingCtx<'_>,
        key: &str,
        force: bool,
        _now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let k = key.to_ascii_lowercase();
        if self
            .state
            .neighbour_fetches
            .get(&k)
            .map(|f| f.running)
            .unwrap_or(false)
        {
            return;
        }
        if ctx.status != SessionStatus::Ready {
            self.state.neighbour_fetches.insert(
                k.clone(),
                NeighbourFetchState {
                    key: k,
                    running: false,
                    silent: false,
                    error: Some("Радио не подключено".to_string()),
                },
            );
            cmds.push(RoutingCmd::EmitRoutingChanged);
            return;
        }
        let offset = if force {
            0
        } else {
            ctx.node_neighbours.get(&k).map(|v| v.len()).unwrap_or(0)
        };
        self.state.neighbour_fetches.insert(
            k.clone(),
            NeighbourFetchState {
                key: k.clone(),
                running: true,
                silent: false,
                error: None,
            },
        );
        self.neighbour_jobs.insert(
            k.clone(),
            ActiveNeighbourFetchJob {
                offset,
                waiting_gap: false,
            },
        );
        cmds.push(RoutingCmd::SendNeighboursReq {
            key: k.clone(),
            count: NEIGHBOURS_PAGE,
            offset: offset as u16,
        });
        cmds.push(RoutingCmd::SetTimer {
            token: RoutingTimerToken::Neighbour(k),
            millis: NEIGHBOUR_PAGE_TIMEOUT_MS,
        });
        cmds.push(RoutingCmd::EmitRoutingChanged);
    }

    pub fn on_neighbours_page(
        &mut self,
        key: &str,
        count_now: usize,
        total: usize,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        let k = key.to_ascii_lowercase();
        let Some(job) = self.neighbour_jobs.get_mut(&k) else {
            return;
        };
        cmds.push(RoutingCmd::CancelTimer {
            token: RoutingTimerToken::Neighbour(k.clone()),
        });
        if count_now >= total || count_now <= job.offset {
            self.neighbour_jobs.remove(&k);
            self.state.neighbour_fetches.insert(
                k.clone(),
                NeighbourFetchState {
                    key: k,
                    running: false,
                    silent: false,
                    error: None,
                },
            );
            cmds.push(RoutingCmd::EmitRoutingChanged);
            return;
        }
        job.offset = count_now;
        job.waiting_gap = true;
        cmds.push(RoutingCmd::SetTimer {
            token: RoutingTimerToken::Neighbour(k),
            millis: NEIGHBOUR_PAGE_GAP_MS,
        });
    }

    // ---- Timer callback ----

    pub fn on_timer(
        &mut self,
        ctx: &RoutingCtx<'_>,
        token: RoutingTimerToken,
        now_ms: i64,
        cmds: &mut Vec<RoutingCmd>,
    ) {
        match token {
            RoutingTimerToken::Ping(k) => {
                let phase = self.ping_jobs.get(&k).map(|j| j.phase.clone());
                match phase {
                    Some(PingJobPhase::WaitingAdvertPath { .. }) => {
                        self.resolve_waiting_advert_path(ctx, &k, None, now_ms, cmds);
                    }
                    Some(PingJobPhase::WaitingTrace { .. }) => {
                        self.handle_trace_outcome(ctx, &k, None, now_ms, cmds);
                    }
                    Some(PingJobPhase::WaitingGap { next }) => {
                        let Some(mut job) = self.ping_jobs.remove(&k) else {
                            return;
                        };
                        match next {
                            GapNext::Round { round_idx } => {
                                let chain = self
                                    .state
                                    .pings
                                    .get(&k)
                                    .map(|p| p.chain.clone())
                                    .unwrap_or_default();
                                self.send_trace_for_job(
                                    &mut job,
                                    chain,
                                    None,
                                    TraceCaller::Round { round_idx },
                                    now_ms,
                                    cmds,
                                );
                                self.ping_jobs.insert(k, job);
                            }
                            GapNext::Locate {
                                lo,
                                hi,
                                mid,
                                attempt,
                            } => {
                                let chain: Vec<String> = self
                                    .state
                                    .pings
                                    .get(&k)
                                    .map(|p| p.chain.iter().take(mid).cloned().collect())
                                    .unwrap_or_default();
                                self.send_trace_for_job(
                                    &mut job,
                                    chain,
                                    None,
                                    TraceCaller::Locate {
                                        lo,
                                        hi,
                                        mid,
                                        attempt,
                                    },
                                    now_ms,
                                    cmds,
                                );
                                self.ping_jobs.insert(k, job);
                            }
                            GapNext::DetourNext => {
                                self.advance_detour_search(ctx, &mut job, now_ms, cmds);
                                if self.state.pings.get(&k).map(|x| x.running).unwrap_or(false) {
                                    self.ping_jobs.insert(k, job);
                                }
                                cmds.push(RoutingCmd::EmitRoutingChanged);
                            }
                        }
                    }
                    None => {}
                }
            }
            RoutingTimerToken::Discovery(k) => {
                let Some(job) = self.discovery_jobs.remove(&k) else {
                    return;
                };
                let waited_s = ((now_ms - job.started_ms) / 1000).max(1) as u32;
                if let Some(d) = self.state.discoveries.get_mut(&k) {
                    d.running = false;
                    d.silent = true;
                    d.waited_s = waited_s;
                    d.error = Some("Нет ответа".to_string());
                }
                cmds.push(RoutingCmd::EmitRoutingChanged);
            }
            RoutingTimerToken::MessagePing(k) => {
                let Some(job) = self.message_ping_jobs.remove(&k) else {
                    return;
                };
                let (prev_try_no, prev_tries) = self
                    .state
                    .message_pings
                    .get(&k)
                    .map(|m| (m.try_no, m.tries))
                    .unwrap_or((1, 1));
                self.state.message_pings.insert(
                    k.clone(),
                    MessagePingState {
                        key: k,
                        at: job.started_ms,
                        running: false,
                        ok: false,
                        ms: None,
                        error: Some("Сообщением · не дошло".to_string()),
                        try_no: prev_try_no,
                        tries: prev_tries,
                    },
                );
                cmds.push(RoutingCmd::EmitRoutingChanged);
            }
            RoutingTimerToken::Neighbour(k) => {
                let Some(job) = self.neighbour_jobs.get_mut(&k) else {
                    return;
                };
                if job.waiting_gap {
                    job.waiting_gap = false;
                    let offset = job.offset;
                    if ctx.status != SessionStatus::Ready {
                        self.neighbour_jobs.remove(&k);
                        self.state.neighbour_fetches.insert(
                            k.clone(),
                            NeighbourFetchState {
                                key: k,
                                running: false,
                                silent: false,
                                error: Some("Радио не подключено".to_string()),
                            },
                        );
                        cmds.push(RoutingCmd::EmitRoutingChanged);
                        return;
                    }
                    cmds.push(RoutingCmd::SendNeighboursReq {
                        key: k.clone(),
                        count: NEIGHBOURS_PAGE,
                        offset: offset as u16,
                    });
                    cmds.push(RoutingCmd::SetTimer {
                        token: RoutingTimerToken::Neighbour(k),
                        millis: NEIGHBOUR_PAGE_TIMEOUT_MS,
                    });
                } else {
                    self.neighbour_jobs.remove(&k);
                    self.state.neighbour_fetches.insert(
                        k.clone(),
                        NeighbourFetchState {
                            key: k,
                            running: false,
                            silent: true,
                            error: Some("Нет ответа".to_string()),
                        },
                    );
                    cmds.push(RoutingCmd::EmitRoutingChanged);
                }
            }
        }
    }
}

fn build_contact_chain(
    contact: &ContactRecord,
    relays: Vec<String>,
    default_path_hash_mode: Option<u8>,
) -> (Vec<String>, bool) {
    let size = relays
        .first()
        .map(|s| s.len() / 2)
        .filter(|&n| (1..=4).contains(&n))
        .unwrap_or_else(|| contact_hash_bytes(contact.out_path_len as i32, default_path_hash_mode));
    let target_in_chain = contact.kind == 2;
    let mut chain = relays;
    if target_in_chain {
        chain.push(
            contact
                .public_key
                .to_ascii_lowercase()
                .chars()
                .take(size * 2)
                .collect(),
        );
    }
    (chain, target_in_chain)
}

fn doubt_loop(look: &mut LookState, loop_nodes: &[String]) {
    let links = way_links(loop_nodes);
    let suspects: Vec<String> = links
        .iter()
        .filter(|id| !look.heard.contains(*id))
        .cloned()
        .collect();
    let targets = if suspects.is_empty() { &links } else { &suspects };
    for id in targets {
        let entry = look.doubt.entry(id.clone()).or_insert(1.0);
        *entry *= 0.3;
    }
}

fn hex_to_bytes(hex: &str) -> Option<Vec<u8>> {
    if hex.len() % 2 != 0 {
        return None;
    }
    let bytes = hex.as_bytes();
    let mut out = Vec::with_capacity(bytes.len() / 2);
    for pair in bytes.chunks_exact(2) {
        let hi = (pair[0] as char).to_digit(16)?;
        let lo = (pair[1] as char).to_digit(16)?;
        out.push(((hi << 4) | lo) as u8);
    }
    Some(out)
}
