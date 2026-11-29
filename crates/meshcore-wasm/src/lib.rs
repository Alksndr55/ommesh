//! WebAssembly bindings exposing `meshcore-protocol` to JavaScript/TypeScript.

use meshcore_protocol::{
    airtime::{self, AirtimeRadio, ReplySize, ReplyWay},
    bytes, commands, frames, framing, group, identity, lpp, mcrs, packet, peer, push, reaction,
    region,
};
use serde::Serialize;
use wasm_bindgen::prelude::*;

fn to_js<T: Serialize>(value: &T) -> Result<JsValue, JsError> {
    let serializer = serde_wasm_bindgen::Serializer::new().serialize_bytes_as_arrays(false);
    value
        .serialize(&serializer)
        .map_err(|e| JsError::new(&e.to_string()))
}

fn from_js<T: serde::de::DeserializeOwned>(value: JsValue) -> Result<T, JsError> {
    serde_wasm_bindgen::from_value(value).map_err(|e| JsError::new(&e.to_string()))
}

fn err(e: bytes::ProtocolError) -> JsError {
    JsError::new(&e.0)
}

#[wasm_bindgen(js_name = decodeFrame)]
pub fn decode_frame(data: &[u8]) -> Result<JsValue, JsError> {
    to_js(&frames::decode_frame(data))
}

#[wasm_bindgen(js_name = decodeLpp)]
pub fn decode_lpp(data: &[u8]) -> Result<JsValue, JsError> {
    to_js(&lpp::decode_lpp(data))
}

#[wasm_bindgen(js_name = lppTypeName)]
pub fn lpp_type_name(code: u8) -> String {
    lpp::lpp_type_name(code).to_string()
}

#[wasm_bindgen(js_name = parseRawPacket)]
pub fn parse_raw_packet(raw: &[u8]) -> Result<JsValue, JsError> {
    match packet::parse_raw_packet(raw) {
        Some(pkt) => to_js(&pkt),
        None => Ok(JsValue::NULL),
    }
}

#[wasm_bindgen(js_name = parseAdvert)]
pub fn parse_advert(payload: &[u8]) -> Result<JsValue, JsError> {
    match packet::parse_advert(payload) {
        Some(adv) => to_js(&adv),
        None => Ok(JsValue::NULL),
    }
}

#[wasm_bindgen(js_name = frameForStream)]
pub fn frame_for_stream(payload: &[u8]) -> Result<Vec<u8>, JsError> {
    framing::frame_for_stream(payload).map_err(err)
}

#[wasm_bindgen]
pub struct WasmStreamFrameDecoder {
    inner: framing::StreamFrameDecoder,
}

#[wasm_bindgen]
impl WasmStreamFrameDecoder {
    #[wasm_bindgen(constructor)]
    pub fn new() -> Self {
        Self {
            inner: framing::StreamFrameDecoder::new(),
        }
    }

    pub fn push(&mut self, chunk: &[u8], now_ms: f64) -> Result<JsValue, JsError> {
        let frames = self.inner.push(chunk, now_ms as i64);
        to_js(&frames)
    }

    pub fn reset(&mut self) {
        self.inner.reset();
    }
}

#[wasm_bindgen(js_name = loraAirtimeMs)]
pub fn lora_airtime_ms(bytes_len: usize, radio: JsValue) -> Result<f64, JsError> {
    let radio: AirtimeRadio = from_js(radio)?;
    Ok(airtime::lora_airtime_ms(bytes_len, radio))
}

#[wasm_bindgen(js_name = traceBudgetMs)]
pub fn trace_budget_ms(hops: usize, hash_size: usize, radio: JsValue) -> Result<f64, JsError> {
    let radio: AirtimeRadio = from_js(radio)?;
    Ok(airtime::trace_budget_ms(hops, hash_size, radio))
}

#[wasm_bindgen(js_name = replyBudgetMs)]
pub fn reply_budget_ms(way: JsValue, size: JsValue, radio: JsValue) -> Result<f64, JsError> {
    let way: ReplyWay = from_js(way)?;
    let size: ReplySize = from_js(size)?;
    let radio: AirtimeRadio = from_js(radio)?;
    Ok(airtime::reply_budget_ms(way, size, radio))
}

#[wasm_bindgen(js_name = neighbourSearchMs)]
pub fn neighbour_search_ms(radio: JsValue) -> Result<f64, JsError> {
    let radio: AirtimeRadio = from_js(radio)?;
    Ok(airtime::neighbour_search_ms(radio))
}

#[wasm_bindgen(js_name = publicKeyOf)]
pub fn public_key_of(private_key: &[u8]) -> Result<Vec<u8>, JsError> {
    identity::public_key_of(private_key)
        .map(|k| k.to_vec())
        .map_err(err)
}

#[wasm_bindgen(js_name = signWith)]
pub fn sign_with(private_key: &[u8], message: &[u8]) -> Result<Vec<u8>, JsError> {
    identity::sign_with(private_key, message)
        .map(|s| s.to_vec())
        .map_err(err)
}

#[wasm_bindgen(js_name = privateKeyFault)]
pub fn private_key_fault(private_key: &[u8]) -> Option<String> {
    identity::private_key_fault(private_key).map(|f| match f {
        identity::PrivateKeyFault::Shape => "shape".to_string(),
        identity::PrivateKeyFault::Prefix => "prefix".to_string(),
    })
}

#[wasm_bindgen(js_name = channelHash)]
pub fn channel_hash(secret: &[u8]) -> u8 {
    group::channel_hash(secret)
}

#[wasm_bindgen(js_name = groupTextPayload)]
pub fn group_text_payload(secret: &[u8], timestamp: u32, sender_name: &str, text: &str) -> Vec<u8> {
    group::group_text_payload(secret, timestamp, sender_name, text)
}

#[wasm_bindgen(js_name = groupDataPayload)]
pub fn group_data_payload(secret: &[u8], data_type: u16, data: &[u8]) -> Vec<u8> {
    group::group_data_payload(secret, data_type, data)
}

#[wasm_bindgen(js_name = heardGroupTextPayload)]
pub fn heard_group_text_payload(secret: &[u8], timestamp: u32, txt_type: u8, text: &str) -> Vec<u8> {
    group::heard_group_text_payload(secret, timestamp, txt_type, text)
}

#[wasm_bindgen(js_name = regionKey)]
pub fn region_key(name: &str) -> Vec<u8> {
    region::region_key(name).to_vec()
}

#[wasm_bindgen(js_name = regionName)]
pub fn region_name(text: &str) -> Option<String> {
    region::region_name(text)
}

#[wasm_bindgen(js_name = readRegionList)]
pub fn read_region_list(data: &[u8]) -> Result<JsValue, JsError> {
    to_js(&region::read_region_list(data))
}

#[wasm_bindgen(js_name = messageHash)]
pub fn message_hash(text: &str, timestamp: u32) -> Vec<u8> {
    reaction::message_hash(text, timestamp).to_vec()
}

#[wasm_bindgen(js_name = decodeReaction)]
pub fn decode_reaction(data: &[u8]) -> Result<JsValue, JsError> {
    match reaction::decode_reaction(data) {
        Some(r) => to_js(&r),
        None => Ok(JsValue::NULL),
    }
}

#[wasm_bindgen(js_name = parseTextReaction)]
pub fn parse_text_reaction(text: &str) -> Result<JsValue, JsError> {
    match reaction::parse_text_reaction(text) {
        Some(r) => to_js(&r),
        None => Ok(JsValue::NULL),
    }
}

#[wasm_bindgen(js_name = parseDirectReaction)]
pub fn parse_direct_reaction(text: &str) -> Result<JsValue, JsError> {
    match reaction::parse_direct_reaction(text) {
        Some(r) => to_js(&r),
        None => Ok(JsValue::NULL),
    }
}

#[wasm_bindgen(js_name = looksLikeEmoji)]
pub fn looks_like_emoji(text: &str) -> bool {
    reaction::looks_like_emoji(text)
}

#[wasm_bindgen(js_name = textHash)]
pub fn text_hash(text: &str) -> u32 {
    peer::text_hash(text)
}

#[wasm_bindgen(js_name = readMcrsInfo)]
pub fn read_mcrs_info(data: &[u8]) -> Result<JsValue, JsError> {
    match mcrs::read_mcrs_info(data) {
        Some(info) => to_js(&info),
        None => Ok(JsValue::NULL),
    }
}

#[wasm_bindgen(js_name = readNodeStats)]
pub fn read_node_stats(data: &[u8], is_room: bool) -> Result<JsValue, JsError> {
    match frames::read_node_stats(data, is_room) {
        Some(stats) => to_js(&stats),
        None => Ok(JsValue::NULL),
    }
}

#[wasm_bindgen(js_name = readOwnerInfo)]
pub fn read_owner_info(data: &[u8]) -> Result<JsValue, JsError> {
    to_js(&frames::read_owner_info(data))
}

#[wasm_bindgen(js_name = readAccessList)]
pub fn read_access_list(data: &[u8]) -> Result<JsValue, JsError> {
    to_js(&frames::read_access_list(data))
}

#[wasm_bindgen(js_name = readAvgMinMax)]
pub fn read_avg_min_max(data: &[u8]) -> Result<JsValue, JsError> {
    let summary = frames::read_avg_min_max(data).map_err(err)?;
    to_js(&summary)
}

#[wasm_bindgen(js_name = readSubscribeAnswer)]
pub fn read_subscribe_answer(data: &[u8]) -> Result<JsValue, JsError> {
    to_js(&push::read_subscribe_answer(data))
}

#[wasm_bindgen(js_name = readPushed)]
pub fn read_pushed(data: &[u8]) -> Result<JsValue, JsError> {
    let pushed = push::read_pushed(data).map_err(err)?;
    to_js(&pushed)
}

#[wasm_bindgen(js_name = cmdDeviceQuery)]
pub fn cmd_device_query(app_version: u8) -> Vec<u8> {
    commands::device_query(app_version)
}

#[wasm_bindgen(js_name = cmdAppStart)]
pub fn cmd_app_start(app_name: &str) -> Vec<u8> {
    commands::app_start(app_name)
}

#[wasm_bindgen]
pub struct WasmClient {
    inner: meshcore_session::MeshCoreClient,
}

#[wasm_bindgen]
impl WasmClient {
    #[wasm_bindgen(constructor)]
    pub fn new(opened_at_ms: f64, timeout_ms: Option<u32>, saving_timeout_ms: Option<u32>) -> Self {
        let defaults = meshcore_session::ClientConfig::default();
        let config = meshcore_session::ClientConfig {
            timeout_ms: timeout_ms.map(|v| v as u64).unwrap_or(defaults.timeout_ms),
            saving_timeout_ms: saving_timeout_ms
                .map(|v| v as u64)
                .unwrap_or(defaults.saving_timeout_ms),
        };
        Self {
            inner: meshcore_session::MeshCoreClient::new(opened_at_ms as i64, config),
        }
    }

    #[wasm_bindgen(getter, js_name = isClosed)]
    pub fn is_closed(&self) -> bool {
        self.inner.is_closed()
    }

    #[wasm_bindgen(getter, js_name = isBusy)]
    pub fn is_busy(&self) -> bool {
        self.inner.is_busy()
    }

    #[wasm_bindgen(js_name = onWriteDone)]
    pub fn on_write_done(&mut self, id: u64) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_write_done(meshcore_session::RequestId(id)))
    }

    #[wasm_bindgen(js_name = onWriteError)]
    pub fn on_write_error(&mut self, id: u64, message: String) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_write_error(meshcore_session::RequestId(id), message))
    }

    #[wasm_bindgen(js_name = onFrame)]
    pub fn on_frame(&mut self, bytes: &[u8], now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_frame(bytes, now_ms as i64))
    }

    #[wasm_bindgen(js_name = onTimeout)]
    pub fn on_timeout(&mut self, id: u64, generation: u64, now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_timeout(
            meshcore_session::RequestId(id),
            generation,
            now_ms as i64,
        ))
    }

    #[wasm_bindgen(js_name = onClose)]
    pub fn on_close(&mut self, reason: Option<String>) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_close(reason))
    }
}
