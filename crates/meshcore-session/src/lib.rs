//! Sans-IO MeshCore companion client and session state machine.
//!
//! No sockets, no threads, no system clock: the host drives the state machine
//! with incoming frames, write completions and timer expirations, and executes
//! the returned effects in order.

pub mod client;
pub mod session;

pub use client::{
    no_room, text_tag, AcceptRule, ClientConfig, ClientEffect, ClientError, FrameKind,
    MeshCoreClient, RequestId, RequestSpec,
};
pub use session::{
    channel_conversation, contact_conversation, prefix_conversation, BatteryInfo, ChannelRecord,
    ContactRecord, MeshSession, MessageDirection, MessageRecord, MessageStatus, SelfInfoRecord,
    SessionEffect, SessionSnapshot, SessionStatus,
};
