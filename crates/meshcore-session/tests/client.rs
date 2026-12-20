use meshcore_protocol::{
    bytes::{from_hex, ByteWriter},
    codes::*,
    commands,
    frames::Frame,
};
use meshcore_session::{
    no_room, text_tag, AcceptRule, ClientConfig, ClientEffect, ClientError, FrameKind,
    MeshCoreClient, RequestSpec,
};

fn key() -> Vec<u8> {
    from_hex("0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20").unwrap()
}

fn contact_frame(name: &str) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(RESP_CONTACT)
        .bytes(&key())
        .u8(1)
        .u8(0)
        .u8(0xff)
        .zeros(64)
        .fixed_string(name, 32)
        .u32(0)
        .i32(0)
        .i32(0)
        .u32(5);
    w.into_bytes()
}

fn self_info_frame(pk: &[u8]) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(RESP_SELF_INFO)
        .u8(1)
        .i8(22)
        .i8(22)
        .bytes(pk)
        .i32(0)
        .i32(0)
        .u8(0)
        .u8(0)
        .u8(0)
        .u8(0)
        .u32(869_161)
        .u32(62_500)
        .u8(7)
        .u8(7);
    w.into_bytes()
}

fn curr_time(t: u32) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(RESP_CURR_TIME).u32(t);
    w.into_bytes()
}

fn contacts_start(n: u32) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(RESP_CONTACTS_START).u32(n);
    w.into_bytes()
}

fn end_of_contacts(last_mod: u32) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(RESP_END_OF_CONTACTS).u32(last_mod);
    w.into_bytes()
}

fn channel_info(index: u8, name: &str) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(RESP_CHANNEL_INFO)
        .u8(index)
        .fixed_string(name, 32)
        .zeros(16);
    w.into_bytes()
}

fn sent_frame(tag: u32) -> Vec<u8> {
    let mut w = ByteWriter::new();
    w.u8(RESP_SENT).u8(0).u32(tag).u32(2000);
    w.into_bytes()
}

#[test]
fn command_answered_by_radio_frame_and_busy_tracking() {
    let mut client = MeshCoreClient::new(0, ClientConfig::default());
    assert!(!client.is_busy());

    let (id1, fx1) = client.enqueue(RequestSpec::one(
        "getDeviceTime",
        commands::get_device_time(),
        FrameKind::CurrTime,
    ));
    let (id2, fx2) = client.enqueue(RequestSpec::one(
        "getDeviceTime",
        commands::get_device_time(),
        FrameKind::CurrTime,
    ));
    assert!(client.is_busy());
    assert!(matches!(fx1.as_slice(), [ClientEffect::SendFrame { id, .. }] if *id == id1));
    assert!(fx2.is_empty());

    let _ = client.on_write_done(id1);
    let done1 = client.on_frame(&curr_time(1234), 10);
    assert!(done1.iter().any(|e| matches!(
        e,
        ClientEffect::Completed { id, frames }
            if *id == id1 && frames == &[Frame::CurrTime { time: 1234 }]
    )));
    assert!(done1.iter().any(|e| matches!(e, ClientEffect::SendFrame { id, .. } if *id == id2)));
    assert!(client.is_busy());

    let _ = client.on_write_done(id2);
    let done2 = client.on_frame(&curr_time(5678), 20);
    assert!(done2.iter().any(|e| matches!(e, ClientEffect::Completed { id, .. } if *id == id2)));
    assert!(!client.is_busy());
}

#[test]
fn error_frame_rejects_with_code_and_command_name() {
    let mut client = MeshCoreClient::new(0, ClientConfig::default());
    let (id, _) = client.enqueue_saving_ok("removeContact", commands::remove_contact(&key()).unwrap());
    client.on_write_done(id);
    let fx = client.on_frame(&[RESP_ERR, ERR_NOT_FOUND], 10);
    assert!(fx.iter().any(|e| matches!(
        e,
        ClientEffect::Refused { command, code } if command == "removeContact" && *code == ERR_NOT_FOUND
    )));
    let failed = fx.iter().find_map(|e| match e {
        ClientEffect::Failed { id: fid, error } if *fid == id => Some(error),
        _ => None,
    });
    assert!(failed.unwrap().to_string().contains("removeContact: not found"));
    assert!(no_room(&ClientError::meshcore(ERR_TABLE_FULL, "sendTextMessage")));
    assert!(!no_room(&ClientError::meshcore(ERR_TABLE_FULL, "sendAnonReq")));
}

#[test]
fn contacts_stream_and_interleaved_push() {
    let mut client = MeshCoreClient::new(0, ClientConfig::default());
    let (id, _) = client.enqueue_get_contacts(None);
    client.on_write_done(id);

    // End of another app's list before ours starts is stray, not ours.
    let stray = client.on_frame(&end_of_contacts(5), 10);
    assert!(stray.iter().any(|e| matches!(e, ClientEffect::Stray { .. })));

    assert!(client.on_frame(&contacts_start(2), 20).iter().any(|e| matches!(e, ClientEffect::SetTimer { .. })));
    let push_fx = client.on_frame(&[PUSH_MSG_WAITING], 25);
    assert!(matches!(push_fx.as_slice(), [ClientEffect::Push { frame: Frame::MsgWaiting }]));
    let _ = client.on_frame(&contact_frame("A"), 30);
    let _ = client.on_frame(&contact_frame("B"), 35);
    let done = client.on_frame(&end_of_contacts(99), 40);
    let frames = done.iter().find_map(|e| match e {
        ClientEffect::Completed { id: cid, frames } if *cid == id => Some(frames),
        _ => None,
    }).expect("contacts completed");
    assert_eq!(frames.len(), 4);
}

#[test]
fn contacts_stream_contested_by_err_or_cut_by_self_info() {
    let mut client = MeshCoreClient::new(0, ClientConfig::default());
    let (id, _) = client.enqueue_get_contacts(None);
    client.on_write_done(id);
    client.on_frame(&contacts_start(2), 10);
    client.on_frame(&contact_frame("A"), 15);
    // Error mid-stream is stray and marks stream contested -> Overlap on EndOfContacts.
    let err_fx = client.on_frame(&[RESP_ERR, ERR_BAD_STATE], 20);
    assert!(err_fx.iter().any(|e| matches!(e, ClientEffect::Stray { .. })));
    let end_fx = client.on_frame(&end_of_contacts(5), 25);
    assert!(end_fx.iter().any(|e| matches!(
        e,
        ClientEffect::Failed { id: fid, error: ClientError::Overlap { .. } } if *fid == id
    )));

    // Another app calling appStart cuts our stream immediately.
    let (id2, _) = client.enqueue_get_contacts(None);
    client.on_write_done(id2);
    client.on_frame(&contacts_start(2), 30);
    client.on_frame(&contact_frame("A"), 35);
    let cut_fx = client.on_frame(&self_info_frame(&key()), 40);
    assert!(cut_fx.iter().any(|e| matches!(
        e,
        ClientEffect::Failed { id: fid, error: ClientError::Overlap { .. } } if *fid == id2
    )));
}

#[test]
fn timeout_and_next_command_and_fire_and_forget_reboot() {
    let mut client = MeshCoreClient::new(0, ClientConfig { timeout_ms: 20, saving_timeout_ms: 500 });
    let (id1, _) = client.enqueue(RequestSpec::one(
        "getBattAndStorage",
        commands::get_batt_and_storage(),
        FrameKind::BattAndStorage,
    ));
    let (id2, _) = client.enqueue_reboot();
    let timer_gen = client
        .on_write_done(id1)
        .into_iter()
        .find_map(|e| match e {
            ClientEffect::SetTimer { generation, .. } => Some(generation),
            _ => None,
        })
        .unwrap();

    let to_fx = client.on_timeout(id1, timer_gen, 25);
    assert!(to_fx.iter().any(|e| matches!(
        e,
        ClientEffect::Failed { id, error: ClientError::Timeout { .. } } if *id == id1
    )));
    assert!(to_fx.iter().any(|e| matches!(e, ClientEffect::SendFrame { id, .. } if *id == id2)));

    // Reboot resolves on timeout without an answer.
    let reboot_gen = client
        .on_write_done(id2)
        .into_iter()
        .find_map(|e| match e {
            ClientEffect::SetTimer { generation, .. } => Some(generation),
            _ => None,
        })
        .unwrap();
    let reboot_fx = client.on_timeout(id2, reboot_gen, 1600);
    assert!(reboot_fx.iter().any(|e| matches!(e, ClientEffect::Completed { id, .. } if *id == id2)));
}

#[test]
fn channel_slot_mismatch_is_stray_until_our_slot_arrives() {
    let mut client = MeshCoreClient::new(0, ClientConfig::default());
    let (id, _) = client.enqueue_get_channel(1);
    client.on_write_done(id);

    let stray = client.on_frame(&channel_info(0, "Public"), 10);
    assert!(stray.iter().any(|e| matches!(e, ClientEffect::Stray { .. })));

    let done = client.on_frame(&channel_info(1, "#test"), 20);
    assert!(done.iter().any(|e| matches!(
        e,
        ClientEffect::Completed { id: cid, frames }
            if *cid == id && matches!(&frames[0], Frame::ChannelInfo { index: 1, name, .. } if name == "#test")
    )));
}

#[test]
fn shared_radio_filters_sent_by_ack_tag_unless_relayed() {
    check_shared_radio_tag(false);
}

#[test]
fn shared_radio_filters_tracked_text_by_inner_ack_tag() {
    check_shared_radio_tag(true);
}

fn check_shared_radio_tag(tracked: bool) {
    let mut client = MeshCoreClient::new(0, ClientConfig::default());
    let self_pk = vec![5u8; 32];
    let (start_id, _) = client.enqueue_app_start("test");
    client.on_write_done(start_id);
    client.on_frame(&self_info_frame(&self_pk), 10);
    // Another app's answer marks the radio as shared.
    client.on_frame(&curr_time(1), 20);

    let cmd = commands::send_text_message(&key()[..6], "hi", TXT_TYPE_PLAIN, 0, 1_700_000_000).unwrap();
    let own_tag = text_tag(&cmd, Some(&self_pk)).unwrap();
    let cmd = if tracked {
        let mut wrapped = vec![CMD_MCRS, 0x0A, 1, 2, 3, 4];
        wrapped.extend_from_slice(&cmd);
        wrapped
    } else {
        cmd
    };
    let (send_id, _) = client.enqueue_send_text_message(cmd, 30);
    client.on_write_done(send_id);

    // Other app's sent tag is ignored as stray.
    let stray = client.on_frame(&sent_frame(0x0bad_f00d), 35);
    assert!(stray.iter().any(|e| matches!(e, ClientEffect::Stray { .. })));
    // Our tag completes the request.
    let done = client.on_frame(&sent_frame(own_tag), 40);
    assert!(done.iter().any(|e| matches!(e, ClientEffect::Completed { id, .. } if *id == send_id)));

    // Once PeerHello arrives (relayed), any Sent is accepted as-is.
    client.on_frame(&[PEER, PEER_HELLO, 2, 1], 50);
    assert!(client.is_relayed());
    let cmd2 = commands::send_text_message(&key()[..6], "hi2", TXT_TYPE_PLAIN, 0, 1_700_000_001).unwrap();
    let (send_id2, _) = client.enqueue_send_text_message(cmd2, 60);
    client.on_write_done(send_id2);
    let done2 = client.on_frame(&sent_frame(0x0bad_f00d), 65);
    assert!(done2.iter().any(|e| matches!(e, ClientEffect::Completed { id, .. } if *id == send_id2)));
}

#[test]
fn answerless_tell_completes_on_write_and_drop_closes_queue() {
    let mut client = MeshCoreClient::new(0, ClientConfig::default());
    let (tell_id, _) = client.enqueue_tell(vec![PEER, PEER_ENTRY, 1, b'A']);
    let (time_id, _) = client.enqueue(RequestSpec::one(
        "getDeviceTime",
        commands::get_device_time(),
        FrameKind::CurrTime,
    ));
    let stray = client.on_frame(&[RESP_OK], 10);
    assert!(stray.iter().any(|e| matches!(e, ClientEffect::Stray { .. })));

    let tell_done = client.on_write_done(tell_id);
    assert!(tell_done.iter().any(|e| matches!(e, ClientEffect::Completed { id, .. } if *id == tell_id)));
    assert!(tell_done.iter().any(|e| matches!(e, ClientEffect::SendFrame { id, .. } if *id == time_id)));

    let close_fx = client.on_close(Some("cable out".into()));
    assert!(client.is_closed());
    assert!(close_fx.iter().any(|e| matches!(
        e,
        ClientEffect::Failed { id, error: ClientError::TransportClosed { reason: Some(r) } }
            if *id == time_id && r == "cable out"
    )));
    let (after_id, after_fx) = client.enqueue_device_query();
    assert!(matches!(
        after_fx.as_slice(),
        [ClientEffect::Failed { id, error: ClientError::TransportClosed { .. } }] if *id == after_id
    ));
}

#[test]
fn serde_round_trip_for_request_spec_accept_rule_effect_and_error() {
    // Minimal JS-style RequestSpec with omitted optional fields deserializes cleanly.
    let minimal_json = r#"{"name":"getDeviceTime","bytes":[5],"expect":["currTime"]}"#;
    let minimal: RequestSpec = serde_json::from_str(minimal_json).unwrap();
    assert_eq!(minimal.name, "getDeviceTime");
    assert_eq!(minimal.bytes, vec![5]);
    assert_eq!(minimal.expect, Some(vec![FrameKind::CurrTime]));
    assert_eq!(minimal.accepts, AcceptRule::Any);
    assert_eq!(minimal.cut_by, None);
    assert_eq!(minimal.stream_until, None);
    assert_eq!(minimal.timeout_ms, None);
    assert!(!minimal.fire_and_forget);
    assert!(!minimal.answerless);

    // Every AcceptRule variant uses camelCase tag/content.
    let rules = vec![
        (AcceptRule::Any, r#"{"kind":"any"}"#),
        (AcceptRule::ContactsStream, r#"{"kind":"contactsStream"}"#),
        (AcceptRule::SentAckTag(0x1234_5678), r#"{"kind":"sentAckTag","value":305419896}"#),
        (AcceptRule::ContactKey(vec![1, 2, 3]), r#"{"kind":"contactKey","value":[1,2,3]}"#),
        (AcceptRule::ChannelIndex(2), r#"{"kind":"channelIndex","value":2}"#),
        (AcceptRule::McrsSub(0x01), r#"{"kind":"mcrsSub","value":1}"#),
    ];
    for (rule, expected_json) in rules {
        let json = serde_json::to_string(&rule).unwrap();
        assert_eq!(json, expected_json);
        let parsed: AcceptRule = serde_json::from_str(&json).unwrap();
        assert_eq!(parsed, rule);
    }

    // Full streaming RequestSpec round-trips with camelCase fields.
    let full = RequestSpec {
        name: "getContacts".into(),
        bytes: commands::get_contacts(None),
        expect: Some(vec![
            FrameKind::ContactsStart,
            FrameKind::Contact,
            FrameKind::EndOfContacts,
        ]),
        accepts: AcceptRule::ContactsStream,
        cut_by: Some(vec![FrameKind::SelfInfo]),
        stream_until: Some(FrameKind::EndOfContacts),
        timeout_ms: Some(20_000),
        fire_and_forget: false,
        answerless: false,
    };
    let full_json = serde_json::to_string(&full).unwrap();
    assert!(full_json.contains(r#""cutBy":["selfInfo"]"#));
    assert!(full_json.contains(r#""streamUntil":"endOfContacts""#));
    assert!(full_json.contains(r#""timeoutMs":20000"#));
    assert!(full_json.contains(r#""fireAndForget":false"#));
    let parsed_full: RequestSpec = serde_json::from_str(&full_json).unwrap();
    assert_eq!(parsed_full, full);

    // ClientEffect & ClientError serialize with camelCase tags.
    let err = ClientError::Overlap {
        command: "getContacts".into(),
    };
    let err_json = serde_json::to_string(&err).unwrap();
    assert!(err_json.contains(r#""kind":"overlap""#));
    assert_eq!(serde_json::from_str::<ClientError>(&err_json).unwrap(), err);
}

#[test]
fn enqueue_raw_handles_sent_ack_tag_shared_window_and_relayed_flag() {
    let mut client = MeshCoreClient::new(0, ClientConfig::default());
    assert!(!client.is_shared(100));
    assert!(!client.is_relayed());
    assert_eq!(client.in_flight_count(), 0);

    let make_sent_spec = |tag: u32| RequestSpec {
        name: "sendTextMessage".into(),
        bytes: vec![CMD_SEND_TXT_MSG, 0, 0, 1, 2, 3, 4],
        expect: Some(vec![FrameKind::Sent]),
        accepts: AcceptRule::SentAckTag(tag),
        cut_by: None,
        stream_until: None,
        timeout_ms: None,
        fire_and_forget: false,
        answerless: false,
    };

    // 1. Not shared yet -> enqueue_raw degrades SentAckTag to Any (alone on radio).
    let (id1, _) = client.enqueue_raw(make_sent_spec(0x1111_2222), 100);
    assert_eq!(client.in_flight_count(), 1);
    client.on_write_done(id1);
    let fx = client.on_frame(&sent_frame(0x9999_8888), 110);
    assert!(fx.iter().any(|e| matches!(e, ClientEffect::Completed { id, .. } if *id == id1)));
    assert_eq!(client.in_flight_count(), 0);

    // 2. Stray frame marks radio as shared within SHARED_MS -> SentAckTag filters mismatched tag.
    client.on_frame(&curr_time(1), 200);
    assert!(client.is_shared(250));
    let (id2, _) = client.enqueue_raw(make_sent_spec(0x1111_2222), 250);
    client.on_write_done(id2);
    let stray = client.on_frame(&sent_frame(0x9999_8888), 260);
    assert!(stray.iter().any(|e| matches!(e, ClientEffect::Stray { .. })));
    assert_eq!(client.in_flight_count(), 1);
    let ok = client.on_frame(&sent_frame(0x1111_2222), 270);
    assert!(ok.iter().any(|e| matches!(e, ClientEffect::Completed { id, .. } if *id == id2)));
    assert_eq!(client.in_flight_count(), 0);

    // 3. Direct enqueue with SentAckTag + mark_relayed() / set_relayed(true) accepts any Sent.
    client.mark_relayed();
    assert!(client.is_relayed());
    let (id3, _) = client.enqueue(make_sent_spec(0x1111_2222));
    client.on_write_done(id3);
    let ok3 = client.on_frame(&sent_frame(0xdead_beef), 280);
    assert!(ok3.iter().any(|e| matches!(e, ClientEffect::Completed { id, .. } if *id == id3)));

    // Resetting relayed re-enables strict SentAckTag enforcement.
    client.set_relayed(false);
    assert!(!client.is_relayed());
    let (id4, _) = client.enqueue(make_sent_spec(0x1111_2222));
    client.on_write_done(id4);
    let stray4 = client.on_frame(&sent_frame(0xdead_beef), 290);
    assert!(stray4.iter().any(|e| matches!(e, ClientEffect::Stray { .. })));
    let ok4 = client.on_frame(&sent_frame(0x1111_2222), 295);
    assert!(ok4.iter().any(|e| matches!(e, ClientEffect::Completed { id, .. } if *id == id4)));
}

#[test]
fn enqueue_mcrs_sub_contact_key_and_fire_and_forget_close_behavior() {
    let mut client = MeshCoreClient::new(0, ClientConfig::default());

    // 1. McrsSub filters wrong sub as stray and accepts matching sub.
    let (mcrs_id, _) = client.enqueue(RequestSpec {
        name: "mcrs".into(),
        bytes: commands::mcrs_command(MCRS_SUB_INFO, None),
        expect: Some(vec![FrameKind::Mcrs]),
        accepts: AcceptRule::McrsSub(MCRS_SUB_INFO),
        cut_by: None,
        stream_until: None,
        timeout_ms: None,
        fire_and_forget: false,
        answerless: false,
    });
    let (ck_id, _) = client.enqueue(RequestSpec {
        name: "getContactByKey".into(),
        bytes: commands::get_contact_by_key(&key()).unwrap(),
        expect: Some(vec![FrameKind::Contact]),
        accepts: AcceptRule::ContactKey(key()),
        cut_by: None,
        stream_until: None,
        timeout_ms: None,
        fire_and_forget: false,
        answerless: false,
    });
    assert_eq!(client.in_flight_count(), 2);
    assert_eq!(client.queued_count(), 1);

    client.on_write_done(mcrs_id);
    let wrong_sub = client.on_frame(&[RESP_MCRS, MCRS_SUB_SYNC_PEER_DATA, 0x00], 10);
    assert!(wrong_sub.iter().any(|e| matches!(e, ClientEffect::Stray { .. })));
    let right_sub = client.on_frame(&[RESP_MCRS, MCRS_SUB_INFO, 0x02], 20);
    assert!(right_sub.iter().any(|e| matches!(
        e,
        ClientEffect::Completed { id, frames }
            if *id == mcrs_id && matches!(&frames[0], Frame::Mcrs { sub, .. } if *sub == MCRS_SUB_INFO)
    )));
    assert!(right_sub.iter().any(|e| matches!(e, ClientEffect::SendFrame { id, .. } if *id == ck_id)));
    assert_eq!(client.in_flight_count(), 1);

    // 2. ContactKey rejects different contact's key as stray and accepts matching key.
    client.on_write_done(ck_id);
    let mut other_contact = ByteWriter::new();
    other_contact
        .u8(RESP_CONTACT)
        .bytes(&[0xEEu8; 32])
        .u8(1)
        .u8(0)
        .u8(0xff)
        .zeros(64)
        .fixed_string("Other", 32)
        .u32(0)
        .i32(0)
        .i32(0)
        .u32(1);
    let wrong_ck = client.on_frame(&other_contact.into_bytes(), 30);
    assert!(wrong_ck.iter().any(|e| matches!(e, ClientEffect::Stray { .. })));
    let right_ck = client.on_frame(&contact_frame("Match"), 40);
    assert!(right_ck.iter().any(|e| matches!(e, ClientEffect::Completed { id, .. } if *id == ck_id)));
    assert_eq!(client.in_flight_count(), 0);

    // 3. Answerless spec does not consume incoming response while writing, resolves on write_done.
    let (tell_id, _) = client.enqueue(RequestSpec::answerless("tell", vec![PEER, PEER_KEEP]));
    let stray = client.on_frame(&curr_time(99), 50);
    assert!(stray.iter().any(|e| matches!(e, ClientEffect::Stray { .. })));
    let done_tell = client.on_write_done(tell_id);
    assert!(done_tell.iter().any(|e| matches!(e, ClientEffect::Completed { id, frames } if *id == tell_id && frames.is_empty())));

    // 4. Fire-and-forget resolves cleanly (instead of failing) when transport closes (e.g. radio rebooted).
    let (reboot_id, _) = client.enqueue(RequestSpec::fire_and_forget(
        "reboot",
        commands::reboot(),
        1500,
    ));
    client.on_write_done(reboot_id);
    let close_fx = client.on_close(Some("usb detached on reboot".into()));
    assert!(close_fx.iter().any(|e| matches!(e, ClientEffect::Completed { id, .. } if *id == reboot_id)));
    assert!(close_fx.iter().any(|e| matches!(e, ClientEffect::Closed { .. })));
}

#[test]
fn raw_contacts_stream_spec_handles_overlap_and_cut_by() {
    let mut client = MeshCoreClient::new(0, ClientConfig::default());
    let spec = RequestSpec {
        name: "getContacts".into(),
        bytes: commands::get_contacts(None),
        expect: Some(vec![
            FrameKind::ContactsStart,
            FrameKind::Contact,
            FrameKind::EndOfContacts,
        ]),
        accepts: AcceptRule::ContactsStream,
        cut_by: Some(vec![FrameKind::SelfInfo]),
        stream_until: Some(FrameKind::EndOfContacts),
        timeout_ms: Some(20_000),
        fire_and_forget: false,
        answerless: false,
    };

    // Contested stream via mid-stream Err -> Overlap on EndOfContacts.
    let (id1, _) = client.enqueue_raw(spec.clone(), 100);
    client.on_write_done(id1);
    client.on_frame(&contacts_start(1), 110);
    client.on_frame(&contact_frame("A"), 115);
    let err_fx = client.on_frame(&[RESP_ERR, ERR_BAD_STATE], 120);
    assert!(err_fx.iter().any(|e| matches!(e, ClientEffect::Stray { .. })));
    let end_fx = client.on_frame(&end_of_contacts(10), 125);
    assert!(end_fx.iter().any(|e| matches!(
        e,
        ClientEffect::Failed { id, error: ClientError::Overlap { command } }
            if *id == id1 && command == "getContacts"
    )));

    // Cut by another app's SelfInfo mid-stream -> immediate Overlap.
    let (id2, _) = client.enqueue_raw(spec, 200);
    client.on_write_done(id2);
    client.on_frame(&contacts_start(2), 210);
    let cut_fx = client.on_frame(&self_info_frame(&key()), 220);
    assert!(cut_fx.iter().any(|e| matches!(
        e,
        ClientEffect::Failed { id, error: ClientError::Overlap { command } }
            if *id == id2 && command == "getContacts"
    )));
}
