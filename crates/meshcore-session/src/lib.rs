//! Sans-IO MeshCore companion client and session state machine.
//!
//! No sockets, no threads, no system clock: the host drives the state machine
//! with incoming frames, write completions and timer expirations, and executes
//! the returned effects in order.

pub mod client;

pub use client::{
    no_room, text_tag, AcceptRule, ClientConfig, ClientEffect, ClientError, FrameKind,
    MeshCoreClient, RequestId, RequestSpec,
};
