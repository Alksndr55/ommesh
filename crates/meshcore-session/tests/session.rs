use meshcore_protocol::bytes::ByteWriter;
use meshcore_protocol::codes::*;
use meshcore_session::{
    channel_conversation, contact_conversation, MeshSession, MessageDirection, MessageStatus,
    SessionEffect, SessionStatus,
};

fn build_self_info(name: &str, pub_key: &[u8; 32]) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(RESP_SELF_INFO)
        .u8(ADV_TYPE_CHAT)
        .i8(20)
        .i8(22)
        .bytes(pub_key)
        .i32(55_000_000)
        .i32(73_000_000)
        .u8(0)
        .u8(0)
        .u8(0)
        .u8(0)
        .u32(869_525)
        .u32(250_000)
        .u8(11)
        .u8(5)
        .string(name);
    w.into_bytes()
}

fn build_device_info(max_channels: u8) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(RESP_DEVICE_INFO)
        .u8(8) // firmware_ver_code
        .u8(50) // max_contacts / 2 -> 100
        .u8(max_channels)
        .u32(123456)
        .fixed_string("2026-11-20", 12)
        .fixed_string("Heltec V4", 40)
        .fixed_string("v1.18.0", 20);
    w.into_bytes()
}

fn build_contact_frame(code: u8, name: &str, pub_key: &[u8; 32], kind: u8) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(code)
        .bytes(pub_key)
        .u8(kind)
        .u8(0)
        .u8(OUT_PATH_UNKNOWN)
        .zeros(MAX_PATH_SIZE)
        .fixed_string(name, 32)
        .u32(1_730_000_000)
        .i32(55_010_000)
        .i32(73_020_000)
        .u32(1_730_000_010);
    w.into_bytes()
}

fn build_channel_info(index: u8, name: &str, secret: &[u8; 16]) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(RESP_CHANNEL_INFO)
        .u8(index)
        .fixed_string(name, 32)
        .bytes(secret);
    w.into_bytes()
}

fn build_batt(mv: u16) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(RESP_BATT_AND_STORAGE).u16(mv).u32(12).u32(512);
    w.into_bytes()
}

fn sent_frames(effects: &[SessionEffect]) -> Vec<(u64, Vec<u8>)> {
    effects
        .iter()
        .filter_map(|e| match e {
            SessionEffect::SendFrame { write_id, bytes } => Some((*write_id, bytes.clone())),
            _ => None,
        })
        .collect()
}

fn ack_writes(session: &mut MeshSession, effects: &[SessionEffect], now_ms: i64) -> Vec<SessionEffect> {
    let mut out = Vec::new();
    for (write_id, _) in sent_frames(effects) {
        out.extend(session.on_write_done(write_id, true, None, now_ms));
    }
    out
}

fn complete_handshake(session: &mut MeshSession, now_ms: i64) {
    let self_key = [0x11u8; 32];
    let alice_key = [0xAAu8; 32];

    let eff = session.connect(now_ms);
    let sends = sent_frames(&eff);
    assert_eq!(sends.len(), 1);
    assert_eq!(sends[0].1[0], CMD_APP_START);
    ack_writes(session, &eff, now_ms);

    // SelfInfo -> queues deviceQuery, setDeviceTime, getContacts, getBattAndStorage
    let eff = session.on_frame(&build_self_info("MyRadio", &self_key), now_ms);
    assert_eq!(session.status(), SessionStatus::Syncing);
    let sends = sent_frames(&eff);
    assert_eq!(sends[0].1[0], CMD_DEVICE_QUERY);
    ack_writes(session, &eff, now_ms);

    // DeviceInfo (2 channels) -> queues getChannel(0..2) + syncNextMessage
    let eff = session.on_frame(&build_device_info(2), now_ms);
    let sends = sent_frames(&eff);
    assert_eq!(sends[0].1[0], CMD_SET_DEVICE_TIME);
    ack_writes(session, &eff, now_ms);

    // RESP_OK for setDeviceTime -> pumps getContacts
    let eff = session.on_frame(&[RESP_OK], now_ms);
    assert_eq!(sent_frames(&eff)[0].1[0], CMD_GET_CONTACTS);
    ack_writes(session, &eff, now_ms);

    // Contacts stream: Start, Contact(Alice), EndOfContacts -> pumps getBattAndStorage
    let mut cs = ByteWriter::new();
    cs.u8(RESP_CONTACTS_START).u32(1);
    session.on_frame(&cs.into_bytes(), now_ms);
    session.on_frame(
        &build_contact_frame(RESP_CONTACT, "Alice", &alice_key, ADV_TYPE_CHAT),
        now_ms,
    );
    let mut end = ByteWriter::new();
    end.u8(RESP_END_OF_CONTACTS).u32(1_730_000_010);
    let eff = session.on_frame(&end.into_bytes(), now_ms);
    assert_eq!(sent_frames(&eff)[0].1[0], CMD_GET_BATT_AND_STORAGE);
    ack_writes(session, &eff, now_ms);

    // Battery -> pumps getDefaultFloodScope
    let eff = session.on_frame(&build_batt(4120), now_ms);
    assert_eq!(sent_frames(&eff)[0].1[0], CMD_GET_DEFAULT_FLOOD_SCOPE);
    ack_writes(session, &eff, now_ms);

    // DefaultFloodScope (none) -> pumps getChannel(0)
    let eff = session.on_frame(&[RESP_DEFAULT_FLOOD_SCOPE, 0], now_ms);
    assert_eq!(sent_frames(&eff)[0].1[0], CMD_GET_CHANNEL);
    ack_writes(session, &eff, now_ms);

    // Channel 0 ("Public") -> pumps getChannel(1)
    let eff = session.on_frame(&build_channel_info(0, "Public", &[0x8b; 16]), now_ms);
    assert_eq!(sent_frames(&eff)[0].1[0], CMD_GET_CHANNEL);
    ack_writes(session, &eff, now_ms);

    // Channel 1 (empty) -> pumps syncNextMessage and becomes Ready
    let eff = session.on_frame(&build_channel_info(1, "", &[0u8; 16]), now_ms);
    assert_eq!(sent_frames(&eff)[0].1[0], CMD_SYNC_NEXT_MESSAGE);
    ack_writes(session, &eff, now_ms);

    // NoMoreMessages
    session.on_frame(&[RESP_NO_MORE_MESSAGES], now_ms);
    assert_eq!(session.status(), SessionStatus::Ready);
}

#[test]
fn handshake_populates_self_contacts_channels_and_battery() {
    let mut session = MeshSession::new("Ommesh");
    complete_handshake(&mut session, 1_730_000_500_000);

    let snap = session.snapshot();
    assert_eq!(snap.status, SessionStatus::Ready);
    assert_eq!(snap.self_info.as_ref().unwrap().name, "MyRadio");
    assert_eq!(snap.battery.unwrap().battery_mv, 4120);
    assert_eq!(snap.contacts.len(), 1);
    assert_eq!(snap.contacts[0].name, "Alice");
    assert_eq!(snap.channels.len(), 1);
    assert_eq!(snap.channels[0].name, "Public");
}

#[test]
fn incoming_messages_update_unread_and_focus_clears() {
    let mut session = MeshSession::new("Ommesh");
    let now = 1_730_000_500_000;
    complete_handshake(&mut session, now);

    // Radio signals waiting messages
    let eff = session.on_frame(&[PUSH_MSG_WAITING], now);
    assert_eq!(sent_frames(&eff)[0].1[0], CMD_SYNC_NEXT_MESSAGE);
    ack_writes(&mut session, &eff, now);

    // Direct message from Alice (prefix 0xAA * 6)
    let mut dm = ByteWriter::new();
    dm.u8(RESP_CONTACT_MSG_RECV_V3)
        .i8(28) // +7.0 dB
        .u8(0)
        .u8(0)
        .bytes(&[0xAAu8; 6])
        .u8(0) // direct
        .u8(TXT_TYPE_PLAIN)
        .u32(1_730_000_600)
        .string("Hello from LoRa!");
    let eff = session.on_frame(&dm.into_bytes(), now + 100);
    assert_eq!(sent_frames(&eff)[0].1[0], CMD_SYNC_NEXT_MESSAGE);
    ack_writes(&mut session, &eff, now + 100);

    // Channel 0 message
    let mut ch = ByteWriter::new();
    ch.u8(RESP_CHANNEL_MSG_RECV_V3)
        .i8(16) // +4.0 dB
        .u8(0)
        .u8(0)
        .u8(0) // channel 0
        .u8(2) // 2 hops
        .u8(TXT_TYPE_PLAIN)
        .u32(1_730_000_610)
        .string("Bob: Testing Public");
    let eff = session.on_frame(&ch.into_bytes(), now + 200);
    ack_writes(&mut session, &eff, now + 200);
    session.on_frame(&[RESP_NO_MORE_MESSAGES], now + 300);

    let alice_conv = contact_conversation(&"aa".repeat(32));
    let ch0 = channel_conversation(0);
    let snap = session.snapshot();
    assert_eq!(snap.unread.get(&alice_conv), Some(&1));
    assert_eq!(snap.unread.get(&ch0), Some(&1));
    assert_eq!(snap.messages[&alice_conv][0].text, "Hello from LoRa!");
    assert_eq!(snap.messages[&ch0][0].sender_name.as_deref(), Some("Bob"));
    assert_eq!(snap.messages[&ch0][0].text, "Testing Public");

    // Focus Alice -> clears unread
    session.focus(Some(alice_conv.clone()));
    let snap = session.snapshot();
    assert_eq!(snap.unread.get(&alice_conv), None);
    assert_eq!(snap.unread.get(&ch0), Some(&1));
}

#[test]
fn send_direct_transitions_sending_sent_delivered() {
    let mut session = MeshSession::new("Ommesh");
    let now = 1_730_000_500_000;
    complete_handshake(&mut session, now);

    let alice_hex = "aa".repeat(32);
    let eff = session.send_direct(&alice_hex, "Ping!", now + 1000);
    let sends = sent_frames(&eff);
    assert_eq!(sends.len(), 1);
    assert_eq!(sends[0].1[0], CMD_SEND_TXT_MSG);
    ack_writes(&mut session, &eff, now + 1000);

    let conv = contact_conversation(&alice_hex);
    assert_eq!(session.snapshot().messages[&conv][0].status, MessageStatus::Sending);

    // RESP_SENT with ack_tag = 0x12345678
    let mut sent = ByteWriter::new();
    sent.u8(RESP_SENT).u8(0).u32(0x1234_5678).u32(2500);
    session.on_frame(&sent.into_bytes(), now + 1100);
    let msg = &session.snapshot().messages[&conv][0];
    assert_eq!(msg.status, MessageStatus::Sent);
    assert_eq!(msg.ack_tag, Some(0x1234_5678));

    // PUSH_SEND_CONFIRMED
    let mut conf = ByteWriter::new();
    conf.u8(PUSH_SEND_CONFIRMED).u32(0x1234_5678).u32(480);
    session.on_frame(&conf.into_bytes(), now + 1580);
    let msg = &session.snapshot().messages[&conv][0];
    assert_eq!(msg.status, MessageStatus::Delivered);
    assert_eq!(msg.round_trip_ms, Some(480));
    assert_eq!(msg.direction, MessageDirection::Out);
}

#[test]
fn send_while_disconnected_marks_failed_and_new_advert_updates_contacts() {
    let mut session = MeshSession::new("Ommesh");
    let alice_hex = "aa".repeat(32);
    session.send_direct(&alice_hex, "Offline test", 1_730_000_000_000);
    let conv = contact_conversation(&alice_hex);
    assert_eq!(session.snapshot().messages[&conv][0].status, MessageStatus::Failed);

    let now = 1_730_000_500_000;
    complete_handshake(&mut session, now);
    let rpt_key = [0xBBu8; 32];
    session.on_frame(
        &build_contact_frame(PUSH_NEW_ADVERT, "Tower-1", &rpt_key, ADV_TYPE_REPEATER),
        now + 500,
    );
    let snap = session.snapshot();
    assert!(snap.contacts.iter().any(|c| c.name == "Tower-1" && c.kind == ADV_TYPE_REPEATER));
}

#[test]
fn restore_clears_stale_focus_and_fails_interrupted_sending_messages() {
    let mut session = MeshSession::new("Ommesh");
    let now = 1_730_000_500_000;
    complete_handshake(&mut session, now);

    let alice_hex = "aa".repeat(32);
    let conv = contact_conversation(&alice_hex);
    session.focus(Some(conv.clone()));
    let eff = session.send_direct(&alice_hex, "Mid-flight", now + 100);
    ack_writes(&mut session, &eff, now + 100);
    assert_eq!(session.snapshot().messages[&conv][0].status, MessageStatus::Sending);
    assert_eq!(session.snapshot().focused.as_deref(), Some(conv.as_str()));

    let saved = session.snapshot();
    let mut restored = MeshSession::new("Ommesh");
    restored.restore(saved);
    let snap = restored.snapshot();
    assert_eq!(snap.focused, None);
    assert_eq!(snap.messages[&conv][0].status, MessageStatus::Failed);
    assert!(snap.messages[&conv][0].error.is_some());
}

#[test]
fn new_advert_reconciles_prefix_conversation_into_full_contact() {
    let mut session = MeshSession::new("Ommesh");
    let now = 1_730_000_500_000;
    complete_handshake(&mut session, now);

    let charlie_key = [0xCCu8; 32];
    let eff = session.on_frame(&[PUSH_MSG_WAITING], now + 100);
    ack_writes(&mut session, &eff, now + 100);

    let mut dm = ByteWriter::new();
    dm.u8(RESP_CONTACT_MSG_RECV_V3)
        .i8(20)
        .u8(0)
        .u8(0)
        .bytes(&charlie_key[..6])
        .u8(0)
        .u8(TXT_TYPE_PLAIN)
        .u32(1_730_000_700)
        .string("From unknown sender");
    let eff = session.on_frame(&dm.into_bytes(), now + 150);
    ack_writes(&mut session, &eff, now + 150);
    session.on_frame(&[RESP_NO_MORE_MESSAGES], now + 200);

    let prefix_conv = meshcore_session::prefix_conversation(&"cc".repeat(6));
    assert_eq!(session.snapshot().messages[&prefix_conv].len(), 1);
    assert_eq!(session.snapshot().unread.get(&prefix_conv), Some(&1));

    // Charlie's advert arrives later -> messages & unread migrate to c:<full_key>
    session.on_frame(
        &build_contact_frame(PUSH_NEW_ADVERT, "Charlie", &charlie_key, ADV_TYPE_CHAT),
        now + 300,
    );
    let full_conv = contact_conversation(&"cc".repeat(32));
    let snap = session.snapshot();
    assert!(!snap.messages.contains_key(&prefix_conv));
    assert!(!snap.unread.contains_key(&prefix_conv));
    assert_eq!(snap.messages[&full_conv].len(), 1);
    assert_eq!(snap.messages[&full_conv][0].sender_name.as_deref(), Some("Charlie"));
    assert_eq!(snap.messages[&full_conv][0].conversation, full_conv);
    assert_eq!(snap.unread.get(&full_conv), Some(&1));
}

#[test]
fn msg_waiting_during_connecting_does_not_race_ahead_of_contacts() {
    let mut session = MeshSession::new("Ommesh");
    let now = 1_730_000_500_000;
    let eff = session.connect(now);
    ack_writes(&mut session, &eff, now);
    // Push arrives while still in Connecting (before RESP_SELF_INFO)
    let push_eff = session.on_frame(&[PUSH_MSG_WAITING], now + 5);
    assert!(sent_frames(&push_eff).is_empty());
}

#[test]
fn remove_contact_preserves_local_chat_history() {
    let mut session = MeshSession::new("Ommesh");
    let now = 1_730_000_500_000;
    complete_handshake(&mut session, now);

    let alice_hex = "aa".repeat(32);
    let conv = contact_conversation(&alice_hex);
    let eff = session.send_direct(&alice_hex, "Keep my history", now + 100);
    ack_writes(&mut session, &eff, now + 100);
    let mut sent = ByteWriter::new();
    sent.u8(RESP_SENT).u8(0).u32(0x1122_3344).u32(1500);
    session.on_frame(&sent.into_bytes(), now + 110);
    assert_eq!(session.snapshot().messages[&conv].len(), 1);

    let eff = session.remove_contact(&alice_hex, now + 200);
    ack_writes(&mut session, &eff, now + 200);
    session.on_frame(&[RESP_OK], now + 210);

    let snap = session.snapshot();
    assert!(!snap.contacts.iter().any(|c| c.public_key == alice_hex));
    assert_eq!(snap.messages[&conv].len(), 1);
    assert_eq!(snap.messages[&conv][0].text, "Keep my history");
}

#[test]
fn channel_reaction_updates_message_and_tracks_unread() {
    let mut session = MeshSession::new("Ommesh");
    let now = 1_730_000_500_000;
    complete_handshake(&mut session, now);

    let ch_conv = channel_conversation(0);
    let eff = session.send_channel(0, "Hello mesh", now + 100);
    ack_writes(&mut session, &eff, now + 100);
    session.on_frame(&[RESP_OK], now + 110);
    let msg_id = session.snapshot().messages[&ch_conv][0].id.clone();

    let eff = session.send_reaction(&ch_conv, &msg_id, "🔥", now + 200);
    let sends = sent_frames(&eff);
    assert!(!sends.is_empty());
    assert_eq!(sends[0].1[0], CMD_SEND_CHANNEL_DATA);
    ack_writes(&mut session, &eff, now + 200);

    let snap = session.snapshot();
    assert_eq!(snap.messages[&ch_conv][0].reactions.len(), 1);
    assert_eq!(snap.messages[&ch_conv][0].reactions[0].emoji, "🔥");
}

#[test]
fn favourite_toggle_and_own_cli_console_work() {
    let mut session = MeshSession::new("Ommesh");
    let now = 1_730_000_500_000;
    complete_handshake(&mut session, now);

    let alice_hex = "aa".repeat(32);
    let eff = session.set_contact_favourite(&alice_hex, true, now + 100);
    ack_writes(&mut session, &eff, now + 100);
    session.on_frame(&[RESP_OK], now + 110);
    let alice = session
        .snapshot()
        .contacts
        .into_iter()
        .find(|c| c.public_key == alice_hex)
        .unwrap();
    assert_ne!(alice.flags & 0x01, 0);

    let eff = session.run_own_cli("ver", now + 200);
    assert_eq!(sent_frames(&eff)[0].1[0], CMD_RUN_CLI_COMMAND);
    ack_writes(&mut session, &eff, now + 200);
    let mut reply = ByteWriter::new();
    reply.u8(RESP_CLI_REPLY).string("v1.18.0-test");
    session.on_frame(&reply.into_bytes(), now + 210);
    let snap = session.snapshot();
    assert_eq!(snap.own_console.len(), 1);
    assert_eq!(snap.own_console[0].reply.as_deref(), Some("v1.18.0-test"));
}

#[test]
fn restore_backup_merges_messages() {
    let mut session = MeshSession::new("Ommesh");
    let now = 1_730_000_500_000;
    complete_handshake(&mut session, now);
    let alice_hex = "aa".repeat(32);
    let conv = contact_conversation(&alice_hex);
    let eff = session.send_direct(&alice_hex, "From backup", now + 100);
    ack_writes(&mut session, &eff, now + 100);
    let backup = session.snapshot();

    let mut fresh = MeshSession::new("Ommesh");
    complete_handshake(&mut fresh, now + 1000);
    fresh.restore_backup(backup);
    assert_eq!(fresh.snapshot().messages[&conv].len(), 1);
    assert_eq!(fresh.snapshot().messages[&conv][0].text, "From backup");
}

#[test]
fn who_hears_sorts_by_heard_us_and_add_heard_uses_direct_zero_advert() {
    let mut session = MeshSession::new("Ommesh");
    let now = 1_730_000_500_000;
    complete_handshake(&mut session, now);

    // Ask repeaters only (`1 << ADV_TYPE_REPEATER` = 0x04)
    let eff = session.send_node_discover(1 << ADV_TYPE_REPEATER, now + 100);
    let sent = sent_frames(&eff);
    assert_eq!(sent.len(), 1);
    assert_eq!(sent[0].1[0], CMD_SEND_CONTROL_DATA);
    assert_eq!(sent[0].1[2], 1 << ADV_TYPE_REPEATER);
    let tag_bytes = [sent[0].1[3], sent[0].1[4], sent[0].1[5], sent[0].1[6]];
    ack_writes(&mut session, &eff, now + 100);
    session.on_frame(&[RESP_OK], now + 110);

    // Repeater A: heardUs = -2.0 dB (q4 = -8), heardThem = +10.0 dB (q4 = 40)
    let rep_a = [0x22u8; 32];
    let mut f_a = vec![PUSH_CONTROL_DATA, 40u8, (-80i8) as u8, 0];
    f_a.push(CTL_NODE_DISCOVER_RESP | ADV_TYPE_REPEATER);
    f_a.push((-8i8) as u8);
    f_a.extend_from_slice(&tag_bytes);
    f_a.extend_from_slice(&rep_a);
    session.on_frame(&f_a, now + 150);

    // Repeater B: heardUs = +6.0 dB (q4 = 24), heardThem = +1.0 dB (q4 = 4)
    let rep_b = [0x33u8; 32];
    let mut f_b = vec![PUSH_CONTROL_DATA, 4u8, (-92i8) as u8, 0];
    f_b.push(CTL_NODE_DISCOVER_RESP | ADV_TYPE_REPEATER);
    f_b.push(24u8);
    f_b.extend_from_slice(&tag_bytes);
    f_b.extend_from_slice(&rep_b);
    session.on_frame(&f_b, now + 180);

    // Stop listening; late response C should be ignored.
    session.stop_node_discover();
    let rep_c = [0x44u8; 32];
    let mut f_c = vec![PUSH_CONTROL_DATA, 48u8, (-70i8) as u8, 0];
    f_c.push(CTL_NODE_DISCOVER_RESP | ADV_TYPE_REPEATER);
    f_c.push(48u8);
    f_c.extend_from_slice(&tag_bytes);
    f_c.extend_from_slice(&rep_c);
    session.on_frame(&f_c, now + 220);

    let hits = session.snapshot().discovered_nodes;
    assert_eq!(hits.len(), 2);
    // Must be sorted by `snr_in` (`heardUs`): rep_b (+6.0 dB) before rep_a (-2.0 dB).
    assert_eq!(hits[0].key_hex, "33".repeat(32));
    assert!((hits[0].snr_in - 6.0).abs() < 0.01);
    assert!((hits[0].snr_out - 1.0).abs() < 0.01);
    assert_eq!(hits[1].key_hex, "22".repeat(32));

    // Adding an unknown repeater via `add_heard_contact` writes direct route (0), empty name, last_advert=0.
    let eff = session.add_heard_contact(&"33".repeat(32), ADV_TYPE_REPEATER, now + 300);
    ack_writes(&mut session, &eff, now + 300);
    session.on_frame(&[RESP_OK], now + 310);
    let added = session
        .snapshot()
        .contacts
        .into_iter()
        .find(|c| c.public_key == "33".repeat(32))
        .expect("repeater added");
    assert_eq!(added.kind, ADV_TYPE_REPEATER);
    assert_eq!(added.out_path_len, 0);
    assert_eq!(added.name, "");
    assert_eq!(added.last_advert, 0);
}

#[test]
fn channel_reaction_wire_format_replace_toggle_and_rollback() {
    use meshcore_protocol::reaction::{decode_reaction, message_hash};

    let mut session = MeshSession::new("Ommesh");
    let now = 1_730_000_500_000;
    complete_handshake(&mut session, now);

    let ch_conv = channel_conversation(0);
    let eff = session.send_channel(0, "Hello mesh", now + 100);
    ack_writes(&mut session, &eff, now + 100);
    session.on_frame(&[RESP_OK], now + 110);
    let msg = session.snapshot().messages[&ch_conv][0].clone();
    let expected_hash = message_hash(&msg.text, msg.timestamp);

    // 1. Add reaction 👍
    let eff1 = session.send_reaction(&ch_conv, &msg.id, "👍", now + 200);
    let sends1 = sent_frames(&eff1);
    assert_eq!(sends1.len(), 1);
    assert_eq!(sends1[0].1[0], CMD_SEND_CHANNEL_DATA);
    assert_eq!(sends1[0].1[1], 0); // channel 0
    assert_eq!(sends1[0].1[2], 0xff); // flood
    let dtype = u16::from_le_bytes([sends1[0].1[3], sends1[0].1[4]]);
    assert_eq!(dtype, REACTION_DATA_TYPE);
    let decoded1 = decode_reaction(&sends1[0].1[5..]).expect("valid datagram");
    assert_eq!(decoded1.target, expected_hash.to_vec());
    assert_eq!(decoded1.emoji, "👍");
    assert_eq!(decoded1.by, "MyRadio");
    ack_writes(&mut session, &eff1, now + 200);
    session.on_frame(&[RESP_OK], now + 210);

    // 2. Replace with ❤️ in the SAME second -> monotonic stamp + replaces 👍
    let eff2 = session.send_reaction(&ch_conv, &msg.id, "❤️", now + 250);
    let sends2 = sent_frames(&eff2);
    let decoded2 = decode_reaction(&sends2[0].1[5..]).expect("valid datagram");
    assert_eq!(decoded2.emoji, "❤️");
    assert!(decoded2.stamp > decoded1.stamp, "stamp must advance monotonically");
    ack_writes(&mut session, &eff2, now + 250);
    session.on_frame(&[RESP_OK], now + 260);

    let snap = session.snapshot();
    assert_eq!(snap.messages[&ch_conv][0].reactions.len(), 1);
    assert_eq!(snap.messages[&ch_conv][0].reactions[0].emoji, "❤️");
    assert!(snap.messages[&ch_conv][0].reactions[0].mine);

    // 3. Toggle ❤️ off -> empty emoji on wire
    let eff3 = session.send_reaction(&ch_conv, &msg.id, "❤️", now + 300);
    let sends3 = sent_frames(&eff3);
    let decoded3 = decode_reaction(&sends3[0].1[5..]).expect("valid removal datagram");
    assert_eq!(decoded3.emoji, "");
    assert!(decoded3.stamp > decoded2.stamp);
    ack_writes(&mut session, &eff3, now + 300);
    session.on_frame(&[RESP_OK], now + 310);
    assert!(session.snapshot().messages[&ch_conv][0].reactions.is_empty());

    // 4. Radio error rolls back local reaction
    let eff4 = session.send_reaction(&ch_conv, &msg.id, "🔥", now + 400);
    ack_writes(&mut session, &eff4, now + 400);
    assert_eq!(session.snapshot().messages[&ch_conv][0].reactions.len(), 1);
    session.on_frame(&[RESP_ERR, 1], now + 410);
    assert!(
        session.snapshot().messages[&ch_conv][0].reactions.is_empty(),
        "failed send must roll back reaction"
    );
}

#[test]
fn direct_reaction_uses_cli_data_both_ways_and_pending_reaction_adopts() {
    use meshcore_protocol::reaction::{
        direct_reaction_text, encode_reaction, message_hash, parse_direct_reaction, Reaction,
    };

    let mut session = MeshSession::new("Ommesh");
    let now = 1_730_000_500_000;
    complete_handshake(&mut session, now);

    let alice_hex = "aa".repeat(32);
    let dm_conv = contact_conversation(&alice_hex);
    let eff = session.send_direct(&alice_hex, "Ping from native", now + 100);
    ack_writes(&mut session, &eff, now + 100);
    // Firmware replies RESP_SENT
    let mut sent = ByteWriter::new();
    sent.u8(RESP_SENT).u8(0).u32(0x11223344).u32(1000);
    session.on_frame(&sent.into_bytes(), now + 110);
    let msg = session.snapshot().messages[&dm_conv][0].clone();
    let expected_hash = message_hash(&msg.text, msg.timestamp);

    // 1. Outgoing DM reaction MUST use TXT_TYPE_CLI_DATA
    let eff = session.send_reaction(&dm_conv, &msg.id, "🎉", now + 200);
    let sends = sent_frames(&eff);
    assert_eq!(sends.len(), 1);
    assert_eq!(sends[0].1[0], CMD_SEND_TXT_MSG);
    assert_eq!(sends[0].1[1], TXT_TYPE_CLI_DATA);
    let body = std::str::from_utf8(&sends[0].1[13..]).expect("utf8 body");
    let parsed = parse_direct_reaction(body).expect("valid direct reaction body");
    assert_eq!(parsed.emoji, "🎉");
    assert_eq!(parsed.target, expected_hash.to_vec());
    ack_writes(&mut session, &eff, now + 200);
    let mut sent_cli = ByteWriter::new();
    sent_cli.u8(RESP_SENT).u8(0).u32(0).u32(1000);
    session.on_frame(&sent_cli.into_bytes(), now + 210);

    // 2. Incoming DM reaction from Alice via TXT_TYPE_CLI_DATA lands on message, NOT console
    let eff = session.on_frame(&[PUSH_MSG_WAITING], now + 300);
    ack_writes(&mut session, &eff, now + 300);
    let mut dm_react = ByteWriter::new();
    dm_react
        .u8(RESP_CONTACT_MSG_RECV_V3)
        .i8(20)
        .u8(0)
        .u8(0)
        .bytes(&[0xAAu8; 6])
        .u8(0)
        .u8(TXT_TYPE_CLI_DATA)
        .u32(((now + 300) / 1000) as u32)
        .string(&direct_reaction_text("💯", &expected_hash));
    let eff = session.on_frame(&dm_react.into_bytes(), now + 310);
    ack_writes(&mut session, &eff, now + 310);
    session.on_frame(&[RESP_NO_MORE_MESSAGES], now + 320);

    let snap = session.snapshot();
    assert!(snap.consoles.get(&alice_hex).is_none(), "DM reaction must not pollute CLI console");
    assert_eq!(snap.messages[&dm_conv][0].reactions.len(), 2);
    assert!(snap.messages[&dm_conv][0]
        .reactions
        .iter()
        .any(|r| r.by == "Alice" && r.emoji == "💯" && !r.mine));
    assert_eq!(snap.unread_reactions.get(&dm_conv), Some(&msg.id));

    // 3. Out-of-order channel reaction arrives BEFORE its message and gets adopted
    let ch_conv = channel_conversation(0);
    let msg_ts = ((now + 500) / 1000) as u32;
    let late_hash = message_hash("Arrived second", msg_ts);
    let payload = encode_reaction(&Reaction {
        target: late_hash.to_vec(),
        emoji: "🫡".into(),
        by: "Bob".into(),
        stamp: msg_ts + 1,
    })
    .unwrap();

    let eff = session.on_frame(&[PUSH_MSG_WAITING], now + 450);
    ack_writes(&mut session, &eff, now + 450);
    let mut ch_data = ByteWriter::new();
    ch_data
        .u8(RESP_CHANNEL_DATA_RECV)
        .i8(24)
        .u8(0)
        .u8(0)
        .u8(0)
        .u8(1)
        .u16(REACTION_DATA_TYPE)
        .u8(payload.len() as u8)
        .bytes(&payload);
    let eff = session.on_frame(&ch_data.into_bytes(), now + 460);
    ack_writes(&mut session, &eff, now + 460);

    let mut ch_msg = ByteWriter::new();
    ch_msg
        .u8(RESP_CHANNEL_MSG_RECV_V3)
        .i8(24)
        .u8(0)
        .u8(0)
        .u8(0)
        .u8(1)
        .u8(TXT_TYPE_PLAIN)
        .u32(msg_ts)
        .string("Alice: Arrived second");
    let eff = session.on_frame(&ch_msg.into_bytes(), now + 500);
    ack_writes(&mut session, &eff, now + 500);
    session.on_frame(&[RESP_NO_MORE_MESSAGES], now + 510);

    let snap = session.snapshot();
    let adopted = snap.messages[&ch_conv]
        .iter()
        .find(|m| m.text == "Arrived second")
        .expect("late message present");
    assert_eq!(adopted.reactions.len(), 1);
    assert_eq!(adopted.reactions[0].emoji, "🫡");
    assert_eq!(adopted.reactions[0].by, "Bob");
}

#[test]
fn mcrs_peer_data_round_trip() {
    use meshcore_protocol::codes::{
        CMD_MCRS, MCRS_SUB_INFO, MCRS_SUB_PEER_DATA_WAITING, MCRS_SUB_SEND_PEER_DATA,
        MCRS_SUB_SYNC_PEER_DATA, PUSH_MCRS, PUSH_SEND_CONFIRMED, RESP_MCRS,
    };
    use meshcore_protocol::mcrs::{BOARD_HELTEC_V3, CAP_PEER_DATA, ROLE_COMPANION};

    let mut session = MeshSession::new("Ommesh");
    let now = 1_750_000_000_000i64;
    let eff = session.connect(now);
    ack_writes(&mut session, &eff, now);
    // Use Omsk LoRa preset: BW 62.5 kHz, SF 7, CR 4/7 (~160ms per 22-byte packet)
    let mut si = ByteWriter::new();
    si.u8(RESP_SELF_INFO)
        .u8(ADV_TYPE_CHAT)
        .i8(20)
        .i8(22)
        .bytes(&[0x11; 32])
        .i32(55_000_000)
        .i32(73_000_000)
        .u8(0)
        .u8(0)
        .u8(0)
        .u8(0)
        .u32(868_731)
        .u32(62_500)
        .u8(7)
        .u8(7)
        .string("Me");
    let eff = session.on_frame(&si.into_bytes(), now + 10);
    ack_writes(&mut session, &eff, now + 10);

    // DeviceInfo with `-rs` firmware suffix triggers MCRS info query
    let mut dev = ByteWriter::new();
    dev.u8(RESP_DEVICE_INFO)
        .u8(14)
        .u8(100)
        .u8(2)
        .u32(0)
        .fixed_string("2026-04-01", 12)
        .fixed_string("Heltec", 40)
        .fixed_string("v1.18.0-rs", 20);
    let eff = session.on_frame(&dev.into_bytes(), now + 20);
    ack_writes(&mut session, &eff, now + 20);

    // Finish SetTime, GetContacts, GetBattery, GetDefaultFloodScope first in queue
    let eff = session.on_frame(&[RESP_OK], now + 25);
    ack_writes(&mut session, &eff, now + 25);
    let eff = session.on_frame(&[RESP_CONTACTS_START, 0, 0, 0, 0], now + 30);
    ack_writes(&mut session, &eff, now + 30);
    let eff = session.on_frame(&[RESP_END_OF_CONTACTS, 0, 0, 0, 0], now + 35);
    ack_writes(&mut session, &eff, now + 35);
    let eff = session.on_frame(&[RESP_BATT_AND_STORAGE, 0x00, 0x0F, 1, 0, 0, 0, 10, 0, 0, 0], now + 40);
    ack_writes(&mut session, &eff, now + 40);
    let eff = session.on_frame(&[RESP_DEFAULT_FLOOD_SCOPE, 0, 0], now + 45);
    ack_writes(&mut session, &eff, now + 45);

    // Now the queued CMD_MCRS(SUB_INFO) is in flight; respond with MCRS v3 + CAP_PEER_DATA
    let mut mcrs_info = ByteWriter::new();
    mcrs_info
        .u8(RESP_MCRS)
        .u8(MCRS_SUB_INFO)
        .u8(3)
        .u8(BOARD_HELTEC_V3)
        .u8(ROLE_COMPANION)
        .u32(1)
        .u32(CAP_PEER_DATA)
        .u8(5)
        .bytes(b"1.0.0");
    let eff = session.on_frame(&mcrs_info.into_bytes(), now + 50);
    ack_writes(&mut session, &eff, now + 50);

    let snap = session.snapshot();
    assert!(snap.mcrs.is_some());
    assert_eq!(snap.mcrs.as_ref().unwrap().caps & CAP_PEER_DATA, CAP_PEER_DATA);

    // Finish 2 channels + SyncNextMessage + initial SyncPeerData
    for idx in 0..2u8 {
        let mut ch = ByteWriter::new();
        ch.u8(RESP_CHANNEL_INFO).u8(idx).fixed_string("Public", 32).bytes(&[idx + 1; 16]);
        let eff = session.on_frame(&ch.into_bytes(), now + 55 + idx as i64);
        ack_writes(&mut session, &eff, now + 55 + idx as i64);
    }
    let eff = session.on_frame(&[RESP_NO_MORE_MESSAGES], now + 60);
    ack_writes(&mut session, &eff, now + 60);
    // Initial SyncPeerData empty reply
    let eff = session.on_frame(&[RESP_MCRS, MCRS_SUB_SYNC_PEER_DATA], now + 65);
    ack_writes(&mut session, &eff, now + 65);
    assert_eq!(session.status(), SessionStatus::Ready);

    // 1. Outgoing peerData send + ACK delivery
    let (pkt_id, eff) = session
        .send_peer_data("aaaaaaaaaaaa", 0x0101, &[1, 2, 3, 4], 0, now + 100)
        .expect("send_peer_data ok");
    let frames = sent_frames(&eff);
    assert_eq!(frames.len(), 1);
    assert_eq!(frames[0].1[0], CMD_MCRS);
    assert_eq!(frames[0].1[1], MCRS_SUB_SEND_PEER_DATA);
    ack_writes(&mut session, &eff, now + 100);

    // Radio replies with PeerDataSent (direct, ack_tag = 0x11223344, timeout = 3500)
    let mut sent_resp = ByteWriter::new();
    sent_resp
        .u8(RESP_MCRS)
        .u8(MCRS_SUB_SEND_PEER_DATA)
        .u8(0)
        .u32(0x11223344)
        .u32(3500);
    let eff = session.on_frame(&sent_resp.into_bytes(), now + 110);
    assert!(eff.iter().any(|e| matches!(
        e,
        SessionEffect::PeerDataDelivery { update }
            if update.packet_id == pkt_id && update.status == "sent" && update.flood == Some(false)
    )));

    // Push SendConfirmed resolves delivery to "delivered"
    let mut conf = ByteWriter::new();
    conf.u8(PUSH_SEND_CONFIRMED).u32(0x11223344).u32(420);
    let eff = session.on_frame(&conf.into_bytes(), now + 200);
    assert!(eff.iter().any(|e| matches!(
        e,
        SessionEffect::PeerDataDelivery { update }
            if update.packet_id == pkt_id && update.status == "delivered" && update.rtt_ms == Some(420)
    )));

    // 2. Incoming peerData push -> drain -> PeerDataReceived
    let eff = session.on_frame(&[PUSH_MCRS, MCRS_SUB_PEER_DATA_WAITING], now + 300);
    let frames = sent_frames(&eff);
    assert_eq!(frames.len(), 1);
    assert_eq!(frames[0].1, vec![CMD_MCRS, MCRS_SUB_SYNC_PEER_DATA]);
    ack_writes(&mut session, &eff, now + 300);

    let mut incoming = ByteWriter::new();
    incoming
        .u8(RESP_MCRS)
        .u8(MCRS_SUB_SYNC_PEER_DATA)
        .i8(28)
        .bytes(&[0xAA; 6])
        .u8(1)
        .u32(1_750_000_005)
        .u16(0x0101)
        .u8(3)
        .bytes(&[9, 8, 7]);
    let eff = session.on_frame(&incoming.into_bytes(), now + 310);
    ack_writes(&mut session, &eff, now + 310);
    assert!(eff.iter().any(|e| matches!(
        e,
        SessionEffect::PeerDataReceived { packet }
            if packet.sender_prefix == "aaaaaaaaaaaa"
                && packet.app_id == 0x0101
                && packet.payload == vec![9, 8, 7]
                && packet.hops == Some(1)
    )));
    // Empty frame finishes drain
    session.on_frame(&[RESP_MCRS, MCRS_SUB_SYNC_PEER_DATA], now + 320);
}

#[test]
fn routing_policies_manual_flood_pin_stale_sweep_and_trace_rtt() {
    let mut session = MeshSession::new("Ommesh");
    let now = 1_750_000_000_000i64;
    let alice_key = [0xAAu8; 32];
    let alice_hex = "aa".repeat(32);

    // Complete handshake with Alice (1-hop route via 0xdd)
    let eff = session.connect(now);
    ack_writes(&mut session, &eff, now);
    let eff = session.on_frame(&build_self_info("Self", &[0x11u8; 32]), now + 10);
    ack_writes(&mut session, &eff, now + 10);
    let eff = session.on_frame(&build_device_info(1), now + 20);
    ack_writes(&mut session, &eff, now + 20);
    let eff = session.on_frame(&[RESP_OK], now + 25);
    ack_writes(&mut session, &eff, now + 25);
    let mut cs = ByteWriter::new();
    cs.u8(RESP_CONTACTS_START).u32(1);
    session.on_frame(&cs.into_bytes(), now + 30);
    let mut alice_path = [0u8; 64];
    alice_path[0] = 0xDD;
    let mut c_frame = ByteWriter::new();
    c_frame
        .u8(RESP_CONTACT)
        .bytes(&alice_key)
        .u8(ADV_TYPE_CHAT)
        .u8(0)
        .u8(1)
        .bytes(&alice_path)
        .fixed_string("Alice", 32)
        .u32(1_750_000_000)
        .i32(55_000_000)
        .i32(73_000_000)
        .u32(1_750_000_000);
    session.on_frame(&c_frame.into_bytes(), now + 31);
    let mut ce = ByteWriter::new();
    ce.u8(RESP_END_OF_CONTACTS).u32(1_750_000_000);
    let eff = session.on_frame(&ce.into_bytes(), now + 32);
    ack_writes(&mut session, &eff, now + 32);
    let eff = session.on_frame(&[RESP_BATT_AND_STORAGE, 0x00, 0x0F, 1, 0, 0, 0, 10, 0, 0, 0], now + 35);
    ack_writes(&mut session, &eff, now + 35);
    let eff = session.on_frame(&[RESP_DEFAULT_FLOOD_SCOPE, 0, 0], now + 38);
    ack_writes(&mut session, &eff, now + 38);
    let mut ch = ByteWriter::new();
    ch.u8(RESP_CHANNEL_INFO).u8(0).fixed_string("Public", 32).bytes(&[1u8; 16]);
    let eff = session.on_frame(&ch.into_bytes(), now + 40);
    ack_writes(&mut session, &eff, now + 40);
    session.on_frame(&[RESP_NO_MORE_MESSAGES], now + 45);
    assert_eq!(session.status(), SessionStatus::Ready);

    // 1. Set manual route through 0xdd, 0xee
    let eff = session.set_contact_route(&alice_hex, 2, "ddee", None, now + 100);
    assert!(sent_frames(&eff).iter().any(|(_, b)| b[0] == CMD_ADD_UPDATE_CONTACT));
    ack_writes(&mut session, &eff, now + 100);
    session.on_frame(&[RESP_OK], now + 105);
    let snap = session.snapshot();
    assert_eq!(snap.contacts[0].out_path_len, 2);
    assert!(snap.contacts[0].out_path.starts_with("ddee"));
    assert_eq!(
        snap.routing.contacts.get(&alice_hex).and_then(|p| p.manual.as_deref()),
        Some("2:ddee")
    );

    // Manual route must NOT be swept even when default reset is 5 min and 10 min elapse
    let eff = session.set_routing_defaults(Some(5), false, now + 120);
    assert!(sent_frames(&eff).is_empty());
    let eff = session.sweep_stale_routes(now + 120 + 10 * 60_000);
    assert!(sent_frames(&eff).is_empty());

    // 2. Pin flood -> immediately resets path on radio; unpin -> restores manual route!
    let eff = session.set_flood_pinned(&alice_hex, true, now + 200);
    assert!(sent_frames(&eff).iter().any(|(_, b)| b[0] == CMD_RESET_PATH));
    ack_writes(&mut session, &eff, now + 200);
    session.on_frame(&[RESP_OK], now + 205);
    assert_eq!(session.snapshot().contacts[0].out_path_len, 0xFF);
    assert!(session.snapshot().routing.contacts[&alice_hex].flood);

    // PathDiscoveryResponse while flood-pinned records discovery with kept=false and keeps path unknown
    let mut pd = ByteWriter::new();
    pd.u8(PUSH_PATH_DISCOVERY_RESPONSE)
        .u8(0)
        .bytes(&alice_key[..6])
        .u8(1)
        .bytes(&[0xEE])
        .u8(1)
        .bytes(&[0xDD]);
    let eff = session.on_frame(&pd.into_bytes(), now + 220);
    ack_writes(&mut session, &eff, now + 220);
    session.on_frame(&[RESP_OK], now + 225);
    let last_pd = session.snapshot().last_path_discovery.expect("discovery recorded");
    assert!(!last_pd.kept);
    assert_eq!(last_pd.out_path, "ee");
    assert_eq!(last_pd.in_path, "dd");

    // Unpin flood -> restores manual 2-hop route (ddee)
    let eff = session.set_flood_pinned(&alice_hex, false, now + 240);
    assert!(sent_frames(&eff).iter().any(|(_, b)| b[0] == CMD_ADD_UPDATE_CONTACT));
    ack_writes(&mut session, &eff, now + 240);
    session.on_frame(&[RESP_OK], now + 245);
    assert_eq!(session.snapshot().contacts[0].out_path_len, 2);

    // 3. Switch back to learned routes -> after 6 min (> 5 min default), sweep drops it!
    session.use_learned_routes(&alice_hex, now + 300);
    let eff = session.sweep_stale_routes(now + 300 + 6 * 60_000);
    assert!(sent_frames(&eff).iter().any(|(_, b)| b[0] == CMD_RESET_PATH));
    ack_writes(&mut session, &eff, now + 300 + 6 * 60_000);
    session.on_frame(&[RESP_OK], now + 300 + 6 * 60_000 + 5);
    assert_eq!(session.snapshot().contacts[0].out_path_len, 0xFF);

    // 4. Tagged trace records RTT accurately
    let eff = session.send_trace_path_tagged(0x12345678, &[0xDD], 0, now + 500);
    assert!(sent_frames(&eff).iter().any(|(_, b)| b[0] == CMD_SEND_TRACE_PATH));
    ack_writes(&mut session, &eff, now + 500);
    let mut sent = ByteWriter::new();
    sent.u8(RESP_SENT).u8(0).u32(0x12345678).u32(2500);
    session.on_frame(&sent.into_bytes(), now + 510);

    let mut td = ByteWriter::new();
    td.u8(PUSH_TRACE_DATA)
        .u8(0)
        .u8(1)
        .u8(0)
        .u32(0x12345678)
        .u32(0)
        .bytes(&[0xDD])
        .i8(24)
        .i8(20);
    session.on_frame(&td.into_bytes(), now + 850);
    let tr = session.snapshot().last_trace.expect("trace recorded");
    assert_eq!(tr.tag, 0x12345678);
    assert_eq!(tr.rtt_ms, Some(350));
    assert_eq!(tr.snrs, vec![6.0, 5.0]);
}

#[test]
fn peer_data_guard_enforces_queue_turnaround_cooldown_and_limits() {
    use meshcore_protocol::codes::{
        CMD_MCRS, CMD_RESET_PATH, MCRS_SUB_INFO, MCRS_SUB_PEER_DATA_WAITING,
        MCRS_SUB_SEND_PEER_DATA, MCRS_SUB_SYNC_PEER_DATA, PUSH_LOG_RX_DATA, PUSH_MCRS,
        PUSH_SEND_CONFIRMED, RESP_MCRS,
    };
    use meshcore_protocol::mcrs::{BOARD_HELTEC_V3, CAP_PEER_DATA, ROLE_COMPANION};
    use meshcore_session::{PeerDataPolicy, PeerDataSendOptions};

    let mut session = MeshSession::new("Ommesh");
    let mut policy = PeerDataPolicy::default();
    policy.fixed_random = Some(0.5);
    session.set_peer_data_policy(policy);

    let now = 1_750_000_000_000i64;
    let peer_key = [0xAAu8; 32];
    let peer_hex = peer_key.iter().map(|b| format!("{b:02x}")).collect::<String>();
    let peer_prefix = &peer_hex[..12];

    let eff = session.connect(now);
    ack_writes(&mut session, &eff, now);
    // Use Omsk LoRa preset: BW 62.5 kHz, SF 7, CR 4/7 (~160ms per 22-byte packet)
    let mut si = ByteWriter::new();
    si.u8(RESP_SELF_INFO)
        .u8(ADV_TYPE_CHAT)
        .i8(20)
        .i8(22)
        .bytes(&[0x11; 32])
        .i32(55_000_000)
        .i32(73_000_000)
        .u8(0)
        .u8(0)
        .u8(0)
        .u8(0)
        .u32(868_731)
        .u32(62_500)
        .u8(7)
        .u8(7)
        .string("Me");
    let eff = session.on_frame(&si.into_bytes(), now + 10);
    ack_writes(&mut session, &eff, now + 10);

    let mut dev = ByteWriter::new();
    dev.u8(RESP_DEVICE_INFO)
        .u8(14)
        .u8(100)
        .u8(2)
        .u32(0)
        .fixed_string("2026-04-01", 12)
        .fixed_string("Heltec", 40)
        .fixed_string("v1.18.0-rs", 20);
    let eff = session.on_frame(&dev.into_bytes(), now + 20);
    ack_writes(&mut session, &eff, now + 20);
    let eff = session.on_frame(&[RESP_OK], now + 25);
    ack_writes(&mut session, &eff, now + 25);
    let eff = session.on_frame(&[RESP_CONTACTS_START, 0, 0, 0, 0], now + 30);
    ack_writes(&mut session, &eff, now + 30);
    // Add peer with direct 0-hop route
    let mut cf = ByteWriter::new();
    cf.u8(RESP_CONTACT)
        .bytes(&peer_key)
        .u8(1)
        .u8(0)
        .u8(0) // out_path_len = 0 (direct 0-hop)
        .zeros(MAX_PATH_SIZE)
        .fixed_string("Peer", 32)
        .u32(1_730_000_000)
        .i32(55_010_000)
        .i32(73_020_000)
        .u32(1_730_000_010);
    let eff = session.on_frame(&cf.into_bytes(), now + 32);
    ack_writes(&mut session, &eff, now + 32);
    let eff = session.on_frame(&[RESP_END_OF_CONTACTS, 0, 0, 0, 0], now + 35);
    ack_writes(&mut session, &eff, now + 35);
    let eff = session.on_frame(&[RESP_BATT_AND_STORAGE, 0x00, 0x0F, 1, 0, 0, 0, 10, 0, 0, 0], now + 40);
    ack_writes(&mut session, &eff, now + 40);
    let eff = session.on_frame(&[RESP_DEFAULT_FLOOD_SCOPE, 0, 0], now + 45);
    ack_writes(&mut session, &eff, now + 45);
    let mut mcrs_info = ByteWriter::new();
    mcrs_info
        .u8(RESP_MCRS)
        .u8(MCRS_SUB_INFO)
        .u8(3)
        .u8(BOARD_HELTEC_V3)
        .u8(ROLE_COMPANION)
        .u32(1)
        .u32(CAP_PEER_DATA)
        .u8(5)
        .bytes(b"1.0.0");
    let eff = session.on_frame(&mcrs_info.into_bytes(), now + 50);
    ack_writes(&mut session, &eff, now + 50);
    for idx in 0..2u8 {
        let mut ch = ByteWriter::new();
        ch.u8(RESP_CHANNEL_INFO).u8(idx).fixed_string("Public", 32).bytes(&[idx + 1; 16]);
        let eff = session.on_frame(&ch.into_bytes(), now + 55 + idx as i64);
        ack_writes(&mut session, &eff, now + 55 + idx as i64);
    }
    let eff = session.on_frame(&[RESP_NO_MORE_MESSAGES], now + 60);
    ack_writes(&mut session, &eff, now + 60);
    let eff = session.on_frame(&[RESP_MCRS, MCRS_SUB_SYNC_PEER_DATA], now + 65);
    ack_writes(&mut session, &eff, now + 65);
    assert_eq!(session.status(), SessionStatus::Ready);

    // 1. Incoming peerData enforces 1000ms RX->TX turnaround on immediate auto-reply
    let eff = session.on_frame(&[PUSH_MCRS, MCRS_SUB_PEER_DATA_WAITING], now + 1_000);
    ack_writes(&mut session, &eff, now + 1_000);
    let mut rx = ByteWriter::new();
    rx.u8(RESP_MCRS)
        .u8(MCRS_SUB_SYNC_PEER_DATA)
        .i8(28)
        .bytes(&peer_key[..6])
        .u8(0)
        .u32(1_750_000_001)
        .u16(0x0102)
        .u8(4)
        .bytes(&[5, 1, 2, 3]);
    let eff = session.on_frame(&rx.into_bytes(), now + 1_010);
    assert!(eff.iter().any(|e| matches!(e, SessionEffect::PeerDataReceived { .. })));
    ack_writes(&mut session, &eff, now + 1_010);
    let eff = session.on_frame(&[RESP_MCRS, MCRS_SUB_SYNC_PEER_DATA], now + 1_015);
    ack_writes(&mut session, &eff, now + 1_015);

    // Immediate auto-reply at +50ms must be deferred (~950ms), NOT sent on air!
    let (res1, eff) = session
        .send_peer_data_with_options(
            peer_prefix,
            0x0102,
            &[6, 1, 2, 3],
            PeerDataSendOptions::default(),
            now + 1_060,
        )
        .expect("deferred send");
    assert!(res1.queued);
    assert!(sent_frames(&eff).is_empty(), "must not TX during turnaround");
    let pump_timer = eff
        .iter()
        .find_map(|e| match e {
            SessionEffect::SetTimer { timer_id, millis } if *millis >= 900 => Some(*timer_id),
            _ => None,
        })
        .expect("turnaround pump timer scheduled");
    assert!(eff.iter().any(|e| matches!(
        e,
        SessionEffect::PeerDataDelivery { update }
            if update.packet_id == res1.packet_id
                && update.status == "deferred"
                && update.reason.as_deref() == Some("turnaround")
    )));

    // 2. Identical payload coalesces instead of duplicating; different payload queues behind head
    let (dup, dup_eff) = session
        .send_peer_data_with_options(
            peer_prefix,
            0x0102,
            &[6, 1, 2, 3],
            PeerDataSendOptions::default(),
            now + 1_070,
        )
        .expect("coalesce");
    assert!(dup.coalesced);
    assert_eq!(dup.packet_id, res1.packet_id);
    assert!(dup_eff.is_empty());

    let (res2, eff2) = session
        .send_peer_data_with_options(
            peer_prefix,
            0x0102,
            &[10, 1],
            PeerDataSendOptions {
                replace_key: Some("sync".into()),
                ..Default::default()
            },
            now + 1_080,
        )
        .expect("queued second");
    assert!(res2.queued);
    assert!(sent_frames(&eff2).is_empty());

    // 3. replaceKey supersedes queued sync packet
    let (_res3, eff3) = session
        .send_peer_data_with_options(
            peer_prefix,
            0x0102,
            &[10, 2],
            PeerDataSendOptions {
                replace_key: Some("sync".into()),
                ..Default::default()
            },
            now + 1_090,
        )
        .expect("replace sync");
    assert!(eff3.iter().any(|e| matches!(
        e,
        SessionEffect::PeerDataDelivery { update }
            if update.packet_id == res2.packet_id && update.status == "replaced"
    )));

    // Route status reports real queuedCount = 2, mode = direct, healthy = true
    let rs = session
        .peer_data_route_status(peer_prefix, now + 1_100)
        .expect("route status");
    assert_eq!(rs.mode, "direct");
    assert_eq!(rs.hops, Some(0));
    assert!(rs.healthy);
    assert_eq!(rs.queued_count, 2);

    // 4. When turnaround timer fires at now + 2_010, ONLY head (res1) transmits (in-flight = 1)
    let eff = session.on_timeout(pump_timer, now + 2_010);
    let frames = sent_frames(&eff);
    assert_eq!(frames.len(), 1);
    assert_eq!(frames[0].1[0], CMD_MCRS);
    assert_eq!(frames[0].1[1], MCRS_SUB_SEND_PEER_DATA);
    ack_writes(&mut session, &eff, now + 2_010);

    let mut sent_resp = ByteWriter::new();
    sent_resp
        .u8(RESP_MCRS)
        .u8(MCRS_SUB_SEND_PEER_DATA)
        .u8(0)
        .u32(0x1111_2222)
        .u32(3000);
    let eff = session.on_frame(&sent_resp.into_bytes(), now + 2_020);
    ack_writes(&mut session, &eff, now + 2_020);
    // res3 still queued (not transmitted while res1 is awaiting ACK!)
    assert!(sent_frames(&eff).is_empty());

    // 5. ACK for res1 immediately pumps res3
    let mut ack = ByteWriter::new();
    ack.u8(PUSH_SEND_CONFIRMED).u32(0x1111_2222).u32(250);
    let eff = session.on_frame(&ack.into_bytes(), now + 2_270);
    assert!(eff.iter().any(|e| matches!(
        e,
        SessionEffect::PeerDataDelivery { update }
            if update.packet_id == res1.packet_id && update.status == "delivered"
    )));
    let frames = sent_frames(&eff);
    assert_eq!(frames.len(), 1, "res3 should pump right after res1 ACK");
    ack_writes(&mut session, &eff, now + 2_270);

    // Radio answers res3 sent; let res3 time out across retries -> attempt 1 direct, attempt 2 resets path + floods!
    let mut sent3 = ByteWriter::new();
    sent3
        .u8(RESP_MCRS)
        .u8(MCRS_SUB_SEND_PEER_DATA)
        .u8(0)
        .u32(0x3333_4444)
        .u32(3000);
    let eff = session.on_frame(&sent3.into_bytes(), now + 2_280);
    let retry1_timer = eff
        .iter()
        .find_map(|e| match e {
            SessionEffect::SetTimer { timer_id, millis } if *millis >= 6_000 => Some(*timer_id),
            _ => None,
        })
        .expect("retry1 timer");

    // Fire attempt 1 retry (still direct, no reset_path yet)
    let eff = session.on_timeout(retry1_timer, now + 8_280);
    let frames = sent_frames(&eff);
    assert_eq!(frames.len(), 1);
    assert_eq!(frames[0].1[0], CMD_MCRS);
    ack_writes(&mut session, &eff, now + 8_280);
    let mut sent3_r1 = ByteWriter::new();
    sent3_r1
        .u8(RESP_MCRS)
        .u8(MCRS_SUB_SEND_PEER_DATA)
        .u8(0)
        .u32(0x3333_4445)
        .u32(3000);
    let eff = session.on_frame(&sent3_r1.into_bytes(), now + 8_290);
    let retry2_timer = eff
        .iter()
        .find_map(|e| match e {
            SessionEffect::SetTimer { timer_id, millis } if *millis >= 15_000 => Some(*timer_id),
            _ => None,
        })
        .expect("retry2 backoff timer >= 15s");

    // Fire attempt 2 retry -> triggers path discovery (CMD_RESET_PATH queued before MCRS send)
    let eff = session.on_timeout(retry2_timer, now + 23_290);
    let frames = sent_frames(&eff);
    assert_eq!(frames[0].1[0], CMD_RESET_PATH);
    ack_writes(&mut session, &eff, now + 23_290);
    // Complete ResetPath -> radio receives queued MCRS flood send
    let eff = session.on_frame(&[RESP_OK], now + 23_300);
    assert!(sent_frames(&eff).iter().any(|(_, b)| b[0] == CMD_MCRS && b[1] == MCRS_SUB_SEND_PEER_DATA));
    ack_writes(&mut session, &eff, now + 23_300);
    let mut sent3_flood = ByteWriter::new();
    sent3_flood
        .u8(RESP_MCRS)
        .u8(MCRS_SUB_SEND_PEER_DATA)
        .u8(1) // flood = true
        .u32(0x3333_4446)
        .u32(8000);
    let eff = session.on_frame(&sent3_flood.into_bytes(), now + 23_310);
    let flood_ack_timer = eff
        .iter()
        .find_map(|e| match e {
            SessionEffect::SetTimer { timer_id, millis } if *millis >= 12_000 => Some(*timer_id),
            _ => None,
        })
        .expect("flood ack wait timer");
    // Flood ACK confirms res3 -> flood cooldown now active (~90s)
    let mut ack3 = ByteWriter::new();
    ack3.u8(PUSH_SEND_CONFIRMED).u32(0x3333_4446).u32(500);
    let eff = session.on_frame(&ack3.into_bytes(), now + 23_800);
    assert!(eff.iter().any(|e| matches!(e, SessionEffect::CancelTimer { timer_id } if *timer_id == flood_ack_timer)));
    let rs = session.peer_data_route_status(peer_prefix, now + 24_000).unwrap();
    assert_eq!(rs.mode, "flood");
    assert!(rs.flood_cooldown_remaining_ms > 80_000);

    // 6. Oversized payload (> 64B) and directOnly are rejected on flood route
    let big = vec![0x42u8; 80];
    assert!(session
        .send_peer_data_with_options(peer_prefix, 0x0102, &big, PeerDataSendOptions::default(), now + 24_000)
        .is_err());
    assert!(session
        .send_peer_data_with_options(
            peer_prefix,
            0x0102,
            &[1, 2],
            PeerDataSendOptions {
                direct_only: true,
                ..Default::default()
            },
            now + 24_000
        )
        .is_err());

    // 7. Heavy LogRxData marks channel busy
    for i in 0..12 {
        let mut rx_log = ByteWriter::new();
        rx_log.u8(PUSH_LOG_RX_DATA).i8(10).i8(-90).bytes(&[0x05; 24]);
        session.on_frame(&rx_log.into_bytes(), now + 25_000 + i * 100);
    }
    let rs_busy = session.peer_data_route_status(peer_prefix, now + 26_500).unwrap();
    assert!(rs_busy.channel_busy);
    assert!(rs_busy.airtime_wait_ms >= 2_500);
}

#[test]
fn path_discovery_response_pushes_updated_contact_to_radio_when_kept_and_changed() {
    let mut session = MeshSession::new("test");
    let now = 1_750_000_000_000i64;
    let self_key = [0x11u8; 32];
    let alice_key = [0x22u8; 32];
    let alice_hex = alice_key.iter().map(|b| format!("{b:02x}")).collect::<String>();

    let eff = session.connect(now);
    ack_writes(&mut session, &eff, now);
    let eff = session.on_frame(&build_self_info("Me", &self_key), now + 10);
    ack_writes(&mut session, &eff, now + 10);
    let eff = session.on_frame(&build_device_info(1), now + 20);
    ack_writes(&mut session, &eff, now + 20);
    let eff = session.on_frame(&[RESP_OK], now + 25);
    ack_writes(&mut session, &eff, now + 25);

    let mut cs = ByteWriter::new();
    cs.u8(RESP_CONTACTS_START).u32(1);
    session.on_frame(&cs.into_bytes(), now + 30);
    let mut alice_path = [0u8; 64];
    alice_path[0] = 0xAA;
    let mut c_frame = ByteWriter::new();
    c_frame
        .u8(RESP_CONTACT)
        .bytes(&alice_key)
        .u8(ADV_TYPE_CHAT)
        .u8(0)
        .u8(1)
        .bytes(&alice_path)
        .fixed_string("Alice", 32)
        .u32(1_750_000_000)
        .i32(55_000_000)
        .i32(73_000_000)
        .u32(1_750_000_000);
    session.on_frame(&c_frame.into_bytes(), now + 31);
    let mut ce = ByteWriter::new();
    ce.u8(RESP_END_OF_CONTACTS).u32(1_750_000_000);
    let eff = session.on_frame(&ce.into_bytes(), now + 32);
    ack_writes(&mut session, &eff, now + 32);
    let eff = session.on_frame(&build_batt(4000), now + 35);
    ack_writes(&mut session, &eff, now + 35);
    let eff = session.on_frame(&[RESP_DEFAULT_FLOOD_SCOPE, 0, 0], now + 38);
    ack_writes(&mut session, &eff, now + 38);
    let eff = session.on_frame(&build_channel_info(0, "Public", &[1u8; 16]), now + 40);
    ack_writes(&mut session, &eff, now + 40);
    session.on_frame(&[RESP_NO_MORE_MESSAGES], now + 45);
    assert_eq!(session.status(), SessionStatus::Ready);

    // 1. PathDiscoveryResponse with a NEW route (kept=true, changed=true) must update memory
    // AND push CMD_ADD_UPDATE_CONTACT to the radio.
    let mut pd = ByteWriter::new();
    pd.u8(PUSH_PATH_DISCOVERY_RESPONSE)
        .u8(0)
        .bytes(&alice_key[..6])
        .u8(2)
        .bytes(&[0xBB, 0xCC])
        .u8(1)
        .bytes(&[0xDD]);
    let eff = session.on_frame(&pd.into_bytes(), now + 100);
    let frames = sent_frames(&eff);
    let add_cmd = frames
        .iter()
        .find(|(_, b)| b.first().copied() == Some(CMD_ADD_UPDATE_CONTACT))
        .expect("discovered route must be pushed via CMD_ADD_UPDATE_CONTACT");
    // CMD_ADD_UPDATE_CONTACT layout: [cmd(1), pubkey(32), kind(1), flags(1), out_path_len(1), out_path(64), ...]
    assert_eq!(add_cmd.1[35], 2);
    assert_eq!(&add_cmd.1[36..38], &[0xBB, 0xCC]);
    ack_writes(&mut session, &eff, now + 100);
    session.on_frame(&[RESP_OK], now + 105);

    let snap = session.snapshot();
    let alice = snap.contacts.iter().find(|c| c.public_key == alice_hex).unwrap();
    assert_eq!(alice.out_path_len, 2);
    assert_eq!(alice.out_path.len(), 128);
    assert!(alice.out_path.starts_with("bbcc"));
    assert_eq!(alice.path_since, Some(now + 100));
    let last_pd = snap.last_path_discovery.expect("discovery recorded");
    assert!(last_pd.kept);
    assert!(last_pd.changed);
    assert_eq!(last_pd.out_path, "bbcc");
    assert_eq!(last_pd.in_path, "dd");

    // 2. Same route discovered again (kept=true, changed=false) refreshes path_since in memory
    // WITHOUT pushing CMD_ADD_UPDATE_CONTACT.
    let mut pd_same = ByteWriter::new();
    pd_same
        .u8(PUSH_PATH_DISCOVERY_RESPONSE)
        .u8(0)
        .bytes(&alice_key[..6])
        .u8(2)
        .bytes(&[0xBB, 0xCC])
        .u8(1)
        .bytes(&[0xDD]);
    let eff = session.on_frame(&pd_same.into_bytes(), now + 200);
    assert!(
        sent_frames(&eff).is_empty(),
        "unchanged discovery must not push CMD_ADD_UPDATE_CONTACT"
    );
    let snap = session.snapshot();
    let alice = snap.contacts.iter().find(|c| c.public_key == alice_hex).unwrap();
    assert_eq!(alice.path_since, Some(now + 200));
    let last_pd = snap.last_path_discovery.expect("discovery recorded");
    assert!(last_pd.kept);
    assert!(!last_pd.changed);

    // 3. With a manual route set, PathDiscoveryResponse keeps kept=false and sends nothing.
    let eff = session.set_contact_route(&alice_hex, 2, "ddee", None, now + 300);
    ack_writes(&mut session, &eff, now + 300);
    session.on_frame(&[RESP_OK], now + 305);

    let mut pd_over_manual = ByteWriter::new();
    pd_over_manual
        .u8(PUSH_PATH_DISCOVERY_RESPONSE)
        .u8(0)
        .bytes(&alice_key[..6])
        .u8(1)
        .bytes(&[0xEE])
        .u8(1)
        .bytes(&[0xFF]);
    let eff = session.on_frame(&pd_over_manual.into_bytes(), now + 400);
    assert!(sent_frames(&eff).is_empty());
    let snap = session.snapshot();
    let alice = snap.contacts.iter().find(|c| c.public_key == alice_hex).unwrap();
    assert_eq!(alice.out_path_len, 2);
    assert!(alice.out_path.starts_with("ddee"));
    assert!(!snap.last_path_discovery.unwrap().kept);
}

#[test]
fn manual_route_preserved_and_pushed_back_on_get_contacts_and_path_updated() {
    let mut session = MeshSession::new("test");
    let now = 1_750_000_000_000i64;
    let self_key = [0x11u8; 32];
    let alice_key = [0x33u8; 32];
    let alice_hex = alice_key.iter().map(|b| format!("{b:02x}")).collect::<String>();

    let build_alice = |path_len: u8, path_prefix: &[u8], name: &str| -> Vec<u8> {
        let mut path = [0u8; 64];
        path[..path_prefix.len()].copy_from_slice(path_prefix);
        let mut w = ByteWriter::new();
        w.u8(RESP_CONTACT)
            .bytes(&alice_key)
            .u8(ADV_TYPE_CHAT)
            .u8(0)
            .u8(path_len)
            .bytes(&path)
            .fixed_string(name, 32)
            .u32(1_750_000_000)
            .i32(55_000_000)
            .i32(73_000_000)
            .u32(1_750_000_100);
        w.into_bytes()
    };

    let eff = session.connect(now);
    ack_writes(&mut session, &eff, now);
    let eff = session.on_frame(&build_self_info("Me", &self_key), now + 10);
    ack_writes(&mut session, &eff, now + 10);
    let eff = session.on_frame(&build_device_info(1), now + 20);
    ack_writes(&mut session, &eff, now + 20);
    let eff = session.on_frame(&[RESP_OK], now + 25);
    ack_writes(&mut session, &eff, now + 25);

    let mut cs = ByteWriter::new();
    cs.u8(RESP_CONTACTS_START).u32(1);
    session.on_frame(&cs.into_bytes(), now + 30);
    session.on_frame(&build_alice(1, &[0xAA], "Alice"), now + 31);
    let mut ce = ByteWriter::new();
    ce.u8(RESP_END_OF_CONTACTS).u32(1_750_000_100);
    let eff = session.on_frame(&ce.into_bytes(), now + 32);
    ack_writes(&mut session, &eff, now + 32);
    let eff = session.on_frame(&build_batt(4000), now + 35);
    ack_writes(&mut session, &eff, now + 35);
    let eff = session.on_frame(&[RESP_DEFAULT_FLOOD_SCOPE, 0, 0], now + 38);
    ack_writes(&mut session, &eff, now + 38);
    let eff = session.on_frame(&build_channel_info(0, "Public", &[1u8; 16]), now + 40);
    ack_writes(&mut session, &eff, now + 40);
    session.on_frame(&[RESP_NO_MORE_MESSAGES], now + 45);
    assert_eq!(session.status(), SessionStatus::Ready);

    // Set hand-set manual route 2:ddee (not flood-pinned).
    let eff = session.set_contact_route(&alice_hex, 2, "ddee", None, now + 100);
    ack_writes(&mut session, &eff, now + 100);
    session.on_frame(&[RESP_OK], now + 105);
    assert_eq!(
        session.snapshot().routing.contacts.get(&alice_hex).and_then(|p| p.manual.as_deref()),
        Some("2:ddee")
    );

    // 1. GetContacts reports Alice with a different route (1:aa) and updated name ("Alice v2").
    // Must keep new name, restore manual route 2:ddee in memory, and push CMD_ADD_UPDATE_CONTACT.
    let eff = session.refresh_contacts(now + 200);
    ack_writes(&mut session, &eff, now + 200);
    let mut cs2 = ByteWriter::new();
    cs2.u8(RESP_CONTACTS_START).u32(1);
    session.on_frame(&cs2.into_bytes(), now + 210);
    session.on_frame(&build_alice(1, &[0xAA], "Alice v2"), now + 211);
    let mut ce2 = ByteWriter::new();
    ce2.u8(RESP_END_OF_CONTACTS).u32(1_750_000_200);
    let eff = session.on_frame(&ce2.into_bytes(), now + 212);

    let frames = sent_frames(&eff);
    let add_cmd = frames
        .iter()
        .find(|(_, b)| b.first().copied() == Some(CMD_ADD_UPDATE_CONTACT))
        .expect("GetContacts overwrite of manual route must push CMD_ADD_UPDATE_CONTACT");
    assert_eq!(add_cmd.1[35], 2);
    assert_eq!(&add_cmd.1[36..38], &[0xDD, 0xEE]);
    ack_writes(&mut session, &eff, now + 212);
    session.on_frame(&[RESP_OK], now + 215);

    let snap = session.snapshot();
    let alice = snap.contacts.iter().find(|c| c.public_key == alice_hex).unwrap();
    assert_eq!(alice.name, "Alice v2");
    assert_eq!(alice.out_path_len, 2);
    assert!(alice.out_path.starts_with("ddee"));

    // 2. PathUpdated push -> getContactByKey returns radio's overwritten route (1:bb).
    // Must restore manual route 2:ddee in memory AND push CMD_ADD_UPDATE_CONTACT back to radio.
    let mut pu = ByteWriter::new();
    pu.u8(PUSH_PATH_UPDATED).bytes(&alice_key);
    let eff = session.on_frame(&pu.into_bytes(), now + 300);
    assert!(sent_frames(&eff).iter().any(|(_, b)| b[0] == CMD_GET_CONTACT_BY_KEY));
    ack_writes(&mut session, &eff, now + 300);

    let eff = session.on_frame(&build_alice(1, &[0xBB], "Alice v2"), now + 310);
    let frames = sent_frames(&eff);
    let add_cmd = frames
        .iter()
        .find(|(_, b)| b.first().copied() == Some(CMD_ADD_UPDATE_CONTACT))
        .expect("PathUpdated overwrite of manual route must push CMD_ADD_UPDATE_CONTACT");
    assert_eq!(add_cmd.1[35], 2);
    assert_eq!(&add_cmd.1[36..38], &[0xDD, 0xEE]);
    ack_writes(&mut session, &eff, now + 310);
    session.on_frame(&[RESP_OK], now + 315);

    let snap = session.snapshot();
    let alice = snap.contacts.iter().find(|c| c.public_key == alice_hex).unwrap();
    assert_eq!(alice.out_path_len, 2);
    assert!(alice.out_path.starts_with("ddee"));

    // 3. When radio already reports the matching manual route (2:ddee), do NOT send CMD_ADD_UPDATE_CONTACT.
    let mut pu_same = ByteWriter::new();
    pu_same.u8(PUSH_PATH_UPDATED).bytes(&alice_key);
    let eff = session.on_frame(&pu_same.into_bytes(), now + 400);
    ack_writes(&mut session, &eff, now + 400);
    let eff = session.on_frame(&build_alice(2, &[0xDD, 0xEE], "Alice v2"), now + 410);
    assert!(
        sent_frames(&eff).is_empty(),
        "matching manual route must not trigger redundant CMD_ADD_UPDATE_CONTACT"
    );

    // 4. When flood-pinned (even with saved manual route), PathUpdated drops route via CMD_RESET_PATH
    // instead of restoring manual route.
    let eff = session.set_flood_pinned(&alice_hex, true, now + 500);
    ack_writes(&mut session, &eff, now + 500);
    session.on_frame(&[RESP_OK], now + 505);

    let mut pu_flood = ByteWriter::new();
    pu_flood.u8(PUSH_PATH_UPDATED).bytes(&alice_key);
    let eff = session.on_frame(&pu_flood.into_bytes(), now + 600);
    ack_writes(&mut session, &eff, now + 600);
    let eff = session.on_frame(&build_alice(1, &[0xCC], "Alice v2"), now + 610);
    let frames = sent_frames(&eff);
    assert!(frames.iter().any(|(_, b)| b[0] == CMD_RESET_PATH));
    assert!(!frames.iter().any(|(_, b)| b[0] == CMD_ADD_UPDATE_CONTACT));
}

fn setup_ready_session_with_alice(
    now: i64,
    alice_key: &[u8; 32],
    initial_path_len: u8,
    initial_path: &[u8],
) -> (MeshSession, String) {
    let mut session = MeshSession::new("test");
    let self_key = [0x11u8; 32];
    let alice_hex = alice_key.iter().map(|b| format!("{b:02x}")).collect::<String>();

    let mut path = [0u8; 64];
    path[..initial_path.len()].copy_from_slice(initial_path);
    let mut alice_frame = ByteWriter::new();
    alice_frame
        .u8(RESP_CONTACT)
        .bytes(alice_key)
        .u8(ADV_TYPE_CHAT)
        .u8(0)
        .u8(initial_path_len)
        .bytes(&path)
        .fixed_string("Alice", 32)
        .u32(1_750_000_000)
        .i32(55_000_000)
        .i32(73_000_000)
        .u32(1_750_000_100);

    let eff = session.connect(now);
    ack_writes(&mut session, &eff, now);
    let eff = session.on_frame(&build_self_info("Me", &self_key), now + 10);
    ack_writes(&mut session, &eff, now + 10);
    let eff = session.on_frame(&build_device_info(1), now + 20);
    ack_writes(&mut session, &eff, now + 20);
    let eff = session.on_frame(&[RESP_OK], now + 25);
    ack_writes(&mut session, &eff, now + 25);

    let mut cs = ByteWriter::new();
    cs.u8(RESP_CONTACTS_START).u32(1);
    session.on_frame(&cs.into_bytes(), now + 30);
    session.on_frame(&alice_frame.into_bytes(), now + 31);
    let mut ce = ByteWriter::new();
    ce.u8(RESP_END_OF_CONTACTS).u32(1_750_000_100);
    let eff = session.on_frame(&ce.into_bytes(), now + 32);
    ack_writes(&mut session, &eff, now + 32);
    let eff = session.on_frame(&build_batt(4000), now + 35);
    ack_writes(&mut session, &eff, now + 35);
    let eff = session.on_frame(&[RESP_DEFAULT_FLOOD_SCOPE, 0, 0], now + 38);
    ack_writes(&mut session, &eff, now + 38);
    let eff = session.on_frame(&build_channel_info(0, "Public", &[1u8; 16]), now + 40);
    ack_writes(&mut session, &eff, now + 40);
    session.on_frame(&[RESP_NO_MORE_MESSAGES], now + 45);
    assert_eq!(session.status(), SessionStatus::Ready);

    (session, alice_hex)
}

#[test]
fn direct_zero_hop_route_in_2_byte_hash_mode_does_not_repush_on_get_contacts() {
    let now = 1_750_000_000_000i64;
    let alice_key = [0x44u8; 32];
    // Start Alice with a 2-byte hash route (mode=1 -> 0x41) so contact_hash_bytes() is 2.
    let (mut session, alice_hex) =
        setup_ready_session_with_alice(now, &alice_key, (1 << 6) | 1, &[0xAA, 0xBB]);

    // Apply a 0-hop direct route via routing engine (uses encode_route(&[], 2))
    // AND also test setting 0x40 directly via set_contact_route.
    let (ok, eff) = session.routing_set_route(&alice_hex, &[], None, now + 100);
    assert!(ok, "routing_set_route for 0-hop direct route must succeed");
    let add_cmd = sent_frames(&eff)
        .into_iter()
        .find(|(_, b)| b.first().copied() == Some(CMD_ADD_UPDATE_CONTACT))
        .expect("direct route must push CMD_ADD_UPDATE_CONTACT");
    assert_eq!(add_cmd.1[35], 0x00, "0-hop direct route must encode out_path_len = 0x00");
    ack_writes(&mut session, &eff, now + 100);
    session.on_frame(&[RESP_OK], now + 105);

    assert_eq!(
        session
            .snapshot()
            .routing
            .contacts
            .get(&alice_hex)
            .and_then(|p| p.manual.as_deref()),
        Some("0:")
    );

    // Even if a caller passes 0x40 (0 hops with 2-byte hash mode bits), it normalizes to 0x00 / "0:".
    let eff = session.set_contact_route(&alice_hex, 0x40, "", None, now + 150);
    let add_cmd = sent_frames(&eff)
        .into_iter()
        .find(|(_, b)| b.first().copied() == Some(CMD_ADD_UPDATE_CONTACT))
        .expect("set_contact_route(0x40) must push normalized 0x00");
    assert_eq!(add_cmd.1[35], 0x00);
    ack_writes(&mut session, &eff, now + 150);
    session.on_frame(&[RESP_OK], now + 155);

    // Now GetContacts returns Alice with out_path_len = 0x00.
    // Must NOT trigger a repeated CMD_ADD_UPDATE_CONTACT re-push.
    let eff = session.refresh_contacts(now + 200);
    ack_writes(&mut session, &eff, now + 200);
    let mut cs = ByteWriter::new();
    cs.u8(RESP_CONTACTS_START).u32(1);
    session.on_frame(&cs.into_bytes(), now + 210);
    let mut alice_direct = ByteWriter::new();
    alice_direct
        .u8(RESP_CONTACT)
        .bytes(&alice_key)
        .u8(ADV_TYPE_CHAT)
        .u8(0)
        .u8(0x00)
        .bytes(&[0u8; 64])
        .fixed_string("Alice", 32)
        .u32(1_750_000_000)
        .i32(55_000_000)
        .i32(73_000_000)
        .u32(1_750_000_200);
    session.on_frame(&alice_direct.into_bytes(), now + 211);
    let mut ce = ByteWriter::new();
    ce.u8(RESP_END_OF_CONTACTS).u32(1_750_000_200);
    let eff = session.on_frame(&ce.into_bytes(), now + 212);
    assert!(
        sent_frames(&eff).is_empty(),
        "0-hop direct route returning out_path_len=0x00 must not re-push CMD_ADD_UPDATE_CONTACT"
    );
}

#[test]
fn set_contact_route_rejects_invalid_and_non_ascii_hex_without_panicking() {
    let now = 1_750_000_000_000i64;
    let alice_key = [0x55u8; 32];
    let (mut session, alice_hex) =
        setup_ready_session_with_alice(now, &alice_key, 1, &[0xAA]);

    // Establish a valid manual route first.
    let eff = session.set_contact_route(&alice_hex, 2, "ddee", None, now + 100);
    ack_writes(&mut session, &eff, now + 100);
    session.on_frame(&[RESP_OK], now + 105);

    let invalid_cases = [
        (2u8, "абвг"),         // multi-byte UTF-8 Cyrillic
        (1u8, "🔥"),           // 4-byte UTF-8 emoji
        (2u8, "zzzz"),         // non-hex ASCII
        (1u8, "abc"),          // odd-length hex
        (2u8, "dd"),           // fewer bytes than required for 2 hops
        ((1 << 6) | 33, "aa"), // hops * hash_size > 64 bytes
    ];

    for (path_len, hex) in invalid_cases {
        let eff = session.set_contact_route(&alice_hex, path_len, hex, None, now + 200);
        assert!(
            eff.is_empty(),
            "invalid set_contact_route({path_len}, {hex:?}) must be a safe no-op"
        );
    }

    let snap = session.snapshot();
    assert_eq!(
        snap.routing
            .contacts
            .get(&alice_hex)
            .and_then(|p| p.manual.as_deref()),
        Some("2:ddee"),
        "invalid inputs must not corrupt policy.manual"
    );
    let alice = snap
        .contacts
        .iter()
        .find(|c| c.public_key == alice_hex)
        .unwrap();
    assert_eq!(alice.out_path_len, 2);
    assert!(alice.out_path.starts_with("ddee"));
}

#[test]
fn path_discovery_respects_manual_policy_even_when_contact_holds_flood() {
    let now = 1_750_000_000_000i64;
    let alice_key = [0x66u8; 32];
    let (mut session, alice_hex) =
        setup_ready_session_with_alice(now, &alice_key, 1, &[0xAA]);

    // Set manual route 2:ddee.
    let eff = session.set_contact_route(&alice_hex, 2, "ddee", None, now + 100);
    ack_writes(&mut session, &eff, now + 100);
    session.on_frame(&[RESP_OK], now + 105);

    // Temporarily put contacts[alice] into flood (0xFF) via reset_contact_path while policy.manual stays set.
    let eff = session.reset_contact_path(&alice_hex, now + 150);
    ack_writes(&mut session, &eff, now + 150);
    session.on_frame(&[RESP_OK], now + 155);

    let snap = session.snapshot();
    let alice = snap
        .contacts
        .iter()
        .find(|c| c.public_key == alice_hex)
        .unwrap();
    assert_eq!(alice.out_path_len, OUT_PATH_UNKNOWN);
    assert_eq!(
        snap.routing
            .contacts
            .get(&alice_hex)
            .and_then(|p| p.manual.as_deref()),
        Some("2:ddee")
    );

    // Incoming PathDiscoveryResponse must see policy.manual and refuse to keep the discovered route.
    let mut pd = ByteWriter::new();
    pd.u8(PUSH_PATH_DISCOVERY_RESPONSE)
        .u8(0)
        .bytes(&alice_key[..6])
        .u8(1)
        .bytes(&[0xEE])
        .u8(1)
        .bytes(&[0xFF]);
    let eff = session.on_frame(&pd.into_bytes(), now + 200);
    assert!(
        sent_frames(&eff).is_empty(),
        "PathDiscoveryResponse must not push discovered route when policy.manual is configured"
    );
    let snap = session.snapshot();
    let last_pd = snap.last_path_discovery.expect("discovery recorded");
    assert!(!last_pd.kept, "kept must be false when manual_route is set");
    let alice = snap
        .contacts
        .iter()
        .find(|c| c.public_key == alice_hex)
        .unwrap();
    assert_eq!(alice.out_path_len, OUT_PATH_UNKNOWN);
}

#[test]
fn flash_saving_contact_commands_use_saving_timeout() {
    let now = 1_750_000_000_000i64;
    let alice_key = [0x77u8; 32];
    let (mut session, alice_hex) =
        setup_ready_session_with_alice(now, &alice_key, 1, &[0xAA]);

    let saving_ms = meshcore_session::client::SAVING_TIMEOUT_MS;
    assert_eq!(saving_ms, 30_000);

    // 1. push_contact_record (via set_contact_route -> addUpdateContact)
    let eff = session.set_contact_route(&alice_hex, 2, "ddee", None, now + 100);
    let post_ack = ack_writes(&mut session, &eff, now + 100);
    let timer_ms = eff.iter().chain(post_ack.iter()).find_map(|e| match e {
        SessionEffect::SetTimer { millis, .. } => Some(*millis),
        _ => None,
    });
    assert_eq!(
        timer_ms,
        Some(saving_ms),
        "addUpdateContact must schedule 30s saving timeout"
    );
    session.on_frame(&[RESP_OK], now + 105);

    // 2. reset_contact_path (resetPath)
    let eff = session.reset_contact_path(&alice_hex, now + 200);
    let post_ack = ack_writes(&mut session, &eff, now + 200);
    let timer_ms = eff.iter().chain(post_ack.iter()).find_map(|e| match e {
        SessionEffect::SetTimer { millis, .. } => Some(*millis),
        _ => None,
    });
    assert_eq!(
        timer_ms,
        Some(saving_ms),
        "resetPath must schedule 30s saving timeout"
    );
    session.on_frame(&[RESP_OK], now + 205);

    // 3. remove_contact (removeContact)
    let eff = session.remove_contact(&alice_hex, now + 300);
    let post_ack = ack_writes(&mut session, &eff, now + 300);
    let timer_ms = eff.iter().chain(post_ack.iter()).find_map(|e| match e {
        SessionEffect::SetTimer { millis, .. } => Some(*millis),
        _ => None,
    });
    assert_eq!(
        timer_ms,
        Some(saving_ms),
        "removeContact must schedule 30s saving timeout"
    );
    session.on_frame(&[RESP_OK], now + 305);
}
