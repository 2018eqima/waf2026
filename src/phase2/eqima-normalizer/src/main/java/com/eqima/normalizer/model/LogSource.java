package com.eqima.normalizer.model;

/**
 * Identifies the logical source that generated a log event.
 * Designed for extension: future values could be BUNKERWEB_PROD, APACHE_WAF, etc.
 */
public enum LogSource {
    BUNKERWEB_PREPROD
}