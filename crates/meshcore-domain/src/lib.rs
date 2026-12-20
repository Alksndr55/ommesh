//! Shared sans-IO domain logic for Ommesh across Desktop (GPUI), Android/iOS (UniFFI), and Web/WASM.
//!
//! Keeps a single tested Rust implementation of:
//! - [`battery`]: 6 battery chemistry discharge curves
//! - [`presets`]: canonical MeshCore LoRa radio presets and bandwidth table
//! - [`text`]: 3-level Cyrillic lookalikes, transliteration, multi-part splitting, place parsing,
//!   inline rich formatting + mentions + links, jumbo emoji detection, and `meshcore://` key parsing
//! - [`los`]: 4/3 Earth curvature, 1st Fresnel zone, ITU-R P.526 diffraction, LoRa link budget,
//!   and Mapzen Terrarium elevation tile decoding
//! - [`coverage`]: `nw.ommesh.ru/api/coverage` JSON parsing, zoom level selection, and hexagon polygons
//! - [`node_order`]: node list filtering, sorting, and silent-node hiding
//! - [`storage`]: sans-IO unified storage protocol, delta coalescing buffer, and chunked IndexedDB save planner
//! - [`history`]: `ommesh-history` v1 format reader/validator, writer, and import planner

pub mod backup;
pub mod battery;
pub mod cli;
pub mod composer;
pub mod coverage;
pub mod format;
pub mod history;
pub mod los;
pub mod multipart;
pub mod node_order;
pub mod omapp;
pub mod place;
pub mod presets;
pub mod routing;
pub mod storage;
pub mod text;
pub mod tidy;
