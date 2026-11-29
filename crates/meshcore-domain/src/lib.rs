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

pub mod battery;
pub mod coverage;
pub mod los;
pub mod node_order;
pub mod presets;
pub mod text;
