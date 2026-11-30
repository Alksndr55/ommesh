//! Pure sans-IO routing codec, passive link graph, Dijkstra detour planner,
//! repeater ranking, and map overlay computation.

pub mod codec;
pub mod link_graph;
pub mod overlay;

pub use codec::{
    candidates_of_hash, contact_hash_bytes, contact_hops, contact_of_prefix, contact_route,
    current_route_mode, distance_km, effective_reset_after_min, encode_route, format_distance_ru,
    has_valid_position, is_conversation_type, is_flood_pinned, is_route_set_by_hand, km_to_place,
    lost_in_a_row, name_of_hash, neighbour_rows, newest_way, passes_neighbour_filter, place_to_km,
    relay_of, route_expires_at_ms, route_signature, same_relays, scale_km, snr_quality, trace_legs,
    within_distance, EncodedRoute, MeasuredLeg, NeighbourFilter, NeighbourInfo, NeighbourRow,
    NeighbourSort, PingWay, RouteMode, RoutingContact, RoutingPolicyConfig, RoutingPolicyEntry,
    SignalQuality, NEIGHBOUR_STALE_S,
};
pub use link_graph::{
    find_way, hash_of_node, hashes_of_nodes, is_unresolved, link_chance, link_id, plan_way,
    relay_choices, snr_chance, span_path, traced_legs, unresolved, way_links, LinkBook, LinkEntry,
    LinkGraph, PlannedWay, RelayChoice, RelayChoices, Resolver, TracedLeg, WayOptions, KEEP_MS,
    MAX_LINKS, SELF_NODE,
};
pub use overlay::{
    compute_active_map_overlay, compute_direct_overlay, compute_discovery_overlay,
    compute_edit_overlay, compute_neighbours_overlay, compute_route_overlay, compute_span_overlay,
    contact_los_end, direct_key, direct_of, quality_to_tone, self_los_end, shown_relays, span_ends,
    span_key, DiscoveryState, HandleKind, LatLon, LineMark, LineTone, LosEnd, MapHandle,
    MapOverlay, MapRing, MapTail, MeshRoutingTool, MessagePingState, NeighbourFetchState,
    OverlayLine, PingBroken, PingRun, PingStage, PingState, QuickPingWhy, RouteBefore,
    RoutingUiSnapshot, SearchState, SelfEndInfo,
};

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::{BTreeMap, HashMap, HashSet};

    fn make_contact(
        prefix: &str,
        name: &str,
        node_type: u8,
        out_path_len: i32,
        out_path: &str,
        lat: f64,
        lon: f64,
    ) -> RoutingContact {
        let mut key = prefix.to_ascii_lowercase();
        while key.len() < 64 {
            key.push('0');
        }
        RoutingContact {
            public_key: key,
            name: name.to_string(),
            node_type,
            out_path_len,
            out_path: out_path.to_string(),
            path_since: None,
            lat,
            lon,
            last_advert: 1_700_000_000,
        }
    }

    #[test]
    fn codec_roundtrip_1_2_3_byte_and_direct() {
        assert_eq!(contact_route(0xFF, ""), None);
        assert_eq!(contact_route(0, ""), Some(vec![]));
        assert_eq!(
            contact_route(2, "aa110000"),
            Some(vec!["aa".into(), "11".into()])
        );
        assert_eq!(
            contact_route((1 << 6) | 2, "aabbccdd0000"),
            Some(vec!["aabb".into(), "ccdd".into()])
        );
        assert_eq!(
            contact_route((2 << 6) | 1, "1122330000"),
            Some(vec!["112233".into()])
        );

        let enc = encode_route(&["AA11".into(), "bb22".into()], 1).unwrap();
        assert_eq!(enc.out_path_len, (1 << 6) | 2);
        assert_eq!(enc.out_path_hex.len(), 128);
        assert!(enc.out_path_hex.starts_with("aa11bb22"));
        assert!(encode_route(&["aa".into(), "bbcc".into()], 1).is_none());
        assert!(encode_route(&["zz".into()], 1).is_none());

        // 0-hop direct routes always encode as out_path_len = 0x00 regardless of hash mode,
        // and route_signature normalizes 0x00 / 0x40 / 0x80 to "0:".
        for mode_bytes in [1usize, 2, 3] {
            let direct = encode_route(&[], mode_bytes).unwrap();
            assert_eq!(direct.out_path_len, 0);
            assert_eq!(direct.out_path_hex.len(), 128);
            assert!(direct.out_path_hex.bytes().all(|b| b == b'0'));
        }
        assert_eq!(route_signature(0x00, ""), "0:");
        assert_eq!(route_signature(0x40, ""), "0:");
        assert_eq!(route_signature(0x80, ""), "0:");
        assert_eq!(route_signature(0xFF, ""), "none");
        // Non-ASCII strings must never panic in route_signature or contact_route.
        let _ = route_signature(1, "🔥");
        let _ = contact_route(1, "🔥");
    }

    #[test]
    fn trace_legs_pairs_outbound_and_return() {
        let legs = trace_legs(&[6.0, 2.0, -3.0, -1.0, 4.0, 5.0], 3);
        assert_eq!(legs.len(), 3);
        assert_eq!(legs[0], MeasuredLeg { out_snr: 6.0, back_snr: Some(5.0) });
        assert_eq!(legs[1], MeasuredLeg { out_snr: 2.0, back_snr: Some(4.0) });
        assert_eq!(legs[2], MeasuredLeg { out_snr: -3.0, back_snr: Some(-1.0) });
        assert_eq!(legs[2].worse_snr(), -3.0);
    }

    #[test]
    fn link_graph_finds_detour_and_ranks_relays() {
        let r_a = make_contact("aa01", "Rep A", 2, 0xFF, "", 55.75, 37.61);
        let r_b = make_contact("bb02", "Rep B", 2, 0xFF, "", 55.76, 37.65);
        let r_c = make_contact("cc03", "Rep C", 2, 0xFF, "", 55.78, 37.66);
        let dest = make_contact("dd04", "Bob", 1, 0xFF, "", 55.79, 37.68);
        let contacts = vec![r_a.clone(), r_b.clone(), r_c.clone(), dest.clone()];

        let now = 1_700_000_000_000i64;
        let mut book = LinkBook::new();
        book.note_leg(SELF_NODE, &r_a.public_key, 8.0, now - 10_000);
        book.note_leg(&r_a.public_key, &dest.public_key, 7.0, now - 10_000);
        book.note_leg(SELF_NODE, &r_b.public_key, 5.0, now - 10_000);
        book.note_leg(&r_b.public_key, &r_c.public_key, 4.0, now - 10_000);
        book.note_leg(&r_c.public_key, &dest.public_key, 4.0, now - 10_000);

        let g = LinkGraph::build(&book, &contacts, &BTreeMap::new(), &BTreeMap::new(), now);
        let best = plan_way(&g, &dest.public_key, false, &HashSet::new(), &HashMap::new()).unwrap();
        assert_eq!(best.out, vec![r_a.public_key.clone()]);

        let mut avoid = HashSet::new();
        avoid.insert(link_id(SELF_NODE, &r_a.public_key));
        let detour = plan_way(&g, &dest.public_key, false, &avoid, &HashMap::new()).unwrap();
        assert_eq!(detour.out, vec![r_b.public_key.clone(), r_c.public_key.clone()]);

        let choices = relay_choices(&contacts, &g, SELF_NODE, &dest.public_key, &[], "", 1);
        assert_eq!(choices.near.len(), 2);
        assert_eq!(choices.near[0].key, r_a.public_key);
        assert_eq!(choices.near[1].key, r_b.public_key);
        assert_eq!(choices.rest.len(), 1);
        assert_eq!(choices.rest[0].key, r_c.public_key);
    }

    #[test]
    fn overlays_handle_off_map_relays_and_neighbour_filters() {
        let rep_map = make_contact("aa01", "Tower", 2, 0xFF, "", 55.76, 37.62);
        let rep_no_pos = make_contact("bb02", "Hidden", 2, 0xFF, "", 0.0, 0.0);
        let bob = make_contact("cc03", "Bob", 1, 2, "aa01bb02", 55.80, 37.70);
        // 1-byte hashes:
        let bob_1b = make_contact("cc03", "Bob", 1, 2, "aabb", 55.80, 37.70);
        let rep_ok = make_contact("dd04", "North", 2, 0xFF, "", 55.79, 37.65);
        let contacts = vec![rep_map.clone(), rep_no_pos.clone(), bob_1b.clone(), rep_ok.clone()];
        let me = SelfEndInfo {
            name: "Me".into(),
            lat: 55.75,
            lon: 37.60,
        };

        let ov = compute_route_overlay(&bob.public_key, Some(&me), &contacts, None, true);
        assert_eq!(ov.lines.len(), 2);
        assert_eq!(ov.lines[1].note.as_deref(), Some("через Hidden"));
        assert!(!ov.lines[1].tappable);
        assert_eq!(ov.handles.iter().filter(|h| h.kind == HandleKind::Hop).count(), 1);

        let neighs = vec![
            NeighbourInfo { prefix_hex: "dd04".into(), snr: 4.5, heard_secs_ago: 120 },
            NeighbourInfo { prefix_hex: "cc03".into(), snr: -7.5, heard_secs_ago: 90_000 },
        ];
        let filt = NeighbourFilter {
            min_snr: Some(0.0),
            from_km: 0.0,
            to_km: Some(25.0),
            recent: true,
        };
        let nov = compute_neighbours_overlay(
            &rep_map.public_key,
            None,
            &filt,
            &contacts,
            &neighs,
            1_700_000_000_000,
            false,
            1_700_000_000_000,
        );
        assert_eq!(nov.rings.len(), 1);
        assert_eq!(nov.lines.len(), 1);
        assert_eq!(nov.lines[0].neighbour_key.as_deref(), Some(rep_ok.public_key.as_str()));
    }

    #[test]
    fn benchmark_domain_routing_speed_and_memory() {
        let now = 1_700_000_000_000i64;
        // Build a realistic large mesh: 200 nodes (80 repeaters + 120 users), ~1200 radio links
        let mut contacts = Vec::with_capacity(200);
        for i in 0..200u32 {
            let prefix = format!("{:04x}", i + 1);
            let node_type = if i < 80 { 2 } else { 1 };
            contacts.push(make_contact(
                &prefix,
                &format!("Node-{i}"),
                node_type,
                0xFF,
                "",
                55.5 + (i as f64) * 0.003,
                37.4 + ((i * 7) % 100) as f64 * 0.004,
            ));
        }

        let mut book = LinkBook::new();
        for i in 0..80usize {
            if i < 6 {
                book.note_leg(SELF_NODE, &contacts[i].public_key, 6.0 - i as f64, now - 60_000);
            }
            for step in [1usize, 3, 7, 11, 17, 23] {
                let j = (i + step) % 80;
                book.note_leg(
                    &contacts[i].public_key,
                    &contacts[j].public_key,
                    4.0 - ((i + j) % 12) as f64,
                    now - 120_000,
                );
            }
        }
        for u in 80..200usize {
            for r in [u % 80, (u * 3) % 80, (u * 7) % 80] {
                book.note_leg(
                    &contacts[r].public_key,
                    &contacts[u].public_key,
                    2.5,
                    now - 30_000,
                );
            }
        }

        let t0 = std::time::Instant::now();
        let g = LinkGraph::build(&book, &contacts, &BTreeMap::new(), &BTreeMap::new(), now);
        let build_us = t0.elapsed().as_micros();

        let target = &contacts[199].public_key;
        let avoid = HashSet::new();
        let doubt = HashMap::new();
        let t1 = std::time::Instant::now();
        let mut found_hops = 0usize;
        for _ in 0..100 {
            let p = plan_way(&g, target, false, &avoid, &doubt).unwrap();
            found_hops = p.out.len();
        }
        let plan_avg_us = t1.elapsed().as_micros() as f64 / 100.0;

        let t2 = std::time::Instant::now();
        for _ in 0..100 {
            let _ = relay_choices(&contacts, &g, SELF_NODE, target, &[], "", 1);
        }
        let pick_avg_us = t2.elapsed().as_micros() as f64 / 100.0;

        let me = SelfEndInfo { name: "Me".into(), lat: 55.75, lon: 37.60 };
        let t3 = std::time::Instant::now();
        for _ in 0..100 {
            let _ = compute_route_overlay(target, Some(&me), &contacts, None, true);
        }
        let ov_avg_us = t3.elapsed().as_micros() as f64 / 100.0;

        assert!(found_hops >= 1);
        eprintln!(
            "[BENCH meshcore-domain] 200 nodes, {} book links ({} KB), graph {} nodes / {} edges ({} KB) | build={}us | plan_way={:.1}us | relay_choices={:.1}us | overlay={:.1}us",
            book.len(),
            book.approx_heap_bytes() / 1024,
            g.node_count(),
            g.edge_count(),
            g.approx_heap_bytes() / 1024,
            build_us,
            plan_avg_us,
            pick_avg_us,
            ov_avg_us
        );
    }
}
