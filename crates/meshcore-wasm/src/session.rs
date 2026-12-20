//! WASM bindings for `meshcore-session`: `WasmClient`, `WasmPeerDataGuard`, and `WasmSession`.

use meshcore_protocol::airtime::AirtimeRadio;
use meshcore_session::{
    peer_data_airtime_ms, text_tag, AcceptRule, ClientEffect, FrameKind, MeshCoreClient,
    MeshSession, PeerDataGuard, PeerDataPolicy, PeerDataSendOptions, PeerDataSendResult,
    RequestId, RequestSpec, FALLBACK_AIRTIME_RADIO,
};
use serde::{Deserialize, Serialize};
use wasm_bindgen::prelude::*;

use crate::{from_js, to_js};

// ---- WasmClient ----

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct JsRequestSpec {
    name: String,
    bytes: Vec<u8>,
    #[serde(default)]
    expect: Option<Vec<FrameKind>>,
    #[serde(default)]
    accepts: Option<AcceptRule>,
    #[serde(default)]
    cut_by: Option<Vec<FrameKind>>,
    #[serde(default)]
    stream_until: Option<FrameKind>,
    #[serde(default)]
    timeout_ms: Option<f64>,
    #[serde(default)]
    fire_and_forget: Option<bool>,
    #[serde(default)]
    answerless: Option<bool>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct EnqueueOut {
    id: f64,
    effects: Vec<ClientEffect>,
}

#[wasm_bindgen]
pub struct WasmClient {
    inner: MeshCoreClient,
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
            inner: MeshCoreClient::new(opened_at_ms as i64, config),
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

    #[wasm_bindgen(getter, js_name = isRelayed)]
    pub fn is_relayed(&self) -> bool {
        self.inner.is_relayed()
    }

    #[wasm_bindgen(getter, js_name = inFlightCount)]
    pub fn in_flight_count(&self) -> usize {
        self.inner.in_flight_count()
    }

    #[wasm_bindgen(getter, js_name = queuedCount)]
    pub fn queued_count(&self) -> usize {
        self.inner.queued_count()
    }

    #[wasm_bindgen(getter, js_name = timeoutMs)]
    pub fn timeout_ms(&self) -> f64 {
        self.inner.timeout_ms() as f64
    }

    #[wasm_bindgen(getter, js_name = savingTimeoutMs)]
    pub fn saving_timeout_ms(&self) -> f64 {
        self.inner.saving_timeout_ms() as f64
    }

    #[wasm_bindgen(js_name = isShared)]
    pub fn is_shared(&self, now_ms: f64) -> bool {
        self.inner.is_shared(now_ms as i64)
    }

    #[wasm_bindgen(js_name = setRelayed)]
    pub fn set_relayed(&mut self, relayed: bool) {
        self.inner.set_relayed(relayed);
    }

    #[wasm_bindgen(js_name = markRelayed)]
    pub fn mark_relayed(&mut self) {
        self.inner.mark_relayed();
    }

    #[wasm_bindgen(js_name = setSelfKey)]
    pub fn set_self_key(&mut self, key: Option<Vec<u8>>) {
        self.inner.set_self_key(key);
    }

    #[wasm_bindgen(js_name = textTag)]
    pub fn text_tag(&self, cmd_bytes: &[u8]) -> Option<u32> {
        text_tag(cmd_bytes, self.inner.self_key())
    }

    #[wasm_bindgen(js_name = enqueue)]
    pub fn enqueue(&mut self, spec: JsValue, now_ms: f64) -> Result<JsValue, JsError> {
        let dto: JsRequestSpec = from_js(spec)?;
        let spec = RequestSpec {
            name: dto.name,
            bytes: dto.bytes,
            expect: dto.expect,
            accepts: dto.accepts.unwrap_or_default(),
            cut_by: dto.cut_by,
            stream_until: dto.stream_until,
            timeout_ms: dto.timeout_ms.map(|v| v.max(0.0) as u64),
            fire_and_forget: dto.fire_and_forget.unwrap_or(false),
            answerless: dto.answerless.unwrap_or(false),
        };
        let (id, effects) = self.inner.enqueue_raw(spec, now_ms as i64);
        to_js(&EnqueueOut {
            id: id.0 as f64,
            effects,
        })
    }

    #[wasm_bindgen(js_name = onWriteDone)]
    pub fn on_write_done(&mut self, id: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_write_done(RequestId(id as u64)))
    }

    #[wasm_bindgen(js_name = onWriteError)]
    pub fn on_write_error(&mut self, id: f64, message: String) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_write_error(RequestId(id as u64), message))
    }

    #[wasm_bindgen(js_name = onFrame)]
    pub fn on_frame(&mut self, bytes: &[u8], now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_frame(bytes, now_ms as i64))
    }

    #[wasm_bindgen(js_name = onTimeout)]
    pub fn on_timeout(&mut self, id: f64, generation: f64, now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_timeout(
            RequestId(id as u64),
            generation as u64,
            now_ms as i64,
        ))
    }

    #[wasm_bindgen(js_name = onClose)]
    pub fn on_close(&mut self, reason: Option<String>) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_close(reason))
    }
}

// ---- WasmPeerDataGuard ----

#[wasm_bindgen(js_name = peerDataAirtimeMs)]
pub fn wasm_peer_data_airtime_ms(
    payload_bytes: usize,
    hops: usize,
    hash_size: usize,
    radio: JsValue,
) -> Result<f64, JsError> {
    let r: AirtimeRadio = if radio.is_null() || radio.is_undefined() {
        FALLBACK_AIRTIME_RADIO
    } else {
        from_js(radio)?
    };
    Ok(peer_data_airtime_ms(payload_bytes, hops, hash_size, r))
}

#[wasm_bindgen]
pub struct WasmPeerDataGuard {
    inner: PeerDataGuard,
}

#[wasm_bindgen]
impl WasmPeerDataGuard {
    #[wasm_bindgen(constructor)]
    pub fn new(policy: JsValue) -> Result<Self, JsError> {
        let p: PeerDataPolicy = if policy.is_null() || policy.is_undefined() {
            PeerDataPolicy::default()
        } else {
            from_js(policy)?
        };
        Ok(Self {
            inner: PeerDataGuard::new(p),
        })
    }

    #[wasm_bindgen(js_name = getPolicy)]
    pub fn get_policy(&self) -> Result<JsValue, JsError> {
        to_js(self.inner.policy())
    }

    #[wasm_bindgen(js_name = recordTx)]
    pub fn record_tx(&mut self, contact_key: &str, airtime_ms: f64, flood: bool, now_ms: f64) {
        self.inner
            .record_tx(contact_key, airtime_ms, flood, now_ms as i64);
    }

    #[wasm_bindgen(js_name = recordPeerRx)]
    pub fn record_peer_rx(&mut self, contact_key: &str, now_ms: f64) {
        self.inner.record_peer_rx(contact_key, now_ms as i64);
    }

    #[wasm_bindgen(js_name = recordChannelRx)]
    pub fn record_channel_rx(
        &mut self,
        raw_bytes: usize,
        now_ms: f64,
        radio: JsValue,
    ) -> Result<(), JsError> {
        let r: AirtimeRadio = if radio.is_null() || radio.is_undefined() {
            FALLBACK_AIRTIME_RADIO
        } else {
            from_js(radio)?
        };
        self.inner.record_channel_rx(raw_bytes, now_ms as i64, r);
        Ok(())
    }

    #[wasm_bindgen(js_name = turnaroundRemainingMs)]
    pub fn turnaround_remaining_ms(&self, contact_key: &str, now_ms: f64) -> f64 {
        self.inner
            .turnaround_remaining_ms(contact_key, now_ms as i64) as f64
    }

    #[wasm_bindgen(js_name = floodCooldownRemainingMs)]
    pub fn flood_cooldown_remaining_ms(&self, contact_key: &str, now_ms: f64) -> f64 {
        self.inner
            .flood_cooldown_remaining_ms(contact_key, now_ms as i64) as f64
    }

    #[wasm_bindgen(js_name = isChannelBusy)]
    pub fn is_channel_busy(&mut self, now_ms: f64) -> bool {
        self.inner.is_channel_busy(now_ms as i64)
    }

    #[wasm_bindgen(js_name = airtimeWaitMs)]
    pub fn airtime_wait_ms(&mut self, next_airtime_ms: f64, now_ms: f64) -> f64 {
        self.inner.airtime_wait_ms(next_airtime_ms, now_ms as i64) as f64
    }

    #[wasm_bindgen(js_name = checkTransmitDelay)]
    pub fn check_transmit_delay(
        &mut self,
        contact_key: &str,
        next_airtime_ms: f64,
        will_flood: bool,
        now_ms: f64,
        interactive_app: Option<u16>,
    ) -> Result<JsValue, JsError> {
        to_js(&self.inner.check_initial_delay(
            contact_key,
            next_airtime_ms,
            will_flood,
            now_ms as i64,
            interactive_app,
        ))
    }

    #[wasm_bindgen(js_name = ackTimeoutMs)]
    pub fn ack_timeout_ms(&self, est_timeout_ms: f64, flood: bool) -> f64 {
        self.inner.ack_timeout_ms(est_timeout_ms.max(0.0) as u64, flood) as f64
    }

    #[wasm_bindgen(js_name = nextWaitMs)]
    pub fn next_wait_ms(
        &self,
        attempt: u8,
        will_retry: bool,
        est_timeout_ms: f64,
        flood: bool,
        rand_unit: f64,
    ) -> f64 {
        self.inner.next_wait_ms_with_rand(
            attempt,
            will_retry,
            est_timeout_ms.max(0.0) as u64,
            flood,
            rand_unit,
        ) as f64
    }

    #[wasm_bindgen(js_name = applyJitter)]
    pub fn apply_jitter(&self, ms: f64, rand_unit: f64) -> f64 {
        self.inner.apply_jitter_with_rand(ms.max(0.0) as u64, rand_unit) as f64
    }

    #[wasm_bindgen(js_name = resetChannelState)]
    pub fn reset_channel_state(&mut self) {
        self.inner.reset_channel_state();
    }
}

// ---- WasmSession ----

#[wasm_bindgen]
pub struct WasmSession {
    inner: MeshSession,
}

#[wasm_bindgen]
impl WasmSession {
    #[wasm_bindgen(constructor)]
    pub fn new(app_name: &str) -> Self {
        Self {
            inner: MeshSession::new(app_name),
        }
    }

    pub fn status(&self) -> Result<JsValue, JsError> {
        to_js(&self.inner.status())
    }

    pub fn snapshot(&self) -> Result<JsValue, JsError> {
        to_js(&self.inner.snapshot())
    }

    #[wasm_bindgen(js_name = metaSnapshot)]
    pub fn meta_snapshot(&self) -> Result<JsValue, JsError> {
        to_js(&self.inner.meta_snapshot())
    }

    #[wasm_bindgen(js_name = routingSnapshot)]
    pub fn routing_snapshot(&self) -> Result<JsValue, JsError> {
        to_js(self.inner.routing_snapshot())
    }

    #[wasm_bindgen(js_name = routingStats)]
    pub fn routing_stats(&self) -> Result<JsValue, JsError> {
        to_js(&self.inner.routing_stats())
    }

    pub fn connect(&mut self, now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.connect(now_ms as i64))
    }

    pub fn disconnect(&mut self, reason: Option<String>, now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.disconnect(reason, now_ms as i64))
    }

    #[wasm_bindgen(js_name = onFrame)]
    pub fn on_frame(&mut self, bytes: &[u8], now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_frame(bytes, now_ms as i64))
    }

    #[wasm_bindgen(js_name = onWriteDone)]
    pub fn on_write_done(
        &mut self,
        request_id: u64,
        ok: bool,
        error: Option<String>,
        now_ms: f64,
    ) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_write_done(request_id, ok, error, now_ms as i64))
    }

    #[wasm_bindgen(js_name = onTimeout)]
    pub fn on_timeout(&mut self, timer_id: u64, now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.on_timeout(timer_id, now_ms as i64))
    }

    pub fn focus(&mut self, conversation: Option<String>) -> Result<JsValue, JsError> {
        to_js(&self.inner.focus(conversation))
    }

    #[wasm_bindgen(js_name = setViewing)]
    pub fn set_viewing(
        &mut self,
        conversation: Option<String>,
        at_bottom: bool,
    ) -> Result<JsValue, JsError> {
        to_js(&self.inner.set_viewing(conversation, at_bottom))
    }

    #[wasm_bindgen(js_name = markReadUpTo)]
    pub fn mark_read_up_to(
        &mut self,
        conversation: &str,
        message_id: &str,
    ) -> Result<JsValue, JsError> {
        to_js(&self.inner.mark_read_up_to(conversation, message_id))
    }

    #[wasm_bindgen(js_name = markRead)]
    pub fn mark_read(&mut self, conversation: &str) -> Result<JsValue, JsError> {
        to_js(&self.inner.mark_read(conversation))
    }

    #[wasm_bindgen(js_name = sendDirect)]
    pub fn send_direct(
        &mut self,
        public_key_hex: &str,
        text: &str,
        now_ms: f64,
    ) -> Result<JsValue, JsError> {
        to_js(&self.inner.send_direct(public_key_hex, text, now_ms as i64))
    }

    #[wasm_bindgen(js_name = sendChannel)]
    pub fn send_channel(
        &mut self,
        channel_index: u8,
        text: &str,
        now_ms: f64,
    ) -> Result<JsValue, JsError> {
        to_js(&self.inner.send_channel(channel_index, text, now_ms as i64))
    }

    #[wasm_bindgen(js_name = sendAdvert)]
    pub fn send_advert(&mut self, flood: bool, now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.send_advert(flood, now_ms as i64))
    }

    #[wasm_bindgen(js_name = refreshBattery)]
    pub fn refresh_battery(&mut self, now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.refresh_battery(now_ms as i64))
    }

    #[wasm_bindgen(js_name = refreshContacts)]
    pub fn refresh_contacts(&mut self, now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.refresh_contacts(now_ms as i64))
    }

    pub fn resync(&mut self, now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.resync(now_ms as i64))
    }

    #[wasm_bindgen(js_name = setPeerDataPolicy)]
    pub fn set_peer_data_policy(&mut self, policy: JsValue) -> Result<(), JsError> {
        let p: PeerDataPolicy = from_js(policy)?;
        self.inner.set_peer_data_policy(p);
        Ok(())
    }

    #[wasm_bindgen(js_name = peerDataRouteStatus)]
    pub fn peer_data_route_status(
        &mut self,
        contact_key_hex: &str,
        now_ms: f64,
    ) -> Result<JsValue, JsError> {
        match self.inner.peer_data_route_status(contact_key_hex, now_ms as i64) {
            Some(status) => to_js(&status),
            None => Ok(JsValue::NULL),
        }
    }

    #[wasm_bindgen(js_name = cancelPeerData)]
    pub fn cancel_peer_data(
        &mut self,
        contact_key_hex: &str,
        app_id: u16,
        replace_key: Option<String>,
    ) -> Result<JsValue, JsError> {
        let (cancelled, effects) =
            self.inner
                .cancel_peer_data(contact_key_hex, app_id, replace_key.as_deref());
        #[derive(serde::Serialize)]
        #[serde(rename_all = "camelCase")]
        struct CancelOut {
            cancelled: u32,
            effects: Vec<meshcore_session::SessionEffect>,
        }
        to_js(&CancelOut { cancelled, effects })
    }

    #[wasm_bindgen(js_name = sendPeerData)]
    pub fn send_peer_data(
        &mut self,
        contact_key_hex: &str,
        app_id: u16,
        payload: &[u8],
        options: JsValue,
        now_ms: f64,
    ) -> Result<JsValue, JsError> {
        let opts: PeerDataSendOptions = if options.is_null() || options.is_undefined() {
            PeerDataSendOptions::default()
        } else {
            from_js(options)?
        };
        let (result, effects) = self
            .inner
            .send_peer_data_with_options(contact_key_hex, app_id, payload, opts, now_ms as i64)
            .map_err(|e| JsError::new(&e))?;
        #[derive(serde::Serialize)]
        #[serde(rename_all = "camelCase")]
        struct SendOut {
            result: PeerDataSendResult,
            effects: Vec<meshcore_session::SessionEffect>,
        }
        to_js(&SendOut { result, effects })
    }

    #[wasm_bindgen(js_name = setContactRoute)]
    pub fn set_contact_route(
        &mut self,
        public_key_hex: &str,
        out_path_len: u8,
        out_path_hex: &str,
        learned_at: Option<f64>,
        now_ms: f64,
    ) -> Result<JsValue, JsError> {
        to_js(&self.inner.set_contact_route(
            public_key_hex,
            out_path_len,
            out_path_hex,
            learned_at.map(|v| v as i64),
            now_ms as i64,
        ))
    }

    #[wasm_bindgen(js_name = setFloodPinned)]
    pub fn set_flood_pinned(
        &mut self,
        public_key_hex: &str,
        flood: bool,
        now_ms: f64,
    ) -> Result<JsValue, JsError> {
        to_js(&self.inner.set_flood_pinned(public_key_hex, flood, now_ms as i64))
    }

    #[wasm_bindgen(js_name = useLearnedRoutes)]
    pub fn use_learned_routes(
        &mut self,
        public_key_hex: &str,
        now_ms: f64,
    ) -> Result<JsValue, JsError> {
        to_js(&self.inner.use_learned_routes(public_key_hex, now_ms as i64))
    }

    #[wasm_bindgen(js_name = sweepStaleRoutes)]
    pub fn sweep_stale_routes(&mut self, now_ms: f64) -> Result<JsValue, JsError> {
        to_js(&self.inner.sweep_stale_routes(now_ms as i64))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wasm_client_getters_setters_and_request_spec_dto() {
        let mut client = WasmClient::new(1_000.0, Some(5_000), Some(20_000));
        assert!(!client.is_closed());
        assert!(!client.is_busy());
        assert!(!client.is_relayed());
        assert!(!client.is_shared(1_500.0));
        assert_eq!(client.in_flight_count(), 0);
        assert_eq!(client.queued_count(), 0);
        assert_eq!(client.timeout_ms(), 5_000.0);
        assert_eq!(client.saving_timeout_ms(), 20_000.0);

        client.set_relayed(true);
        assert!(client.is_relayed());
        client.set_relayed(false);
        assert!(!client.is_relayed());
        client.mark_relayed();
        assert!(client.is_relayed());

        client.set_self_key(Some(vec![0xaa; 32]));
        let mut cmd = vec![0x02, 0x00, 0x00, 1, 2, 3, 4, 0, 0, 0, 0, 0, 0];
        cmd.extend_from_slice(b"hi");
        assert!(client.text_tag(&cmd).is_some());
        client.set_self_key(None);
        assert!(client.text_tag(&cmd).is_none());

        // Verify JsRequestSpec deserialization with minimal fields and with AcceptRule.
        let minimal: JsRequestSpec = serde_json::from_value(serde_json::json!({
            "name": "deviceQuery",
            "bytes": [22, 3],
            "expect": ["deviceInfo"]
        }))
        .unwrap();
        assert_eq!(minimal.name, "deviceQuery");
        assert_eq!(minimal.bytes, vec![22, 3]);
        assert!(minimal.accepts.is_none());
        assert!(minimal.fire_and_forget.is_none());

        let with_accept: JsRequestSpec = serde_json::from_value(serde_json::json!({
            "name": "sendTextMessage",
            "bytes": [2, 0],
            "expect": ["sent"],
            "accepts": { "kind": "sentAckTag", "value": 12345 },
            "timeoutMs": 9000
        }))
        .unwrap();
        assert_eq!(with_accept.accepts, Some(AcceptRule::SentAckTag(12345)));
        assert_eq!(with_accept.timeout_ms, Some(9000.0));

        let out_json = serde_json::to_value(EnqueueOut {
            id: 1.0,
            effects: vec![],
        })
        .unwrap();
        assert_eq!(out_json, serde_json::json!({ "id": 1.0, "effects": [] }));
    }
}
