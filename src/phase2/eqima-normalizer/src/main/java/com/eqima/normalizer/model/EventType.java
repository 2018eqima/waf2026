package com.eqima.normalizer.model;

/**
 * Classification of a normalized log event.
 *
 * <ul>
 *   <li>HTTP_REQUEST  — BunkerWeb access log, HTTP status 1xx–3xx (request allowed)</li>
 *   <li>HTTP_BLOCK    — BunkerWeb access log, HTTP status 4xx–5xx or 444 (blocked/rejected)</li>
 *   <li>MODSEC_ALERT  — Inline ModSecurity alert (line starting with "ModSecurity:")</li>
 *   <li>MODSEC_AUDIT_PART — One boundary line from a serial ModSecurity audit log block</li>
 *   <li>NGINX_ERROR   — Nginx/BunkerWeb stderr line (non-ModSec)</li>
 *   <li>BUNKERWEB_LOG — BunkerWeb stdout line that is not an access log
 *                       (Python logs, ANSI banners, entrypoint messages)</li>
 *   <li>UNKNOWN       — Line could not be classified by any parser</li>
 * </ul>
 */
public enum EventType {
    HTTP_REQUEST,
    HTTP_BLOCK,
    MODSEC_ALERT,
    MODSEC_AUDIT_PART,
    NGINX_ERROR,
    BUNKERWEB_LOG,
    UNKNOWN
}