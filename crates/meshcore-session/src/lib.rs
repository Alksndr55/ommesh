//! Sans-IO MeshCore companion client and session state machine.
//!
//! No sockets, no threads, no system clock: the host drives the state machine
//! with incoming frames, write completions and timer expirations, and executes
//! the returned effects in order.

pub mod client;
pub mod peer_data_guard;
pub mod routing_engine;
pub mod session;

pub use client::{
    no_room, text_tag, AcceptRule, ClientConfig, ClientEffect, ClientError, FrameKind,
    MeshCoreClient, RequestId, RequestSpec,
};
pub use peer_data_guard::{
    peer_data_airtime_ms, PeerDataDeferReason, PeerDataDelayCheck, PeerDataGuard, PeerDataPolicy,
    PeerDataRouteStatus, PeerDataSendOptions, PeerDataSendResult, FALLBACK_AIRTIME_RADIO,
};
pub use routing_engine::{RoutingEngine, RoutingStats};
pub use session::{
    channel_conversation, contact_conversation, prefix_conversation, AdvertPathRecord,
    AirPacketRecord, BatteryInfo, ChannelRecord, ConsoleEntryRecord, ContactRecord,
    DiscoverHitRecord, LoginRecord, MeshSession, MessageDirection, MessageRecord, MessageStatus,
    MetaSnapshot, NeighbourRecord, NodeNeighboursMeta, NodeStatsRecord, OwnStatsRecord,
    PathDiscoveryRecord, PeerDataDeliveryRecord, PeerDataPacketRecord, ReactionRecord,
    RoutePolicyRecord, RoutingConfigRecord, SelfInfoRecord, SessionEffect, SessionSnapshot,
    SessionStatus, TelemetryRecord, TraceRecord,
};
