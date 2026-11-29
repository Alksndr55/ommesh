use meshcore_protocol::{
    bytes::{from_hex, ByteWriter},
    codes::*,
    commands,
    frames::Frame,
};
use meshcore_session::{
    no_room, text_tag, ClientConfig, ClientEffect, ClientError, FrameKind, MeshCoreClient,
    RequestSpec,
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
    let mut client = MeshCoreClient::new(0, ClientConfig::default());
    let self_pk = vec![5u8; 32];
    let (start_id, _) = client.enqueue_app_start("test");
    client.on_write_done(start_id);
    client.on_frame(&self_info_frame(&self_pk), 10);
    // Another app's answer marks the radio as shared.
    client.on_frame(&curr_time(1), 20);

    let cmd = commands::send_text_message(&key()[..6], "hi", TXT_TYPE_PLAIN, 0, 1_700_000_000).unwrap();
    let own_tag = text_tag(&cmd, Some(&self_pk)).unwrap();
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
