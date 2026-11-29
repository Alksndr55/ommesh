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
