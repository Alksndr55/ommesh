//! Shared node filtering, sorting, and silent-node hiding rules matched 1-to-1 with `apps/web/src/lib/nodeOrder.ts`.

use serde::{Deserialize, Serialize};

use crate::los::distance_m;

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
    pub lat: f64,
    pub lon: f64,
    pub out_path_len: u8,
    pub logged_in: bool,
}

impl<'a> NodeSortItem<'a> {
    pub fn is_favourite(&self) -> bool {
        (self.flags & FLAG_FAVOURITE) != 0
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
    let cutoff = silent_days
        .filter(|&d| d > 0)
        .map(|d| now_secs.saturating_sub(d.saturating_mul(86_400)));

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
        if let Some(min_ts) = cutoff {
            // Keep favourites and managed ("yours") nodes even when silent.
            if q.is_empty()
                && !item.is_favourite()
                && !item.logged_in
                && item.last_advert > 0
                && item.last_advert < min_ts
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
            NodeSort::Heard => b.last_advert.cmp(&a.last_advert),
            NodeSort::Name => a.name.to_lowercase().cmp(&b.name.to_lowercase()),
            NodeSort::Nearest => dist_of(a).total_cmp(&dist_of(b)),
            NodeSort::Relays => {
                let ah = a.hops().unwrap_or(255);
                let bh = b.hops().unwrap_or(255);
                ah.cmp(&bh)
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
                lat: 55.01,
                lon: 73.01,
                out_path_len: 0,
                logged_in: false,
            },
            NodeSortItem {
                public_key: "33",
                name: "FavOld",
                kind: 1,
                flags: FLAG_FAVOURITE,
                last_advert: 100,
                lat: 57.0,
                lon: 73.0,
                out_path_len: 0xff,
                logged_in: false,
            },
            NodeSortItem {
                public_key: "44",
                name: "Silent",
                kind: 1,
                flags: 0,
                last_advert: 100,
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
        assert_eq!(vis, vec![2, 1, 0]); // FavOld first, then Near, then Far
    }
}
