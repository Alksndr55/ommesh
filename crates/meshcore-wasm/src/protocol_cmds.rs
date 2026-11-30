//! WASM bindings for all MeshCore command builders (`meshcore_protocol::commands`).

use meshcore_protocol::commands::{self, ContactRecordInput, OtherParams, RadioParams};
use wasm_bindgen::prelude::*;

use crate::{err, from_js};

#[wasm_bindgen(js_name = cmdAssertTextFits)]
pub fn cmd_assert_text_fits(text: &str, reserve: usize) -> Result<Vec<u8>, JsError> {
    commands::assert_text_fits(text, reserve)
        .map(|b| b.to_vec())
        .map_err(err)
}

#[wasm_bindgen(js_name = cmdDeviceQuery)]
pub fn cmd_device_query(app_version: u8) -> Vec<u8> {
    commands::device_query(app_version)
}

#[wasm_bindgen(js_name = cmdAppStart)]
pub fn cmd_app_start(app_name: &str) -> Vec<u8> {
    commands::app_start(app_name)
}

#[wasm_bindgen(js_name = cmdSendTextMessage)]
pub fn cmd_send_text_message(
    recipient_prefix: &[u8],
    text: &str,
    txt_type: u8,
    attempt: u8,
    timestamp: u32,
) -> Result<Vec<u8>, JsError> {
    commands::send_text_message(recipient_prefix, text, txt_type, attempt, timestamp).map_err(err)
}

#[wasm_bindgen(js_name = cmdSendChannelTextMessage)]
pub fn cmd_send_channel_text_message(
    channel_index: u8,
    text: &str,
    timestamp: u32,
    sender_name: Option<String>,
) -> Result<Vec<u8>, JsError> {
    commands::send_channel_text_message(channel_index, text, timestamp, sender_name.as_deref())
        .map_err(err)
}

#[wasm_bindgen(js_name = cmdGetContacts)]
pub fn cmd_get_contacts(since: Option<u32>) -> Vec<u8> {
    commands::get_contacts(since)
}

#[wasm_bindgen(js_name = cmdGetDeviceTime)]
pub fn cmd_get_device_time() -> Vec<u8> {
    commands::get_device_time()
}

#[wasm_bindgen(js_name = cmdSetDeviceTime)]
pub fn cmd_set_device_time(unix_seconds: u32) -> Vec<u8> {
    commands::set_device_time(unix_seconds)
}

#[wasm_bindgen(js_name = cmdSendSelfAdvert)]
pub fn cmd_send_self_advert(flood: bool) -> Vec<u8> {
    commands::send_self_advert(flood)
}

#[wasm_bindgen(js_name = cmdSetAdvertName)]
pub fn cmd_set_advert_name(name: &str) -> Vec<u8> {
    commands::set_advert_name(name)
}

#[wasm_bindgen(js_name = cmdSetAdvertLatLon)]
pub fn cmd_set_advert_lat_lon(lat: f64, lon: f64) -> Vec<u8> {
    commands::set_advert_lat_lon(lat, lon)
}

#[wasm_bindgen(js_name = cmdAddUpdateContact)]
pub fn cmd_add_update_contact(contact: JsValue) -> Result<Vec<u8>, JsError> {
    let c: ContactRecordInput = from_js(contact)?;
    commands::add_update_contact(&c).map_err(err)
}

#[wasm_bindgen(js_name = cmdRemoveContact)]
pub fn cmd_remove_contact(public_key: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::remove_contact(public_key).map_err(err)
}

#[wasm_bindgen(js_name = cmdResetPath)]
pub fn cmd_reset_path(public_key: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::reset_path(public_key).map_err(err)
}

#[wasm_bindgen(js_name = cmdShareContact)]
pub fn cmd_share_contact(public_key: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::share_contact(public_key).map_err(err)
}

#[wasm_bindgen(js_name = cmdGetContactByKey)]
pub fn cmd_get_contact_by_key(public_key: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::get_contact_by_key(public_key).map_err(err)
}

#[wasm_bindgen(js_name = cmdExportContact)]
pub fn cmd_export_contact(public_key: Option<Vec<u8>>) -> Result<Vec<u8>, JsError> {
    commands::export_contact(public_key.as_deref()).map_err(err)
}

#[wasm_bindgen(js_name = cmdImportContact)]
pub fn cmd_import_contact(advert: &[u8]) -> Vec<u8> {
    commands::import_contact(advert)
}

#[wasm_bindgen(js_name = cmdSyncNextMessage)]
pub fn cmd_sync_next_message() -> Vec<u8> {
    commands::sync_next_message()
}

#[wasm_bindgen(js_name = cmdSetRadioParams)]
pub fn cmd_set_radio_params(params: JsValue) -> Result<Vec<u8>, JsError> {
    let p: RadioParams = from_js(params)?;
    Ok(commands::set_radio_params(&p))
}

#[wasm_bindgen(js_name = cmdSetRadioTxPower)]
pub fn cmd_set_radio_tx_power(dbm: i8) -> Vec<u8> {
    commands::set_radio_tx_power(dbm)
}

#[wasm_bindgen(js_name = cmdGetTuningParams)]
pub fn cmd_get_tuning_params() -> Vec<u8> {
    commands::get_tuning_params()
}

#[wasm_bindgen(js_name = cmdSetTuningParams)]
pub fn cmd_set_tuning_params(rx_delay_base: f64, airtime_factor: f64) -> Vec<u8> {
    commands::set_tuning_params(rx_delay_base, airtime_factor)
}

#[wasm_bindgen(js_name = cmdSetOtherParams)]
pub fn cmd_set_other_params(params: JsValue) -> Result<Vec<u8>, JsError> {
    let p: OtherParams = from_js(params)?;
    Ok(commands::set_other_params(&p))
}

#[wasm_bindgen(js_name = cmdSetPathHashMode)]
pub fn cmd_set_path_hash_mode(mode: u8) -> Vec<u8> {
    commands::set_path_hash_mode(mode)
}

#[wasm_bindgen(js_name = cmdReboot)]
pub fn cmd_reboot() -> Vec<u8> {
    commands::reboot()
}

#[wasm_bindgen(js_name = cmdFactoryReset)]
pub fn cmd_factory_reset() -> Vec<u8> {
    commands::factory_reset()
}

#[wasm_bindgen(js_name = cmdGetBattAndStorage)]
pub fn cmd_get_batt_and_storage() -> Vec<u8> {
    commands::get_batt_and_storage()
}

#[wasm_bindgen(js_name = cmdGetChannel)]
pub fn cmd_get_channel(index: u8) -> Vec<u8> {
    commands::get_channel(index)
}

#[wasm_bindgen(js_name = cmdSetChannel)]
pub fn cmd_set_channel(index: u8, name: &str, secret: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::set_channel(index, name, secret).map_err(err)
}

#[wasm_bindgen(js_name = cmdSendLogin)]
pub fn cmd_send_login(public_key: &[u8], password: &str) -> Result<Vec<u8>, JsError> {
    commands::send_login(public_key, password).map_err(err)
}

#[wasm_bindgen(js_name = cmdSendCliCommand)]
pub fn cmd_send_cli_command(
    recipient_prefix: &[u8],
    text: &str,
    timestamp: u32,
) -> Result<Vec<u8>, JsError> {
    commands::send_cli_command(recipient_prefix, text, timestamp).map_err(err)
}

#[wasm_bindgen(js_name = cmdNeighboursRequest)]
pub fn cmd_neighbours_request(
    count: u8,
    offset: u16,
    order: u8,
    prefix_length: u8,
    random: &[u8],
) -> Result<Vec<u8>, JsError> {
    if random.len() < 4 {
        return Err(JsError::new("random must be 4 bytes"));
    }
    let rand = [random[0], random[1], random[2], random[3]];
    Ok(commands::neighbours_request(
        count,
        offset,
        order,
        prefix_length,
        rand,
    ))
}

#[wasm_bindgen(js_name = cmdAccessListRequest)]
pub fn cmd_access_list_request() -> Vec<u8> {
    commands::access_list_request()
}

#[wasm_bindgen(js_name = cmdOwnerInfoRequest)]
pub fn cmd_owner_info_request() -> Vec<u8> {
    commands::owner_info_request()
}

#[wasm_bindgen(js_name = cmdMcrsNodeRequest)]
pub fn cmd_mcrs_node_request(sub: u8, payload: Option<Vec<u8>>) -> Vec<u8> {
    commands::mcrs_node_request(sub, payload.as_deref())
}

#[wasm_bindgen(js_name = cmdMcrsNodeInfoRequest)]
pub fn cmd_mcrs_node_info_request() -> Vec<u8> {
    commands::mcrs_node_info_request()
}

#[wasm_bindgen(js_name = cmdAvgMinMaxRequest)]
pub fn cmd_avg_min_max_request(start_secs_ago: u32, end_secs_ago: u32) -> Vec<u8> {
    commands::avg_min_max_request(start_secs_ago, end_secs_ago)
}

#[wasm_bindgen(js_name = cmdLogout)]
pub fn cmd_logout(public_key: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::logout(public_key).map_err(err)
}

#[wasm_bindgen(js_name = cmdHasConnection)]
pub fn cmd_has_connection(public_key: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::has_connection(public_key).map_err(err)
}

#[wasm_bindgen(js_name = cmdSendStatusReq)]
pub fn cmd_send_status_req(public_key: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::send_status_req(public_key).map_err(err)
}

#[wasm_bindgen(js_name = cmdSendTelemetryReq)]
pub fn cmd_send_telemetry_req(public_key: Option<Vec<u8>>) -> Result<Vec<u8>, JsError> {
    commands::send_telemetry_req(public_key.as_deref()).map_err(err)
}

#[wasm_bindgen(js_name = cmdSendBinaryReq)]
pub fn cmd_send_binary_req(public_key: &[u8], request: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::send_binary_req(public_key, request).map_err(err)
}

#[wasm_bindgen(js_name = cmdSendAnonReq)]
pub fn cmd_send_anon_req(public_key: &[u8], request: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::send_anon_req(public_key, request).map_err(err)
}

#[wasm_bindgen(js_name = cmdSendTracePath)]
pub fn cmd_send_trace_path(tag: u32, auth: u32, flags: u8, path: &[u8]) -> Vec<u8> {
    commands::send_trace_path(tag, auth, flags, path)
}

#[wasm_bindgen(js_name = cmdSendPathDiscoveryReq)]
pub fn cmd_send_path_discovery_req(public_key: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::send_path_discovery_req(public_key).map_err(err)
}

#[wasm_bindgen(js_name = cmdGetStats)]
pub fn cmd_get_stats(stats_type: u8) -> Vec<u8> {
    commands::get_stats(stats_type)
}

#[wasm_bindgen(js_name = cmdSendControlData)]
pub fn cmd_send_control_data(payload: &[u8]) -> Vec<u8> {
    commands::send_control_data(payload)
}

#[wasm_bindgen(js_name = cmdNodeDiscoverRequest)]
pub fn cmd_node_discover_request(tag: u32, filter: u8, prefix_only: bool, since: u32) -> Vec<u8> {
    commands::node_discover_request(tag, filter, prefix_only, since)
}

#[wasm_bindgen(js_name = cmdGetAdvertPath)]
pub fn cmd_get_advert_path(public_key: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::get_advert_path(public_key).map_err(err)
}

#[wasm_bindgen(js_name = cmdSetDevicePin)]
pub fn cmd_set_device_pin(pin: u32) -> Vec<u8> {
    commands::set_device_pin(pin)
}

#[wasm_bindgen(js_name = cmdGetCustomVars)]
pub fn cmd_get_custom_vars() -> Vec<u8> {
    commands::get_custom_vars()
}

#[wasm_bindgen(js_name = cmdRunCliCommand)]
pub fn cmd_run_cli_command(text: &str) -> Vec<u8> {
    commands::run_cli_command(text)
}

#[wasm_bindgen(js_name = cmdMcrsCommand)]
pub fn cmd_mcrs_command(sub: u8, payload: Option<Vec<u8>>) -> Vec<u8> {
    commands::mcrs_command(sub, payload.as_deref())
}

#[wasm_bindgen(js_name = cmdMcrsInfo)]
pub fn cmd_mcrs_info() -> Vec<u8> {
    commands::mcrs_info()
}

#[wasm_bindgen(js_name = cmdSendPeerData)]
pub fn cmd_send_peer_data(
    recipient_prefix: &[u8],
    app_id: u16,
    payload: &[u8],
    attempt: u8,
    timestamp: u32,
) -> Result<Vec<u8>, JsError> {
    commands::send_peer_data(recipient_prefix, app_id, payload, attempt, timestamp).map_err(err)
}

#[wasm_bindgen(js_name = cmdSyncPeerData)]
pub fn cmd_sync_peer_data() -> Vec<u8> {
    commands::sync_peer_data()
}

#[wasm_bindgen(js_name = cmdSetCustomVar)]
pub fn cmd_set_custom_var(name: &str, value: &str) -> Vec<u8> {
    commands::set_custom_var(name, value)
}

#[wasm_bindgen(js_name = cmdSetAutoAddConfig)]
pub fn cmd_set_auto_add_config(config: u8, max_hops: Option<u8>) -> Vec<u8> {
    commands::set_auto_add_config(config, max_hops)
}

#[wasm_bindgen(js_name = cmdGetAutoAddConfig)]
pub fn cmd_get_auto_add_config() -> Vec<u8> {
    commands::get_auto_add_config()
}

#[wasm_bindgen(js_name = cmdGetAllowedRepeatFreq)]
pub fn cmd_get_allowed_repeat_freq() -> Vec<u8> {
    commands::get_allowed_repeat_freq()
}

#[wasm_bindgen(js_name = cmdSetFloodScope)]
pub fn cmd_set_flood_scope(region_key: Option<Vec<u8>>) -> Result<Vec<u8>, JsError> {
    commands::set_flood_scope(region_key.as_deref()).map_err(err)
}

#[wasm_bindgen(js_name = cmdSetFloodUnscoped)]
pub fn cmd_set_flood_unscoped() -> Vec<u8> {
    commands::set_flood_unscoped()
}

#[wasm_bindgen(js_name = cmdSetDefaultFloodScope)]
pub fn cmd_set_default_flood_scope(
    name: Option<String>,
    key: Option<Vec<u8>>,
) -> Result<Vec<u8>, JsError> {
    match (name, key) {
        (Some(n), Some(k)) => commands::set_default_flood_scope(Some((&n, &k))).map_err(err),
        _ => commands::set_default_flood_scope(None).map_err(err),
    }
}

#[wasm_bindgen(js_name = cmdGetDefaultFloodScope)]
pub fn cmd_get_default_flood_scope() -> Vec<u8> {
    commands::get_default_flood_scope()
}

#[wasm_bindgen(js_name = cmdEncodedPathLen)]
pub fn cmd_encoded_path_len(path: &[u8], hash_size: usize) -> Result<u8, JsError> {
    commands::encoded_path_len(path, hash_size).map_err(err)
}

#[wasm_bindgen(js_name = cmdSendRawData)]
pub fn cmd_send_raw_data(path: &[u8], payload: &[u8], hash_size: usize) -> Result<Vec<u8>, JsError> {
    commands::send_raw_data(path, payload, hash_size).map_err(err)
}

#[wasm_bindgen(js_name = cmdSendChannelData)]
pub fn cmd_send_channel_data(
    channel_index: u8,
    data_type: u16,
    payload: &[u8],
    path: Option<Vec<u8>>,
    hash_size: usize,
) -> Result<Vec<u8>, JsError> {
    commands::send_channel_data(channel_index, data_type, payload, path.as_deref(), hash_size)
        .map_err(err)
}

#[wasm_bindgen(js_name = cmdExportPrivateKey)]
pub fn cmd_export_private_key() -> Vec<u8> {
    commands::export_private_key()
}

#[wasm_bindgen(js_name = cmdImportPrivateKey)]
pub fn cmd_import_private_key(private_key: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::import_private_key(private_key).map_err(err)
}

#[wasm_bindgen(js_name = cmdSignStart)]
pub fn cmd_sign_start() -> Vec<u8> {
    commands::sign_start()
}

#[wasm_bindgen(js_name = cmdSignData)]
pub fn cmd_sign_data(piece: &[u8]) -> Result<Vec<u8>, JsError> {
    commands::sign_data(piece).map_err(err)
}

#[wasm_bindgen(js_name = cmdSignFinish)]
pub fn cmd_sign_finish() -> Vec<u8> {
    commands::sign_finish()
}
