//! Shared node filtering, sorting, and silent-node hiding rules matched 1-to-1 with `apps/web/src/lib/nodeOrder.ts`.

use serde::{Deserialize, Serialize};

use crate::los::distance_m;
use crate::tidy::{contact_heard_at_ms, contact_last_word_ms, DAY_MS};

pub const FLAG_FAVOURITE: u8 = 0x01;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum NodeFilter {
    #[default]
    All,
    People,
    Repeaters,
    Rooms,
    Sensors,
    Favourites,
    Yours,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum NodeSort {
    #[default]
    Heard,
    Name,
    Nearest,
    Relays,
}

#[derive(Clone, Debug)]
pub struct NodeSortItem<'a> {
    pub public_key: &'a str,
    pub name: &'a str,
    pub kind: u8,
    pub flags: u8,
    pub last_advert: u32,
    pub last_mod: u32,
    pub last_heard_at_ms: Option<i64>,
    pub lat: f64,
    pub lon: f64,
    pub out_path_len: u8,
    pub logged_in: bool,
}

impl<'a> NodeSortItem<'a> {
    pub fn is_favourite(&self) -> bool {
        (self.flags & FLAG_FAVOURITE) != 0
    }

    pub fn is_node_type(&self) -> bool {
        matches!(self.kind, 2 | 3 | 4)
    }

    /// Canonical `heard_at` in ms (`tidy::contact_heard_at_ms`): clamps sender's fast clock
    /// by local radio's `last_mod` and honours direct `last_heard_at_ms` observations.
    pub fn heard_at_ms(&self) -> i64 {
        contact_heard_at_ms(self.last_advert, self.last_mod, self.last_heard_at_ms)
    }

    /// Canonical `last_word` in ms (`tidy::contact_last_word_ms`): uses local radio `last_mod`
    /// and `last_heard_at_ms`, never trusting a slow remote advert clock.
    pub fn last_word_ms(&self, now_ms: i64) -> i64 {
        contact_last_word_ms(
            self.last_advert,
            self.last_mod,
            self.last_heard_at_ms,
            now_ms,
        )
    }

    pub fn has_position(&self) -> bool {
        self.lat.abs() > 1e-5 || self.lon.abs() > 1e-5
    }

    pub fn hops(&self) -> Option<u8> {
        if self.out_path_len == 0xff {
            None
        } else {
            Some(self.out_path_len & 0x3f)
        }
    }
}

pub fn matches_filter(item: &NodeSortItem<'_>, filter: NodeFilter) -> bool {
    match filter {
        NodeFilter::All => true,
        NodeFilter::People => item.kind == 1,
        NodeFilter::Repeaters => item.kind == 2,
        NodeFilter::Rooms => item.kind == 3,
        NodeFilter::Sensors => item.kind == 4,
        NodeFilter::Favourites => item.is_favourite(),
        NodeFilter::Yours => item.logged_in,
    }
}

/// Filters and orders node indices according to `filter`, `sort`, `favourites_first`, `query`,
/// `silent_days` cutoff, and `self_pos`. Returns `(visible_indices, hidden_silent_count)`.
pub fn filter_and_sort_nodes(
    items: &[NodeSortItem<'_>],
    filter: NodeFilter,
    sort: NodeSort,
    favourites_first: bool,
    query: &str,
    silent_days: Option<u32>,
    now_secs: u32,
    self_pos: Option<(f64, f64)>,
) -> (Vec<usize>, usize) {
    let q = query.trim().to_lowercase();
    let now_ms = i64::from(now_secs) * 1000;
    let silent_span_ms = silent_days
        .filter(|&d| d > 0)
        .map(|d| i64::from(d).saturating_mul(DAY_MS));

    let mut visible = Vec::new();
    let mut hidden_silent = 0usize;

    for (idx, item) in items.iter().enumerate() {
        if !matches_filter(item, filter) {
            continue;
        }
        if !q.is_empty()
            && !item.name.to_lowercase().contains(&q)
            && !item.public_key.to_lowercase().contains(&q)
        {
            continue;
        }
        if let Some(span_ms) = silent_span_ms {
            // Keep people (kind == 1), favourites, and managed ("yours") nodes even when silent.
            if q.is_empty()
                && item.is_node_type()
                && !item.is_favourite()
                && !item.logged_in
                && now_ms.saturating_sub(item.last_word_ms(now_ms)) >= span_ms
            {
                hidden_silent += 1;
                continue;
            }
        }
        visible.push(idx);
    }

    let dist_of = |item: &NodeSortItem<'_>| -> f64 {
        match self_pos {
            Some((slat, slon)) if item.has_position() => distance_m(slat, slon, item.lat, item.lon),
            _ => f64::INFINITY,
        }
    };

    visible.sort_by(|&ai, &bi| {
        let a = &items[ai];
        let b = &items[bi];
        if favourites_first {
            let fav_ord = b.is_favourite().cmp(&a.is_favourite());
            if fav_ord != std::cmp::Ordering::Equal {
                return fav_ord;
            }
        }
        let primary = match sort {
            NodeSort::Heard => b.heard_at_ms().cmp(&a.heard_at_ms()),
            NodeSort::Name => a.name.to_lowercase().cmp(&b.name.to_lowercase()),
            NodeSort::Nearest => dist_of(a)
                .total_cmp(&dist_of(b))
                .then_with(|| b.heard_at_ms().cmp(&a.heard_at_ms())),
            NodeSort::Relays => {
                let ah = a.hops().unwrap_or(255);
                let bh = b.hops().unwrap_or(255);
                ah.cmp(&bh).then_with(|| b.heard_at_ms().cmp(&a.heard_at_ms()))
            }
        };
        primary
            .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
            .then_with(|| a.public_key.cmp(b.public_key))
    });

    (visible, hidden_silent)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sorts_by_nearest_and_respects_favourites_and_silent_days() {
        let items = vec![
            NodeSortItem {
                public_key: "11",
                name: "Far",
                kind: 2,
                flags: 0,
                last_advert: 1_000_000,
                last_mod: 1_000_000,
                last_heard_at_ms: None,
                lat: 56.0,
                lon: 73.0,
                out_path_len: 1,
                logged_in: false,
            },
            NodeSortItem {
                public_key: "22",
                name: "Near",
                kind: 2,
                flags: 0,
                last_advert: 900_000,
                last_mod: 900_000,
                last_heard_at_ms: None,
                lat: 55.01,
                lon: 73.01,
                out_path_len: 0,
                logged_in: false,
            },
            NodeSortItem {
                public_key: "33",
                name: "FavOld",
                kind: 2,
                flags: FLAG_FAVOURITE,
                last_advert: 100,
                last_mod: 100,
                last_heard_at_ms: None,
                lat: 57.0,
                lon: 73.0,
                out_path_len: 0xff,
                logged_in: false,
            },
            NodeSortItem {
                public_key: "44",
                name: "SilentRepeater",
                kind: 2,
                flags: 0,
                last_advert: 100,
                last_mod: 100,
                last_heard_at_ms: None,
                lat: 0.0,
                lon: 0.0,
                out_path_len: 0xff,
                logged_in: false,
            },
            NodeSortItem {
                public_key: "55",
                name: "SilentPerson",
                kind: 1,
                flags: 0,
                last_advert: 100,
                last_mod: 100,
                last_heard_at_ms: None,
                lat: 0.0,
                lon: 0.0,
                out_path_len: 0xff,
                logged_in: false,
            },
        ];
        let (vis, silent) = filter_and_sort_nodes(
            &items,
            NodeFilter::All,
            NodeSort::Nearest,
            true,
            "",
            Some(7),
            1_000_100,
            Some((55.0, 73.0)),
        );
        assert_eq!(silent, 1);
        assert_eq!(vis, vec![2, 1, 0, 4]); // FavOld first, then Near, then Far, then SilentPerson (unplaced, people are never hidden)
    }

    #[test]
    fn clamps_fast_clock_advert_by_last_mod_for_sorting_and_silent_hiding() {
        let now = 1_750_000_000;
        let items = vec![
            NodeSortItem {
                public_key: "11",
                name: "FastClockOld",
                kind: 2,
                flags: 0,
                last_advert: now + 86_400 * 30, // clock 30 days ahead
                last_mod: now - 86_400 * 10,    // actually heard 10 days ago
                last_heard_at_ms: None,
                lat: 0.0,
                lon: 0.0,
                out_path_len: 0xff,
                logged_in: false,
            },
            NodeSortItem {
                public_key: "22",
                name: "FastClockRecent",
                kind: 2,
                flags: 0,
                last_advert: now + 3_600, // clock 1 hour ahead
                last_mod: now - 3_000,    // actually heard 50 min ago
                last_heard_at_ms: None,
                lat: 0.0,
                lon: 0.0,
                out_path_len: 0xff,
                logged_in: false,
            },
            NodeSortItem {
                public_key: "33",
                name: "AccurateFresh",
                kind: 2,
                flags: 0,
                last_advert: now - 120, // heard 2 min ago
                last_mod: now - 120,
                last_heard_at_ms: None,
                lat: 0.0,
                lon: 0.0,
                out_path_len: 0xff,
                logged_in: false,
            },
        ];

        // Without silent hiding: AccurateFresh (2m) > FastClockRecent (50m) > FastClockOld (10d)
        let (vis, silent) = filter_and_sort_nodes(
            &items,
            NodeFilter::All,
            NodeSort::Heard,
            false,
            "",
            None,
            now,
            None,
        );
        assert_eq!(silent, 0);
        assert_eq!(vis, vec![2, 1, 0]);

        // With 7-day silent hiding: FastClockOld (last_mod 10d ago) is hidden despite future last_advert.
        let (vis7, silent7) = filter_and_sort_nodes(
            &items,
            NodeFilter::All,
            NodeSort::Heard,
            false,
            "",
            Some(7),
            now,
            None,
        );
        assert_eq!(silent7, 1);
        assert_eq!(vis7, vec![2, 1]);
    }
}
